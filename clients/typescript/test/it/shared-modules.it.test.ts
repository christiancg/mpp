import { beforeAll, describe, expect, test } from "vitest";
import { DataPermission, ForbiddenError, MppClient, MppError, type SharedModules } from "../../src/index.js";
import { serverIt } from "./server-it.js";

const CAROL_PASSWORD = "Carol-Secret-1234";
const SOURCE = "export const vat = 0.21;\nexport function gross(net) { return net * (1 + vat); }";
const it = serverIt();
let modules: SharedModules;

function asCarol(): Promise<MppClient> {
    return MppClient.connect(it.settings({ credentials: { username: "carol", password: CAROL_PASSWORD } }));
}

beforeAll(async () => {
    await it.client.project("shared_shop").create();
    await it.client.project("shared_other").create();
    await it.client
        .admin()
        .users()
        .create("carol", CAROL_PASSWORD, { projectPermissions: { shared_shop: DataPermission.READ } });
    modules = it.client.sharedModules();
});

describe("shared modules", () => {
    test("an admin saves a module shared with one project, which lists it and imports it", async () => {
        const saved = await modules.save({
            name: "pricing",
            source: SOURCE,
            description: "VAT",
            projects: ["shared_shop"],
        });
        expect(saved).toEqual({ version: 1 });
        const [listed, ...others] = await modules.list();
        expect(others).toEqual([]);
        expect(listed).toMatchObject({
            name: "pricing",
            description: "VAT",
            allProjects: false,
            projects: ["shared_shop"],
            version: 1,
            enabled: true,
            source: undefined,
            updatedBy: "admin",
        });
        expect(listed?.sourceHash).toEqual(expect.any(String));
        expect(listed?.createdAt).toBeGreaterThan(0);
        const [withSource] = await modules.list({ includeSource: true });
        expect(withSource?.source).toBe(SOURCE);
        expect((await modules.list({ project: "shared_shop" })).map((module) => module.name)).toEqual(["pricing"]);
        expect(await modules.list({ project: "shared_other" })).toEqual([]);
        await it.client.project("shared_shop").procedures().save({
            name: "gross_total",
            source: 'import { gross } from "shared/pricing";\nimport args from "args";\nreturn gross(args.net);',
        });
        const result = await it.client.project("shared_shop").procedures().call("gross_total", { net: 100 });
        expect(result.value).toBe(121);
        await expect(
            it.client.project("shared_other").runScript('import { vat } from "shared/pricing";\nreturn vat;'),
        ).rejects.toBeInstanceOf(MppError);
        await expect(
            modules.save({ name: "pricing", source: SOURCE, projects: ["shared_shop"], ifVersion: 0 }),
        ).rejects.toMatchObject({ rawCode: "409-8" });
    });

    test("a reader lists the module without its source and cannot save one", async () => {
        const carol = await asCarol();
        try {
            const [seen] = await carol.sharedModules().list();
            expect(seen).toMatchObject({ name: "pricing", projects: ["shared_shop"], sourceHash: undefined });
            expect((await carol.sharedModules().list({ project: "shared_shop" })).map((module) => module.name)).toEqual(
                ["pricing"],
            );
            await expect(
                carol.sharedModules().list({ project: "shared_shop", includeSource: true }),
            ).rejects.toMatchObject({ rawCode: "403-6" });
            const refused = carol.sharedModules().save({ name: "mine", source: SOURCE, allProjects: true });
            await expect(refused).rejects.toBeInstanceOf(ForbiddenError);
            await expect(refused).rejects.toMatchObject({ rawCode: "403-1" });
            await expect(carol.sharedModules().delete("pricing")).rejects.toBeInstanceOf(ForbiddenError);
        } finally {
            await carol.close();
        }
    });

    test("a module is deleted, and deleting it again succeeds", async () => {
        await modules.delete("pricing");
        await modules.delete("pricing");
        expect(await modules.list()).toEqual([]);
        await expect(
            it.client.project("shared_shop").procedures().call("gross_total", { net: 1 }),
        ).rejects.toBeInstanceOf(MppError);
    });
});
