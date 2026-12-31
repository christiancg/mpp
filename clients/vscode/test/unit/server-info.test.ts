import { describe, expect, test } from "vitest";
import { serverInfoLines, uptimeText } from "../../src/core/server-info.js";

const USER = {
    state: "READY",
    version: "0.1.0",
    protocolVersion: 1,
    storageFormatVersion: 1,
    startedAt: 1,
    uptimeMs: 5_231,
    http: { port: 8990, tlsEnabled: false },
};

describe("server info", () => {
    test("before authentication only the state is known", () => {
        expect(serverInfoLines({ state: "SYNCING" })).toEqual(["State: SYNCING"]);
    });

    test("a user sees the build, the uptime and the HTTP listener", () => {
        expect(serverInfoLines(USER)).toEqual([
            "State: READY",
            "Version: 0.1.0",
            "Protocol: 1",
            "Storage format: 1",
            "Uptime: 5s",
            "HTTP: port 8990",
        ]);
        expect(serverInfoLines({ ...USER, http: { port: 443, tlsEnabled: true } })).toContain("HTTP: port 443 (TLS)");
        expect(serverInfoLines({ ...USER, http: null })).toContain("HTTP: off");
        expect(serverInfoLines({ ...USER, http: {} })).toContain("HTTP: port ?");
    });

    test("an admin also sees the node, with or without a cluster", () => {
        const single = { clusterEnabled: false, syncWrites: true, tlsEnabled: false };
        expect(serverInfoLines({ ...USER, node: single }).slice(6)).toEqual([
            "Cluster: off",
            "Synced writes: true",
            "TLS: false",
        ]);
        const clustered = { ...single, clusterEnabled: true, nodeId: "n1", aliveMemberCount: 2, expectedSize: 3 };
        expect(serverInfoLines({ ...USER, node: clustered })).toContain("Cluster: node n1, 2 of 3 members alive");
        expect(serverInfoLines({ ...USER, node: { clusterEnabled: true } })).toContain(
            "Cluster: node ?, ? of ? members alive",
        );
    });

    test.each([
        [0, "0s"],
        [59_999, "59s"],
        [60_000, "1m 0s"],
        [3_599_000, "59m 59s"],
        [3_600_000, "1h 0m"],
        [86_399_000, "23h 59m"],
        [90_000_000, "1d 1h"],
    ])("%i ms of uptime is %s", (ms, text) => {
        expect(uptimeText(ms)).toBe(text);
    });
});
