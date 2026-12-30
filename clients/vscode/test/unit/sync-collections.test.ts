import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { ForbiddenError } from "mpp-client";
import { afterEach, beforeEach, describe, expect, test } from "vitest";
import { ClientGateway } from "../../src/core/catalogue.js";
import { writeLocal } from "../../src/core/local.js";
import { pushPlan } from "../../src/core/plans.js";
import type { MirrorState } from "../../src/core/state.js";
import { inspect, push } from "../../src/core/sync.js";
import { FakeProject } from "./support/fake-project.js";

const TRIGGER = '{"name":"sendMail","procedureName":"sendMail","events":["CREATED"]}';

let root: string;
let remote: FakeProject;
let gateway: ClientGateway;
let state: MirrorState;

async function edit(path: string, text: string): Promise<void> {
    await writeLocal(root, path, new TextEncoder().encode(text));
}

async function pushAll(): Promise<Awaited<ReturnType<typeof push>>> {
    const result = await push(root, state, gateway, pushPlan(await inspect(root, state, gateway)));
    state = result.state;
    return result;
}

function created(): string[] {
    return remote.calls.filter((call) => call.startsWith("CREATE_COLLECTION"));
}

beforeEach(() => {
    root = mkdtempSync(join(tmpdir(), "mpp-vscode-collections-"));
    remote = new FakeProject();
    gateway = new ClientGateway(remote.asProject(), remote.asSharedModules());
    state = { connection: "local", project: "shop", items: {} };
});

afterEach(() => {
    rmSync(root, { recursive: true, force: true });
});

describe("push into collections the project does not have yet", () => {
    test("creates each collection once, before its schema, indexes, triggers and documents", async () => {
        await edit("procedures/sendMail.js", "return null;");
        await edit("collections/users/schema.json", '{"type":"object"}');
        await edit("collections/sessions/indexes.json", '["expiresAt", "userId"]');
        await edit("collections/outbox/triggers/sendMail.json", TRIGGER);
        await edit("collections/outbox/indexes.json", '["sentAt"]');
        await edit("data/orders/o1.json", '{"_id":"o1","total":5}');
        const result = await pushAll();
        expect(result.outcomes.filter((outcome) => outcome.kind !== "pushed")).toEqual([]);
        expect(created()).toEqual([
            "CREATE_COLLECTION orders",
            "CREATE_COLLECTION outbox",
            "CREATE_COLLECTION sessions",
            "CREATE_COLLECTION users",
        ]);
        expect(remote.calls.indexOf("CREATE_COLLECTION sessions")).toBeLessThan(
            remote.calls.indexOf("CREATE_INDEX sessions expiresAt,userId"),
        );
        expect(remote.schemas.get("users")).toEqual({ type: "object" });
        expect(remote.indexes.get("sessions")).toEqual(["expiresAt", "userId"]);
        expect(remote.triggers$.rows.get("sendMail")?.raw.collection).toBe("outbox");
        expect(remote.documents.get("orders")?.get("o1")).toEqual({ _id: "o1", total: 5 });
    });

    test("leaves an existing collection alone and creates nothing for items outside collections", async () => {
        remote.collections.add("users");
        await edit("collections/users/schema.json", '{"type":"object"}');
        await edit("procedures/lib.js", "export default 1;");
        const result = await pushAll();
        expect(result.outcomes.map((outcome) => outcome.kind)).toEqual(["pushed", "pushed"]);
        expect(created()).toEqual([]);
        await edit("procedures/lib.js", "export default 2;");
        await pushAll();
        expect(created()).toEqual([]);
    });

    test("a collection that cannot be created refuses only its own items", async () => {
        remote.failCollectionCreate = new ForbiddenError("Not authorized", { rawCode: "403-1" });
        await edit("collections/users/schema.json", '{"type":"object"}');
        await edit("collections/users/indexes.json", '["email"]');
        await edit("procedures/lib.js", "export default 1;");
        const result = await pushAll();
        expect(result.outcomes).toContainEqual({ path: "procedures/lib.js", kind: "pushed", version: 1 });
        const refused = result.outcomes.filter((outcome) => outcome.kind === "refused");
        expect(refused.map((outcome) => outcome.path).sort()).toEqual([
            "collections/users/indexes.json",
            "collections/users/schema.json",
        ]);
        expect(refused[0]).toMatchObject({
            message: "cannot create the collection users: Not authorized",
            code: "403-1",
        });
        expect(created()).toEqual(["CREATE_COLLECTION users"]);
        expect(state.items["collections/users/schema.json"]).toBeUndefined();
        remote.failCollectionCreate = undefined;
        const retried = await pushAll();
        expect(retried.outcomes.map((outcome) => outcome.kind)).toEqual(["pushed", "pushed"]);
    });

    test("a refused collection listing refuses the collection items and still pushes the rest", async () => {
        await edit("collections/users/schema.json", '{"type":"object"}');
        await edit("procedures/lib.js", "export default 1;");
        const plan = pushPlan(await inspect(root, state, gateway));
        remote.schemasForbidden = true;
        const result = await push(root, state, gateway, plan);
        expect(result.outcomes).toEqual([
            { path: "procedures/lib.js", kind: "pushed", version: 1 },
            {
                path: "collections/users/schema.json",
                kind: "refused",
                message: "cannot create the collection users: not allowed",
                code: "403-1",
                line: undefined,
                column: undefined,
            },
        ]);
        expect(created()).toEqual([]);
    });

    test("a failure that is not a refusal still stops the push", async () => {
        remote.failCollectionCreate = new Error("connection reset");
        await edit("collections/users/schema.json", '{"type":"object"}');
        await expect(push(root, state, gateway, pushPlan(await inspect(root, state, gateway)))).rejects.toThrow(
            "connection reset",
        );
    });
});
