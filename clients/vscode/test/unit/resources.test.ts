import { ConflictError, ForbiddenError, MppError, NotFoundError } from "mpp-client";
import { beforeEach, describe, expect, test } from "vitest";
import { ClientGateway } from "../../src/core/catalogue.js";
import { bytesOf, CodecError } from "../../src/core/codecs.js";
import { contentVersion, RemoteChangedError } from "../../src/core/gateway.js";
import { ItemKind, type MirrorItem } from "../../src/core/layout.js";
import {
    isResourceName,
    NEW_SECRET_REFUSAL,
    resourceState,
    resourceSummary,
    secretSave,
    VALUE_HIDDEN,
} from "../../src/core/resources.js";
import { FakeProject } from "./support/fake-project.js";

const FLAGS = { kind: ItemKind.RESOURCE, name: "flags" };
const KEY = { kind: ItemKind.RESOURCE, name: "stripeKey" };
const POOL = { kind: ItemKind.RESOURCE, name: "pool" };
const POOL_SOURCE = { kind: ItemKind.SERVICE_SOURCE, name: "pool" };
const SOURCE = "export async function query(sql) { return sql; }\n";

let remote: FakeProject;
let gateway: ClientGateway;

function text(content: Uint8Array | undefined): string {
    return new TextDecoder().decode(content);
}

async function baseOf(item: MirrorItem): Promise<{ version: string | number; hash: string }> {
    const entry = await gateway.entry(item);
    return { version: entry?.version ?? "", hash: entry?.hash ?? "" };
}

beforeEach(() => {
    remote = new FakeProject();
    gateway = new ClientGateway(remote.asProject(), remote.asSharedModules());
    remote.resources$.put("flags", "CONFIG", { value: { beta: true }, description: "toggles" }, 2);
    remote.resources$.put("stripeKey", "SECRET", { value: "sk_live_123" }, 4);
    remote.resources$.put("pool", "SERVICE", { source: SOURCE, options: { callTimeoutMs: 5000 } }, 3);
});

describe("listing resources", () => {
    test("every resource has its definition file and a service also its source, versioned by content", async () => {
        const listing = await gateway.listing([]);
        const paths = [...listing.entries.keys()].filter((path) => path.startsWith("resources/"));
        expect(paths.sort()).toEqual([
            "resources/flags.json",
            "resources/pool.js",
            "resources/pool.json",
            "resources/stripeKey.json",
        ]);
        const source = listing.entries.get("resources/pool.js");
        expect(text(source?.content)).toBe(SOURCE);
        expect(source?.version).toBe(contentVersion(bytesOf(SOURCE)));
        expect(source?.info?.version).toBe(3);
        expect(JSON.parse(text(listing.entries.get("resources/stripeKey.json")?.content))).toEqual({
            name: "stripeKey",
            kind: "SECRET",
            enabled: true,
        });
        expect(remote.resources$.calls).toContain("LIST_RESOURCES * true");
    });

    test("no listing ever carries a secret's value", async () => {
        const listing = await gateway.listing([]);
        for (const entry of listing.entries.values()) {
            expect(text(entry.content)).not.toContain("sk_live_123");
        }
    });

    test("without script MANAGE both resource files are forbidden instead of failing the listing", async () => {
        remote.resources$.valuesForbidden = true;
        const listing = await gateway.listing([]);
        expect([...listing.forbidden].sort()).toEqual([ItemKind.RESOURCE, ItemKind.SERVICE_SOURCE]);
        expect(listing.forbidden.has(ItemKind.PROCEDURE)).toBe(false);
    });

    test("one item is looked up by its name, and an absent one is undefined", async () => {
        expect(text((await gateway.entry(FLAGS))?.content)).toContain('"beta": true');
        expect(remote.resources$.calls.at(-1)).toBe("LIST_RESOURCES flags true");
        expect(await gateway.entry({ kind: ItemKind.RESOURCE, name: "missing" })).toBeUndefined();
        expect(await gateway.entry({ kind: ItemKind.SERVICE_SOURCE, name: "flags" })).toBeUndefined();
    });

    test("a not-found answer for a named lookup is an absence, any other failure is not hidden", async () => {
        remote.resources$.failNextList = new NotFoundError("Project not found", { rawCode: "404-1" });
        expect(await gateway.entry(FLAGS)).toBeUndefined();
        remote.resources$.failNextList = new NotFoundError("Project not found", { rawCode: "404-1" });
        await expect(gateway.listing([])).rejects.toBeInstanceOf(NotFoundError);
        remote.resources$.failNextList = new MppError("boom", { rawCode: "500-1" });
        await expect(gateway.listing([])).rejects.toThrow("boom");
    });
});

