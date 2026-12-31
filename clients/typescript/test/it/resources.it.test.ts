import { beforeAll, describe, expect, test } from "vitest";
import {
    DataPermission,
    ForbiddenError,
    MppClient,
    MppError,
    NotFoundError,
    type Project,
    ResourceKind,
    type Resources,
    isConfigResource,
    isSecretResource,
    isServiceResource,
} from "../../src/index.js";
import { serverIt } from "./server-it.js";

const CAROL_PASSWORD = "Carol-Secret-1234";
const SECRET = "sk_live_0123456789";
const SERVICE =
    "let calls = 0;\nexport async function add(a, b) { calls++; return a + b; }\nexport function count() { return calls; }";
const it = serverIt();
let shop: Project;
let resources: Resources;

function asCarol(): Promise<MppClient> {
    return MppClient.connect(it.settings({ credentials: { username: "carol", password: CAROL_PASSWORD } }));
}

beforeAll(async () => {
    shop = it.client.project("resources_shop");
    await shop.create();
    await it.client
        .admin()
        .users()
        .create("carol", CAROL_PASSWORD, { projectPermissions: { resources_shop: DataPermission.READ } });
    resources = shop.resources();
});

describe("resources", () => {
    test("a config, a secret and a service are saved, listed by kind and reached from a script", async () => {
        expect(
            await resources.save({
                name: "featureFlags",
                kind: ResourceKind.CONFIG,
                value: { beta: true, limit: 3 },
                description: "flags",
            }),
        ).toEqual({ version: 1 });
        expect(await resources.save({ name: "stripeKey", kind: ResourceKind.SECRET, value: SECRET })).toEqual({
            version: 1,
        });
        expect(
            await resources.save({
                name: "adder",
                kind: ResourceKind.SERVICE,
                source: SERVICE,
                options: { callTimeoutMs: 5000, maxPendingCalls: 8 },
            }),
        ).toEqual({ version: 1 });

        const result = await shop.runScript(
            'import resources from "resources";\n' +
                'const adder = resources.get("adder");\n' +
                "await adder.add(1, 2);\n" +
                'console.log("key " + resources.get("stripeKey"));\n' +
                'return { beta: resources.get("featureFlags").beta, sum: await adder.add(20, 22), calls: await adder.count(), names: resources.names().sort() };',
        );
        expect(result.value).toEqual({ beta: true, sum: 42, calls: 2, names: ["adder", "featureFlags", "stripeKey"] });
        expect(result.logs).toEqual(["key [secret:stripeKey]"]);

        const listed = await resources.list();
        expect(listed.map((resource) => resource.name).sort()).toEqual(["adder", "featureFlags", "stripeKey"]);
        for (const resource of listed) {
            expect(resource).toMatchObject({
                enabled: true,
                version: 1,
                updatedBy: "admin",
                disabledReason: undefined,
            });
            expect(resource.createdAt).toBeGreaterThan(0);
        }
        expect(listed.find(isConfigResource)).toMatchObject({
            name: "featureFlags",
            description: "flags",
            value: undefined,
        });
        const key = listed.find(isSecretResource);
        expect(key).toMatchObject({ name: "stripeKey", hasValue: true });
        expect(key?.raw).not.toHaveProperty("value");
        const adder = listed.find(isServiceResource);
        expect(adder).toMatchObject({
            name: "adder",
            options: { callTimeoutMs: 5000, maxPendingCalls: 8 },
            definer: "admin",
            source: undefined,
        });
        expect([...(adder?.exports ?? [])].sort()).toEqual(["add", "count"]);
        expect(adder?.instance?.state).toBe("RUNNING");
        expect(adder?.instance?.startedAt).toBeGreaterThan(0);

        const valued = await resources.list({ names: ["featureFlags", "adder", "stripeKey"], includeValues: true });
        expect(valued.find(isConfigResource)?.value).toEqual({ beta: true, limit: 3 });
        expect(valued.find(isServiceResource)?.source).toBe(SERVICE);
        expect(valued.find(isSecretResource)).toMatchObject({ name: "stripeKey", hasValue: true });
        expect(valued.find(isSecretResource)?.raw).not.toHaveProperty("value");
        expect((await resources.list({ names: ["stripeKey"] })).map((resource) => resource.name)).toEqual([
            "stripeKey",
        ]);
    });

    test("a save checks its version, keeps a secret saved without a value and refuses a kind change", async () => {
        await expect(
            resources.save({ name: "featureFlags", kind: "CONFIG", value: { beta: false }, ifVersion: 7 }),
        ).rejects.toMatchObject({ rawCode: "409-8" });
        expect(
            await resources.save({ name: "featureFlags", kind: "CONFIG", value: { beta: false }, ifVersion: 1 }),
        ).toEqual({ version: 2 });
        expect(
            await resources.save({ name: "stripeKey", kind: "SECRET", description: "live key", enabled: true }),
        ).toEqual({ version: 2 });
        const [secret] = await resources.list({ names: ["stripeKey"] });
        expect(secret).toMatchObject({ kind: "SECRET", description: "live key", hasValue: true, version: 2 });
        const read = await shop.runScript(
            'import resources from "resources";\nreturn [resources.get("stripeKey").length, resources.get("featureFlags").beta];',
        );
        expect(read.value).toEqual([SECRET.length, false]);
        const changed = resources.save({ name: "stripeKey", kind: "CONFIG", value: 1 });
        await expect(changed).rejects.toBeInstanceOf(MppError);
        await expect(changed).rejects.toMatchObject({ rawCode: "400-58" });
        await expect(resources.save({ name: "fresh", kind: "SECRET" })).rejects.toMatchObject({ rawCode: "400-58" });
    });

    test("a reader lists the resources without their values and cannot change them", async () => {
        const carol = await asCarol();
        try {
            const seen = carol.project("resources_shop").resources();
            expect((await seen.list()).map((resource) => resource.name).sort()).toEqual([
                "adder",
                "featureFlags",
                "stripeKey",
            ]);
            await expect(seen.list({ includeValues: true })).rejects.toMatchObject({ rawCode: "403-6" });
            await expect(seen.save({ name: "mine", kind: "CONFIG", value: 1 })).rejects.toBeInstanceOf(ForbiddenError);
            await expect(seen.delete("featureFlags")).rejects.toBeInstanceOf(ForbiddenError);
        } finally {
            await carol.close();
        }
    });

    test("a resource is deleted, and deleting it again is not found", async () => {
        await resources.delete("adder");
        await resources.delete("featureFlags");
        await resources.delete("stripeKey");
        const again = resources.delete("stripeKey");
        await expect(again).rejects.toBeInstanceOf(NotFoundError);
        await expect(again).rejects.toMatchObject({ rawCode: "404-16" });
        expect(await resources.list()).toEqual([]);
        await expect(
            shop.runScript('import resources from "resources";\nreturn resources.get("featureFlags");'),
        ).rejects.toBeInstanceOf(MppError);
    });
});
