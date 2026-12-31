import { MppClient } from "mpp-client";
import { afterAll, beforeAll, describe, expect, test } from "vitest";
import { ItemKind } from "../../src/core/layout.js";
import { MirrorHarness, serverIt } from "./support.js";

const it = serverIt();
const PROJECT = "guarded_shop";
const READER = "reader";
const READER_PASSWORD = "Reader-Pass-7xK2";
let reader: MppClient;
let mirror: MirrorHarness;

beforeAll(async () => {
    const project = it.client.project(PROJECT);
    await project.create();
    await project.collection("orders").create();
    await project.procedures().save({ name: "secret", source: "return 1;" });
    await project.files().write("/readme.txt", "hello");
    await it.client
        .admin()
        .users()
        .create(READER, READER_PASSWORD, { projectPermissions: { [PROJECT]: "READ" } });
    reader = await MppClient.connect(it.settings({ credentials: { username: READER, password: READER_PASSWORD } }));
    mirror = new MirrorHarness(reader, PROJECT);
});

afterAll(async () => {
    mirror.dispose();
    await reader.close();
});

describe("a user who may only read", () => {
    test("pulls what it may read and sees procedure sources as not allowed", async () => {
        const listing = await mirror.gateway.listing([]);
        expect(listing.forbidden.has(ItemKind.PROCEDURE)).toBe(true);
        expect(listing.entries.has("procedures/secret.js")).toBe(false);
        await mirror.pull();
        expect(mirror.read("files/readme.txt")).toBe("hello");
        expect(Object.keys(mirror.state.items)).not.toContain("procedures/secret.js");
    });

    test("a push is refused by the server and reported, not thrown", async () => {
        await mirror.write("files/readme.txt", "changed");
        const outcome = (await mirror.push()).outcomes[0];
        expect(outcome).toMatchObject({ path: "files/readme.txt", kind: "refused" });
        expect(outcome?.kind === "refused" ? outcome.code : undefined).toMatch(/^403-/);
        expect(await it.client.project(PROJECT).files().readText("/readme.txt")).toBe("hello");
    });

    test("a schema for a collection it may not create is refused with the reason, and nothing is created", async () => {
        await mirror.write("collections/invoices/schema.json", '{"type":"object"}');
        const outcome = (await mirror.push()).outcomes.find(
            (candidate) => candidate.path === "collections/invoices/schema.json",
        );
        expect(outcome).toMatchObject({ kind: "refused" });
        expect(outcome?.kind === "refused" ? outcome.message : "").toMatch(/^cannot create the collection invoices: /);
        expect(outcome?.kind === "refused" ? outcome.code : undefined).toMatch(/^403-/);
        expect(await it.client.project(PROJECT).listCollections()).toEqual(["orders"]);
    });
});
