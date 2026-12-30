import { applyEdits } from "jsonc-parser";
import { GlobalPermission, MppClient, MppError, TriggerEvent, TriggerTiming } from "mpp-client";
import { beforeAll, describe, expect, test } from "vitest";
import { ClientGateway } from "../../src/core/catalogue.js";
import { bytesOf } from "../../src/core/codecs.js";
import { indexesIn } from "../../src/core/indexes.js";
import { addEdit, type Grant, listsIn } from "../../src/core/json-lists.js";
import { ItemKind } from "../../src/core/layout.js";
import { isAdmin, permissionsOf, permissionsText } from "../../src/core/permissions.js";
import { ADMIN, serverIt } from "./support.js";

const it = serverIt();
const PROJECT = "admin_shop";
const OTHER = "admin_other";
const USER = "admin_bob";
const FIRST = "Bob-First-7kP2";
const SECOND = "Bob-Second-3mQ8";

function connectAs(username: string, password: string): Promise<MppClient> {
    return MppClient.connect(it.settings({ credentials: { username, password } }));
}

async function userInfo(username: string) {
    const user = (await it.client.admin().users().list()).find((candidate) => candidate.username === username);
    if (user === undefined) {
        throw new Error(`${username} is not listed`);
    }
    return user;
}

async function failureCode(attempt: Promise<unknown>): Promise<string | undefined> {
    return attempt.then(
        () => "succeeded",
        (failure: unknown) => (failure instanceof MppError ? failure.rawCode : String(failure)),
    );
}

beforeAll(async () => {
    for (const project of [PROJECT, OTHER]) {
        await it.client.project(project).create();
    }
    await it.client.project(PROJECT).collection("orders").create();
});

describe("users", () => {
    test("a user is created, listed, given a password by an admin, and deleted", async () => {
        await it.client.admin().users().create(USER, FIRST);
        expect((await userInfo(USER)).admin).toBe(false);
        const bob = await connectAs(USER, FIRST);
        expect(await isAdmin(bob)).toBe(false);
        expect(await isAdmin(it.client)).toBe(true);
        await bob.close();

        await it.client.admin().users().setPassword(USER, SECOND);
        expect(await failureCode(connectAs(USER, FIRST))).toMatch(/^401/);
        const again = await connectAs(USER, SECOND);
        await again.changePassword(SECOND, FIRST);
        await again.close();
        await (await connectAs(USER, FIRST)).close();

        await it.client.admin().users().delete(USER);
        expect((await it.client.admin().users().list()).some((user) => user.username === USER)).toBe(false);
    });

    test("the permissions document is applied and reads back the same", async () => {
        await it.client.admin().users().create(USER, FIRST);
        const text = JSON.stringify({
            admin: false,
            globalPermissions: ["CREATE_PROJECT"],
            projectPermissions: { [PROJECT]: "READ" },
            collectionPermissions: { [`${PROJECT}|orders`]: "READ_WRITE" },
            scriptPermissions: { [PROJECT]: "RUN" },
        });
        await it.client.admin().users().changePermissions(USER, permissionsOf(text));
        expect(JSON.parse(permissionsText(await userInfo(USER)))).toEqual(JSON.parse(text));
        await it.client.admin().users().changePermissions(USER, permissionsOf("{}"));
        expect(JSON.parse(permissionsText(await userInfo(USER)))).toEqual({
            admin: false,
            globalPermissions: [],
            projectPermissions: {},
            collectionPermissions: {},
            scriptPermissions: {},
        });
        await it.client.admin().users().delete(USER);
    });

    test("a permissions document built only through the + lenses' edits is applied as written", async () => {
        await it.client.admin().users().create(USER, FIRST);
        const add = (text: string, id: string, entry: string | Grant): string => {
            const location = listsIn("permissions", text).find((candidate) => candidate.field.id === id);
            if (location === undefined) {
                throw new Error(`${id} is not in the document`);
            }
            return applyEdits(text, addEdit(text, location, entry));
        };
        let text = permissionsText(await userInfo(USER));
        for (const permission of Object.values(GlobalPermission)) {
            text = add(text, "permissions.globalPermissions", permission);
        }
        text = add(text, "permissions.projectPermissions", { key: OTHER, level: "READ_WRITE" });
        text = add(text, "permissions.collectionPermissions", { key: `${PROJECT}|orders`, level: "READ" });
        text = add(text, "permissions.scriptPermissions", { key: PROJECT, level: "MANAGE" });
        await it.client.admin().users().changePermissions(USER, permissionsOf(text));
        expect(JSON.parse(permissionsText(await userInfo(USER)))).toEqual({
            admin: false,
            globalPermissions: Object.values(GlobalPermission).sort(),
            projectPermissions: { [OTHER]: "READ_WRITE" },
            collectionPermissions: { [`${PROJECT}|orders`]: "READ" },
            scriptPermissions: { [PROJECT]: "MANAGE" },
        });
        await it.client.admin().users().delete(USER);
    });

    test("the last admin can't be demoted", async () => {
        const demote = it.client.admin().users().changePermissions(ADMIN, permissionsOf('{"admin": false}'));
        expect(await failureCode(demote)).toBe("400-5");
        expect((await userInfo(ADMIN)).admin).toBe(true);
    });
});

