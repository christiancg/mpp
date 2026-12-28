import { AuthenticationError, ConnectionLostError, MppError } from "mpp-client";
import { describe, expect, test } from "vitest";
import {
    changedProfiles,
    hostProblem,
    nameProblem,
    parseProfiles,
    portProblem,
    settingsFor,
    type ConnectionProfile,
} from "../../src/core/connections.js";
import { SerialQueue } from "../../src/core/serial-queue.js";
import { Sessions } from "../../src/core/sessions.js";

describe("parseProfiles", () => {
    test("reads valid profiles with defaults", () => {
        const parsed = parseProfiles([
            { name: "local", host: "localhost" },
            {
                name: " staging ",
                host: "mpp.staging",
                port: 9000,
                username: "dev",
                tls: true,
                caFile: "ca.pem",
                insecure: true,
            },
        ]);
        expect(parsed.problems).toEqual([]);
        expect(parsed.profiles).toEqual([
            {
                name: "local",
                host: "localhost",
                port: 8989,
                username: undefined,
                tls: false,
                caFile: undefined,
                insecure: false,
            },
            {
                name: "staging",
                host: "mpp.staging",
                port: 9000,
                username: "dev",
                tls: true,
                caFile: "ca.pem",
                insecure: true,
            },
        ]);
    });

    test.each([
        [
            [
                { name: "a", host: "h" },
                { name: "a", host: "h" },
            ],
            'connection "a" is defined twice',
        ],
        [[{ name: "a", host: " " }], 'connection "a" has no host'],
        [[{ host: "h" }], "connection 1 has no name"],
        [[{ name: "a", host: "h", port: 0 }], 'connection "a" has an invalid port: 0'],
        [[{ name: "a", host: "h", port: 65536 }], 'connection "a" has an invalid port: 65536'],
        [[{ name: "a", host: "h", port: "80" }], 'connection "a" has an invalid port: "80"'],
        [[{ name: "a", host: "h", port: 1.5 }], 'connection "a" has an invalid port: 1.5'],
        [["text"], "connection 1 is not an object"],
        [{}, "mpp.connections must be an array"],
    ])("%o is reported as %s", (raw, problem) => {
        expect(parseProfiles(raw).problems).toContain(problem);
    });

    test("no setting at all is no connection and no problem", () => {
        expect(parseProfiles(undefined)).toEqual({ profiles: [], problems: [] });
    });
});

describe("Add Connection input checks", () => {
    test.each(["abc", "", "0", "65536", "89.5", "-1", " 80x"])("port %j is refused", (text) => {
        expect(portProblem(text)).toMatch(/whole number from 1 to 65535/);
    });

    test.each(["1", "8989", " 9591 ", "65535"])("port %j is accepted", (text) => {
        expect(portProblem(text)).toBeUndefined();
    });

    test("a name must be new and not blank, a host not blank", () => {
        const existing = parseProfiles([{ name: "docker", host: "localhost" }]).profiles;
        expect(nameProblem("  ", existing)).toMatch(/needs a name/);
        expect(nameProblem(" docker ", existing)).toMatch(/already a connection named "docker"/);
        expect(nameProblem("staging", existing)).toBeUndefined();
        expect(hostProblem(" ")).toMatch(/needs a host/);
        expect(hostProblem("mpp.local")).toBeUndefined();
    });

    test("a null port is invalid rather than the default", () => {
        expect(parseProfiles([{ name: "x", host: "h", port: null }]).problems).toEqual([
            'connection "x" has an invalid port: null',
        ]);
    });
});

describe("changedProfiles", () => {
    test("names only the connections that were edited or removed", () => {
        const before = parseProfiles([
            { name: "docker", host: "localhost" },
            { name: "staging", host: "mpp.staging" },
            { name: "old", host: "old.host" },
        ]).profiles;
        const after = parseProfiles([
            { name: "docker", host: "localhost" },
            { name: "staging", host: "mpp.staging", port: 9000 },
            { name: "new", host: "new.host" },
        ]).profiles;
        expect(changedProfiles(before, after)).toEqual(["staging", "old"]);
        expect(changedProfiles(after, after)).toEqual([]);
    });
});

describe("settingsFor", () => {
    const profile: ConnectionProfile = {
        name: "p",
        host: "db",
        port: 1,
        username: "u",
        tls: false,
        caFile: undefined,
        insecure: false,
    };

    test("plain connection with credentials", () => {
        expect(settingsFor(profile, "pw", undefined, 5000)).toEqual({
            hosts: [{ host: "db", port: 1 }],
            poolSize: 4,
            requestTimeoutMs: 5000,
            credentials: { username: "u", password: "pw" },
        });
    });

    test("TLS with a CA and insecure, no username means no credentials", () => {
        const settings = settingsFor(
            { ...profile, username: undefined, tls: true, insecure: true },
            undefined,
            "PEM",
            1,
        );
        expect(settings.credentials).toBeUndefined();
        expect(settings.tls).toEqual({ insecure: true, servername: "db", ca: "PEM" });
        expect(settingsFor({ ...profile, tls: true }, undefined, undefined, 1).tls).toEqual({
            insecure: false,
            servername: "db",
        });
        expect(settingsFor(profile, undefined, undefined, 1).credentials).toEqual({ username: "u", password: "" });
    });
});