describe("reading a resource", () => {
    test("reads the definition and the source", async () => {
        expect(JSON.parse(text(await gateway.read(POOL)))).toEqual({
            name: "pool",
            kind: "SERVICE",
            enabled: true,
            options: { callTimeoutMs: 5000 },
        });
        expect(text(await gateway.read(POOL_SOURCE))).toBe(SOURCE);
    });

    test("without script MANAGE a value or source is a placeholder and the rest still reads", async () => {
        remote.resources$.valuesForbidden = true;
        expect(text(await gateway.read(FLAGS))).toBe(VALUE_HIDDEN);
        expect(text(await gateway.read(POOL_SOURCE))).toBe(VALUE_HIDDEN);
        expect(JSON.parse(text(await gateway.read(POOL)))).toMatchObject({ kind: "SERVICE" });
        expect(JSON.parse(text(await gateway.read(KEY)))).toMatchObject({ kind: "SECRET" });
        expect(await gateway.read({ kind: ItemKind.SERVICE_SOURCE, name: "flags" })).toBeUndefined();
        expect(await gateway.read({ kind: ItemKind.RESOURCE, name: "missing" })).toBeUndefined();
    });

    test("any other refusal to read is not hidden", async () => {
        remote.resources$.forbidden = true;
        await expect(gateway.read(FLAGS)).rejects.toBeInstanceOf(ForbiddenError);
    });
});

