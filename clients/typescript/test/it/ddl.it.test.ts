import { describe, expect, test } from "vitest";
import { ConflictError, field, MppError } from "../../src/index.js";
import { serverIt } from "./server-it.js";

const it = serverIt();

describe("projects, collections, indexes and schemas", () => {
    test("projects and collections are created, listed and dropped", async () => {
        const project = it.client.project("ddl_it");
        await project.create();
        expect(await it.client.listProjects()).toContain("ddl_it");
        const orders = project.collection("orders");
        await orders.create();
        expect(await project.listCollections()).toEqual(["orders"]);
        await orders.drop();
        expect(await project.listCollections()).toEqual([]);
        await project.drop();
        expect(await it.client.listProjects()).not.toContain("ddl_it");
    });

    test("names differing only by case and reserved names are refused", async () => {
        await it.client.project("Case_db").create();
        const conflict = it.client.project("case_DB").create();
        await expect(conflict).rejects.toBeInstanceOf(ConflictError);
        await expect(conflict).rejects.toMatchObject({ rawCode: "409-11" });
        await expect(it.client.project("Admin").create()).rejects.toBeInstanceOf(MppError);
        expect(() => it.client.project("no")).toThrow(TypeError);
    });

    test("indexes are created several at once, recreated, dropped and rebuilt", async () => {
        const project = it.client.project("index_it");
        await project.create();
        const users = project.collection("users");
        await users.create();
        await users.saveAll([
            { _id: "u1", email: "a@x", status: "on" },
            { _id: "u2", email: "b@x", status: "off" },
        ]);
        await users.indexes().create("email", "status");
        await users.indexes().create("email");
        expect(await users.query().filter(field("email").eq("A@X")).count()).toBe(1);
        expect((await users.indexes().reindex("email")).rebuiltFields).toEqual(["email"]);
        expect((await users.indexes().reindex()).rebuiltFields).toHaveLength(2);
        expect((await users.indexes().reindexPrimaryKey()).primaryKeyEntries).toBe(2);
        await users.indexes().drop("status");
        await users.indexes().drop("status");
        expect(await users.query().filter(field("status").eq("on")).count()).toBe(1);
    });

    test("a unique compound index refuses a duplicate", async () => {
        const project = it.client.project("unique_it");
        await project.create();
        const users = project.collection("users");
        await users.create();
        await users.indexes().createCompound("tenantId", "role");
        await users.indexes().createUnique("tenantId", "email");
        await users.save({ _id: "u1", tenantId: "t1", email: "ana@x", role: "r" });
        await users.save({ _id: "u2", tenantId: "t2", email: "ana@x", role: "r" });
        const duplicate = users.save({ _id: "u3", tenantId: "t1", email: "ANA@x" });
        await expect(duplicate).rejects.toBeInstanceOf(ConflictError);
        await expect(duplicate).rejects.toMatchObject({ rawCode: "409-26" });
        await expect(users.indexes().createUnique("role")).rejects.toMatchObject({ rawCode: "409-26" });
        await users.indexes().drop("tenantId,email");
        await users.save({ _id: "u3", tenantId: "t1", email: "ANA@x" });
    });

    test("a schema is enforced until deleted", async () => {
        const project = it.client.project("schema_it");
        await project.create();
        const people = project.collection("people");
        await people.create();
        expect(await people.schema().get()).toBeUndefined();
        await people.schema().save({
            type: "object",
            required: ["name"],
            properties: { name: { type: "string", minLength: 1 } },
        });
        expect((await people.schema().get())?.type).toBe("object");
        await expect(people.save({ _id: "p1" })).rejects.toMatchObject({ rawCode: "400-7" });
        await people.save({ _id: "p1", name: "Ana" });
        await people.schema().delete();
        await people.save({ _id: "p2" });
        expect(await people.findById("p2")).toBeDefined();
    });
});