describe("projects and collections", () => {
    test("owners are set and read back from the users' owned projects", async () => {
        await it.client.admin().users().create("admin_owner", FIRST);
        await it.client.project(PROJECT).setOwners(["admin_owner"]);
        expect((await userInfo("admin_owner")).ownedProjects).toEqual([PROJECT]);
        await it.client.project(PROJECT).setOwners([]);
        expect((await userInfo("admin_owner")).ownedProjects).toEqual([]);
    });

    test("reindex rebuilds the indexed fields and the primary key", async () => {
        const orders = it.client.project(PROJECT).collection("orders");
        await orders.bulkSave([
            { _id: "o1", total: 1 },
            { _id: "o2", total: 2 },
        ]);
        await orders.indexes().create("total");
        const indexed = indexesIn(await it.client.project(PROJECT).stats(), PROJECT).get("orders");
        expect(indexed?.map((index) => index.field)).toEqual(["total"]);
        expect((await orders.indexes().reindex()).rebuiltFields).toEqual(["total"]);
        expect((await orders.indexes().reindex("total")).rebuiltFields).toEqual(["total"]);
        expect((await orders.indexes().reindexPrimaryKey()).primaryKeyEntryCount).toBe(2);
    });

    test("a trigger test answers for every event", async () => {
        const project = it.client.project(PROJECT);
        await project.procedures().save({
            name: "require_total",
            source:
                "export default function (document) {\n" +
                '  if (document.total == null) { throw new Error("total missing"); }\n  return true;\n}',
        });
        await project
            .collection("orders")
            .triggers()
            .save({
                name: "guard",
                procedureName: "require_total",
                events: [TriggerEvent.CREATED, TriggerEvent.UPDATED, TriggerEvent.DELETED],
                timing: TriggerTiming.BEFORE,
            });
        for (const event of Object.values(TriggerEvent)) {
            const result = await project.collection("orders").triggers().test("guard", event, { _id: "t1", total: 1 });
            expect(result.decision, event).not.toBe("");
        }
    });

    test("a single node has no in-doubt distributed transactions", async () => {
        expect(await it.client.admin().transactions().list()).toEqual([]);
    });

    test("a collection and a project are dropped", async () => {
        await it.client.project(OTHER).collection("gone").create();
        await it.client.project(OTHER).collection("gone").drop();
        expect(await it.client.project(OTHER).listCollections()).not.toContain("gone");
        await it.client.project(OTHER).drop();
        expect(await it.client.listProjects()).not.toContain(OTHER);
    });
});

describe("shared modules", () => {
    test("an admin's push keeps the module's scope, and a non-admin's is refused", async () => {
        await it.client.project(OTHER).create();
        await it.client.sharedModules().save({
            name: "helpers",
            source: "export const one = 1;",
            projects: [PROJECT, OTHER],
        });
        const gateway = ClientGateway.of(it.client, PROJECT);
        const item = { kind: ItemKind.SHARED_MODULE, name: "helpers" };
        const base = await gateway.entry(item);
        expect(base?.version).toBe(1);
        const version = await gateway.write(
            item,
            bytesOf("export const one = 2;"),
            base === undefined ? undefined : { version: base.version, hash: base.hash ?? "" },
            undefined,
        );
        expect(version).toBe(2);
        const saved = (await it.client.sharedModules().list({ includeSource: true })).find((m) => m.name === "helpers");
        expect(saved).toMatchObject({
            projects: [OTHER, PROJECT],
            allProjects: false,
            source: "export const one = 2;",
        });

        await it.client
            .admin()
            .users()
            .create("admin_writer", FIRST, { scriptPermissions: { [PROJECT]: "MANAGE" } });
        const writer = await connectAs("admin_writer", FIRST);
        const refused = ClientGateway.of(writer, PROJECT).write(
            item,
            bytesOf("x"),
            { version: 2, hash: "" },
            undefined,
        );
        expect(await failureCode(refused)).toMatch(/^403/);
        await writer.close();

        await gateway.remove(item);
        expect((await it.client.sharedModules().list()).some((m) => m.name === "helpers")).toBe(false);
    });
});