describe("writing a resource", () => {
    test("a config is saved with its value and the current version", async () => {
        const version = await gateway.write(
            FLAGS,
            bytesOf('{"kind":"CONFIG","value":{"beta":false}}'),
            await baseOf(FLAGS),
            undefined,
        );
        expect(remote.resources$.saved.at(-1)).toEqual({
            name: "flags",
            kind: "CONFIG",
            value: { beta: false },
            ifVersion: 2,
        });
        expect(version).toBe((await gateway.entry(FLAGS))?.version);
    });

    test("a new config is created with ifVersion 0", async () => {
        const fresh = { kind: ItemKind.RESOURCE, name: "limits" };
        await gateway.write(fresh, bytesOf('{"kind":"CONFIG","value":10}'), undefined, undefined);
        expect(remote.resources$.saved.at(-1)).toMatchObject({ name: "limits", ifVersion: 0, value: 10 });
    });

    test("a server change since the last sync is a conflict, not an overwrite", async () => {
        const base = await baseOf(FLAGS);
        remote.resources$.put("flags", "CONFIG", { value: 1 }, 3);
        await expect(
            gateway.write(FLAGS, bytesOf('{"kind":"CONFIG","value":2}'), base, undefined),
        ).rejects.toBeInstanceOf(RemoteChangedError);
        await expect(
            gateway.write(FLAGS, bytesOf('{"kind":"CONFIG","value":2}'), undefined, undefined),
        ).rejects.toBeInstanceOf(RemoteChangedError);
        expect(remote.resources$.saved).toEqual([]);
    });

    test("a file the server already holds is not saved again", async () => {
        const current = await gateway.entry(POOL_SOURCE);
        expect(await gateway.write(POOL_SOURCE, bytesOf(SOURCE), undefined, undefined)).toBe(current?.version);
        expect(remote.resources$.saved).toEqual([]);
    });

    test("a secret's definition is saved without a value, so the server keeps the sealed one", async () => {
        await gateway.write(KEY, bytesOf('{"kind":"SECRET","description":"Stripe"}'), await baseOf(KEY), undefined);
        expect(remote.resources$.saved.at(-1)).toEqual({
            name: "stripeKey",
            kind: "SECRET",
            description: "Stripe",
            ifVersion: 4,
        });
        expect(remote.resources$.secrets.get("stripeKey")).toBe("sk_live_123");
    });

    test("a secret is never created from the mirror, nor given a value there", async () => {
        const fresh = { kind: ItemKind.RESOURCE, name: "newKey" };
        await expect(gateway.write(fresh, bytesOf('{"kind":"SECRET"}'), undefined, undefined)).rejects.toThrow(
            NEW_SECRET_REFUSAL,
        );
        await expect(
            gateway.write(KEY, bytesOf('{"kind":"SECRET","value":"leak"}'), await baseOf(KEY), undefined),
        ).rejects.toBeInstanceOf(CodecError);
        expect(remote.resources$.saved).toEqual([]);
    });

    test("a service's definition keeps the server's source", async () => {
        await gateway.write(POOL, bytesOf('{"kind":"SERVICE","description":"pg"}'), await baseOf(POOL), undefined);
        expect(remote.resources$.saved.at(-1)).toEqual({
            name: "pool",
            kind: "SERVICE",
            description: "pg",
            source: SOURCE,
            ifVersion: 3,
        });
    });

    test("a service's source keeps the server's definition", async () => {
        await gateway.write(POOL_SOURCE, bytesOf("export function ping() {}"), await baseOf(POOL_SOURCE), undefined);
        expect(remote.resources$.saved.at(-1)).toEqual({
            name: "pool",
            kind: "SERVICE",
            source: "export function ping() {}",
            options: { callTimeoutMs: 5000 },
            enabled: true,
            ifVersion: 3,
        });
    });

    test("a new service is created from either file with the other one as its companion", async () => {
        const definition = bytesOf('{"kind":"SERVICE","options":{"idleTimeoutMs":1000},"enabled":false}');
        const viaSource = { kind: ItemKind.SERVICE_SOURCE, name: "cache" };
        await gateway.write(viaSource, bytesOf("export function get() {}"), undefined, undefined, definition);
        expect(remote.resources$.saved.at(-1)).toEqual({
            name: "cache",
            kind: "SERVICE",
            source: "export function get() {}",
            enabled: false,
            options: { idleTimeoutMs: 1000 },
            ifVersion: 0,
        });
        const viaDefinition = { kind: ItemKind.RESOURCE, name: "queue" };
        await gateway.write(viaDefinition, definition, undefined, undefined, bytesOf("export function put() {}"));
        expect(remote.resources$.saved.at(-1)).toMatchObject({ name: "queue", source: "export function put() {}" });
    });

    test("a new service needs both files", async () => {
        const fresh = { kind: ItemKind.RESOURCE, name: "lonely" };
        await expect(gateway.write(fresh, bytesOf('{"kind":"SERVICE"}'), undefined, undefined)).rejects.toThrow(
            "a service needs its source in resources/lonely.js",
        );
        const source = { kind: ItemKind.SERVICE_SOURCE, name: "lonely" };
        await expect(gateway.write(source, bytesOf("export function a() {}"), undefined, undefined)).rejects.toThrow(
            'create resources/lonely.json with "kind": "SERVICE" first',
        );
    });

    test("a source next to a config or a secret is refused", async () => {
        const stray = { kind: ItemKind.SERVICE_SOURCE, name: "flags" };
        await expect(gateway.write(stray, bytesOf("export function a() {}"), undefined, undefined)).rejects.toThrow(
            "flags is a config, and only a service has a .js source",
        );
        const planned = { kind: ItemKind.SERVICE_SOURCE, name: "planned" };
        await expect(
            gateway.write(planned, bytesOf("x"), undefined, undefined, bytesOf('{"kind":"CONFIG","value":1}')),
        ).rejects.toThrow("planned is a config, and only a service has a .js source");
        expect(remote.resources$.saved).toEqual([]);
    });

    test("changing a resource's kind is left to the server, which refuses it", async () => {
        await expect(
            gateway.write(FLAGS, bytesOf('{"kind":"SERVICE"}'), await baseOf(FLAGS), undefined, bytesOf("x")),
        ).rejects.toThrow("the kind of a resource cannot change");
    });

    test("a stale version at save time is the server's conflict", async () => {
        const resources = remote.resources$;
        const save = resources.save.bind(resources);
        resources.save = (definition) => save({ ...definition, ifVersion: 99 });
        await expect(
            gateway.write(FLAGS, bytesOf('{"kind":"CONFIG","value":3}'), await baseOf(FLAGS), undefined),
        ).rejects.toBeInstanceOf(ConflictError);
    });

    test("a resource deleted right after its write has an empty version", async () => {
        const resources = remote.resources$;
        const save = resources.save.bind(resources);
        resources.save = async (definition) => {
            const saved = await save(definition);
            resources.rows.delete(definition.name as string);
            return saved;
        };
        expect(
            await gateway.write(
                { kind: ItemKind.RESOURCE, name: "gone" },
                bytesOf('{"kind":"CONFIG","value":1}'),
                undefined,
                undefined,
            ),
        ).toBe("");
    });
});

