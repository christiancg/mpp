import { describe, expect, test } from "vitest";
import { ConflictError, field, MppError, TextMatch, type Document, type Filter, type Value } from "../../src/index.js";
import { serverIt } from "./server-it.js";

const it = serverIt();

function named(entries: Value | undefined, name: string): Document {
    const matching = (Array.isArray(entries) ? entries : []).filter(
        (entry) => entry !== null && typeof entry === "object" && !Array.isArray(entry) && "name" in entry,
    ) as Document[];
    const [entry, ...others] = matching.filter((candidate) => candidate.name === name);
    if (entry === undefined || others.length > 0) {
        throw new Error(`expected one entry named ${name}, got ${JSON.stringify(entries)}`);
    }
    return entry;
}

function textIndexStats(stats: Document): Document {
    const collection = named(named(stats.projects, "text_index_it").collections, "posts");
    return { indexes: collection.indexes ?? null, textIndexes: collection.textIndexes ?? null };
}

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

    test("a project is created with quotas and they are changed and reset", async () => {
        const project = it.client.project("quota_it");
        await project.create({ collections: 2, dataBytes: 1048576 });
        const changed = await project.setQuotas({ collections: 5, dataBytes: null });
        expect(Object.keys(changed)).toHaveLength(15);
        expect(changed.collections).toEqual({ limit: 5, unlimited: false, overridden: true });
        expect(changed.dataBytes?.overridden).toBe(false);
        expect(changed.services?.overridden).toBe(false);
        await project.collection("orders").create();
        const quotas = named((await project.stats()).projects, "quota_it").quotas as Document;
        expect(quotas.collections).toEqual({ limit: 5, unlimited: false, overridden: true, used: 1 });
        await expect(project.setQuotas({})).rejects.toMatchObject({ rawCode: "400-63" });
        await project.drop();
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
        await users.bulkSave([
            { _id: "u1", email: "a@x", status: "on" },
            { _id: "u2", email: "b@x", status: "off" },
        ]);
        await users.indexes().create("email", "status");
        await users.indexes().create("email");
        expect(await users.query().filter(field("email").eq("A@X")).count()).toBe(1);
        expect((await users.indexes().reindex("email")).rebuiltFields).toEqual(["email"]);
        expect((await users.indexes().reindex()).rebuiltFields).toHaveLength(2);
        expect((await users.indexes().reindexPrimaryKey()).primaryKeyEntryCount).toBe(2);
        await users.indexes().drop("status");
        await users.indexes().drop("status");
        expect(await users.query().filter(field("status").eq("on")).count()).toBe(1);
    });

    test("a text index answers TEXT filters, is listed apart, rebuilt and dropped", async () => {
        const project = it.client.project("text_index_it");
        await project.create();
        const posts = project.collection("posts");
        await posts.create();
        await posts.bulkSave([
            { _id: "p1", title: "Red running shoes" },
            { _id: "p2", title: "Blue shoes for running" },
            { _id: "p3", title: "A red scarf" },
        ]);
        await posts.indexes().createText("title");
        const matching = async (filter: Filter) =>
            (await posts.query().filter(filter).toArray()).map((row) => row._id).sort();
        expect(await matching(field("title").text("RED shoes"))).toEqual(["p1"]);
        expect(await matching(field("title").text("red blue", { match: TextMatch.ANY }))).toEqual(["p1", "p2", "p3"]);
        expect(await matching(field("title").text("shoes for", { match: TextMatch.PHRASE }))).toEqual(["p2"]);
        expect(await matching(field("title").text("run", { prefix: true }))).toEqual(["p1", "p2"]);
        expect(textIndexStats(await project.stats())).toEqual({ indexes: [], textIndexes: ["title"] });
        expect((await posts.indexes().reindex("title")).rebuiltFields).toEqual(["title"]);
        await posts.indexes().dropText("title");
        expect(textIndexStats(await project.stats())).toEqual({ indexes: [], textIndexes: [] });
        expect(await matching(field("title").text("RED shoes"))).toEqual(["p1"]);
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