class FakeClient {
    closed = 0;

    close(): Promise<void> {
        this.closed += 1;
        return Promise.resolve();
    }
}

describe("Sessions", () => {
    test("one client per name, reused", async () => {
        const made: string[] = [];
        const sessions = new Sessions((name) => {
            made.push(name);
            return Promise.resolve(new FakeClient());
        });
        const first = await sessions.clientFor("a");
        expect(await sessions.clientFor("a")).toBe(first);
        await sessions.clientFor("b");
        expect(made).toEqual(["a", "b"]);
    });

    test.each([new ConnectionLostError("lost"), new AuthenticationError("bad password")])(
        "%s drops the client so the next call reconnects",
        async (failure) => {
            const clients: FakeClient[] = [];
            const sessions = new Sessions(() => {
                const client = new FakeClient();
                clients.push(client);
                return Promise.resolve(client);
            });
            await expect(sessions.use("a", () => Promise.reject(failure))).rejects.toBe(failure);
            expect(clients[0]?.closed).toBe(1);
            await sessions.use("a", () => Promise.resolve(1));
            expect(clients).toHaveLength(2);
        },
    );

    test("other failures keep the client", async () => {
        const sessions = new Sessions(() => Promise.resolve(new FakeClient()));
        const client = await sessions.clientFor("a");
        await expect(sessions.use("a", () => Promise.reject(new MppError("refused")))).rejects.toThrow("refused");
        expect(await sessions.clientFor("a")).toBe(client);
    });

    test("a name is open from its first connect until it is dropped, without connecting to ask", async () => {
        let connects = 0;
        const sessions = new Sessions(() => {
            connects += 1;
            return Promise.resolve(new FakeClient());
        });
        expect(sessions.isOpen("a")).toBe(false);
        expect(connects).toBe(0);
        await sessions.clientFor("a");
        expect(sessions.isOpen("a")).toBe(true);
        expect(sessions.isOpen("b")).toBe(false);
        await sessions.drop("a");
        expect(sessions.isOpen("a")).toBe(false);
        expect(connects).toBe(1);
    });

    test("a connect that succeeds is reported once, a failed or dropped one never", async () => {
        const opened: string[] = [];
        let release: (client: FakeClient) => void = () => undefined;
        const sessions = new Sessions(
            (name) =>
                name === "down"
                    ? Promise.reject(new Error("down"))
                    : name === "slow"
                      ? new Promise<FakeClient>((resolve) => {
                            release = resolve;
                        })
                      : Promise.resolve(new FakeClient()),
            (name) => opened.push(name),
        );
        await sessions.clientFor("a");
        await sessions.clientFor("a");
        await sessions.use("a", () => Promise.resolve(1));
        await expect(sessions.clientFor("down")).rejects.toThrow("down");
        const slow = sessions.clientFor("slow");
        const dropped = sessions.drop("slow");
        release(new FakeClient());
        await slow;
        await dropped;
        expect(opened).toEqual(["a"]);
    });

    test("a failed connect is forgotten", async () => {
        let attempts = 0;
        const sessions = new Sessions(() => {
            attempts += 1;
            return attempts === 1 ? Promise.reject(new Error("down")) : Promise.resolve(new FakeClient());
        });
        await expect(sessions.clientFor("a")).rejects.toThrow("down");
        await expect(sessions.clientFor("a")).resolves.toBeInstanceOf(FakeClient);
    });

    test("closeAll closes every client once and dropping an unknown name is harmless", async () => {
        const clients: FakeClient[] = [];
        const sessions = new Sessions(() => {
            const client = new FakeClient();
            clients.push(client);
            return Promise.resolve(client);
        });
        await sessions.clientFor("a");
        await sessions.clientFor("b");
        await sessions.drop("none");
        await sessions.closeAll();
        await sessions.closeAll();
        expect(clients.map((client) => client.closed)).toEqual([1, 1]);
    });
});

describe("SerialQueue", () => {
    test("runs tasks of one key one after another, even after a failure, and keys independently", async () => {
        const queue = new SerialQueue();
        const events: string[] = [];
        let release: () => void = () => undefined;
        const gate = new Promise<void>((resolve) => {
            release = resolve;
        });
        const first = queue.run("a", async () => {
            events.push("a1 start");
            await gate;
            events.push("a1 end");
            throw new Error("a1 failed");
        });
        const second = queue.run("a", () => {
            events.push("a2");
            return Promise.resolve(2);
        });
        const other = queue.run("b", () => {
            events.push("b1");
            return Promise.resolve(3);
        });
        await other;
        release();
        await expect(first).rejects.toThrow("a1 failed");
        expect(await second).toBe(2);
        expect(events).toEqual(["a1 start", "b1", "a1 end", "a2"]);
        expect(await queue.run("a", () => Promise.resolve("after"))).toBe("after");
    });
});