describe("deleting a resource", () => {
    test("deleting the definition deletes the resource", async () => {
        await gateway.remove(POOL);
        expect(remote.resources$.rows.has("pool")).toBe(false);
    });

    test("deleting a service's source alone is refused, and once the service is gone it is a no-op", async () => {
        await expect(gateway.remove(POOL_SOURCE)).rejects.toThrow("delete resources/pool.json to delete the service");
        await gateway.remove(POOL);
        await gateway.remove(POOL_SOURCE);
        await gateway.remove({ kind: ItemKind.SERVICE_SOURCE, name: "flags" });
        expect(remote.resources$.rows.has("flags")).toBe(true);
    });
});

describe("resource names", () => {
    test.each([
        ["abc", true],
        ["stripe-key_2", true],
        ["a".repeat(64), true],
        ["ab", false],
        ["a".repeat(65), false],
        ["bad name", false],
    ])("%s is a resource name: %s", (name, expected) => {
        expect(isResourceName(name)).toBe(expected);
    });
});

describe("setting a secret's value", () => {
    test("a new secret is created with ifVersion 0", () => {
        expect(secretSave("newKey", "sk_test", undefined)).toEqual({
            name: "newKey",
            kind: "SECRET",
            value: "sk_test",
            ifVersion: 0,
        });
    });

    test("an existing secret keeps its description and enabled flag", () => {
        const listed = { name: "key", kind: "SECRET", description: "Stripe", enabled: false, version: 4 };
        expect(secretSave("key", "sk_live", listed)).toEqual({
            name: "key",
            kind: "SECRET",
            value: "sk_live",
            description: "Stripe",
            enabled: false,
            ifVersion: 4,
        });
    });
});

describe("what the tree shows", () => {
    const running = {
        name: "pool",
        kind: "SERVICE",
        enabled: true,
        version: 3,
        updatedBy: "alice",
        exports: ["query", "close"],
        definer: "alice",
        instance: { state: "RUNNING", startedAt: 0, pendingCalls: 2, lastError: "timeout" },
    };

    test("a service shows the state of its instance on the connected node", () => {
        expect(resourceState(running)).toBe("RUNNING · 2 pending");
        expect(resourceState({ ...running, instance: { state: "STOPPED", pendingCalls: 0 } })).toBe("STOPPED");
        expect(resourceState({ ...running, instance: { state: "FAILED" } })).toBe("FAILED");
        expect(resourceState({ ...running, enabled: false })).toBe("disabled");
        expect(resourceState({ ...running, instance: null })).toBeUndefined();
        expect(resourceState({ name: "flags", kind: "CONFIG", enabled: true })).toBeUndefined();
    });

    test("a service's hover names its instance, exports and definer", () => {
        expect(resourceSummary({ ...running, description: "Postgres pool" })).toEqual([
            "Postgres pool",
            "- **kind**: SERVICE",
            "- **version**: 3",
            "- **updatedBy**: alice",
            "- **instance on this node**: RUNNING",
            "- **started**: 1970-01-01T00:00:00.000Z",
            "- **last error**: timeout",
            "- **exports**: query, close",
            "- **runs as**: alice",
        ]);
        expect(resourceSummary({ name: "idle", kind: "SERVICE", exports: null })).toEqual([
            "- **kind**: SERVICE",
            "- **version**: null",
            "- **exports**: none",
        ]);
    });

    test("a secret's hover never holds its value, and a disabled resource says why", () => {
        expect(resourceSummary({ name: "key", kind: "SECRET", version: 1, hasValue: true, enabled: false })).toEqual([
            "- **kind**: SECRET",
            "- **version**: 1",
            "- **value**: set, never shown",
            "- **disabled**: scripts cannot read it",
        ]);
        expect(
            resourceSummary({ name: "pool", kind: { odd: true }, version: 1, disabledReason: "definer lost RUN" }),
        ).toEqual(['- **kind**: {"odd":true}', "- **version**: 1", "- **disabled**: definer lost RUN"]);
        expect(resourceSummary({ name: "key", kind: "SECRET", version: 1 })).toContain("- **value**: not set");
    });
});
