import { readdirSync, readFileSync, rmSync } from "node:fs";
import { join } from "node:path";
import { MppClient, type Project } from "mpp-client";
import { afterAll, beforeAll, describe, expect, test } from "vitest";
import { ClientGateway } from "../../src/core/catalogue.js";
import { ItemKind } from "../../src/core/layout.js";
import { NEW_SECRET_REFUSAL, secretSave, VALUE_HIDDEN } from "../../src/core/resources.js";
import { MirrorHarness, serverIt } from "./support.js";

const it = serverIt();
const PROJECT = "resources_mirror";
const READER = "resources_reader";
const READER_PASSWORD = "Reader-Pass-4mQ8";
const SECRET = "sk_live_mirror_42";
const SERVICE = "export async function add(a, b) { return a + b; }\n";
let project: Project;
let mirror: MirrorHarness;
let reader: MppClient;

async function run(script: string): Promise<unknown> {
    return (await project.runScript(`import resources from "resources";\n${script}`)).value;
}

function everythingOnDisk(root: string): string {
    return readdirSync(join(root, "resources"))
        .map((name) => readFileSync(join(root, "resources", name), "utf8"))
        .concat(readFileSync(join(root, ".mpp", "state.json"), "utf8"))
        .join("\n");
}

beforeAll(async () => {
    project = it.client.project(PROJECT);
    await project.create();
    const resources = project.resources();
    await resources.save({ name: "featureFlags", kind: "config", value: { beta: true }, description: "flags" });
    await resources.save({ name: "stripeKey", kind: "secret", value: SECRET, description: "Stripe" });
    await resources.save({ name: "adder", kind: "service", source: SERVICE, options: { callTimeoutMs: 5000 } });
    await it.client
        .admin()
        .users()
        .create(READER, READER_PASSWORD, { projects: { [PROJECT]: "READ" } });
    reader = await MppClient.connect(it.settings({ credentials: { username: READER, password: READER_PASSWORD } }));
    mirror = new MirrorHarness(it.client, PROJECT);
});

afterAll(async () => {
    mirror.dispose();
    await reader.close();
});

describe("resources in a mirror", () => {
    test("a pull writes each definition and the service's source, never the secret's value", async () => {
        const pulled = await mirror.pull();
        expect(pulled.pulled.filter((path) => path.startsWith("resources/")).sort()).toEqual([
            "resources/adder.js",
            "resources/adder.json",
            "resources/featureFlags.json",
            "resources/stripeKey.json",
        ]);
        expect(JSON.parse(mirror.read("resources/featureFlags.json"))).toMatchObject({
            kind: "config",
            value: { beta: true },
        });
        expect(JSON.parse(mirror.read("resources/stripeKey.json"))).toEqual({
            name: "stripeKey",
            kind: "secret",
            description: "Stripe",
            enabled: true,
        });
        expect(JSON.parse(mirror.read("resources/adder.json"))).toMatchObject({
            kind: "service",
            options: { callTimeoutMs: 5000 },
        });
        expect(mirror.read("resources/adder.js")).toBe(SERVICE);
        expect(everythingOnDisk(mirror.root)).not.toContain(SECRET);
        expect((await mirror.pull()).pulled).toEqual([]);
    });

    test("an edited config and service source reach the scripts", async () => {
        await mirror.write("resources/featureFlags.json", '{ "kind": "config", "value": { "beta": false } }\n');
        await mirror.write("resources/adder.js", "export async function add(a, b) { return a + b + 1; }\n");
        const pushed = await mirror.push();
        expect(pushed.outcomes.map((outcome) => `${outcome.kind} ${outcome.path}`).sort()).toEqual([
            "pushed resources/adder.js",
            "pushed resources/featureFlags.json",
        ]);
        expect(
            await run(
                'return { beta: resources.get("featureFlags").beta, sum: await resources.get("adder").add(1, 2) };',
            ),
        ).toEqual({
            beta: false,
            sum: 4,
        });
        expect((await mirror.pull()).pulled).toEqual([]);
    });

    test("a secret's description is pushed and its sealed value kept, and a new secret is refused", async () => {
        await mirror.write("resources/stripeKey.json", '{ "kind": "secret", "description": "live key" }\n');
        await mirror.write("resources/newKey.json", '{ "kind": "secret" }\n');
        const pushed = await mirror.push();
        expect(pushed.outcomes).toEqual(
            expect.arrayContaining([
                expect.objectContaining({ path: "resources/stripeKey.json", kind: "pushed" }),
                expect.objectContaining({
                    path: "resources/newKey.json",
                    kind: "refused",
                    message: `resources/newKey.json: ${NEW_SECRET_REFUSAL}`,
                }),
            ]),
        );
        const [stored] = await project.resources().list({ names: ["stripeKey"] });
        expect(stored?.description).toBe("live key");
        expect(await run(`return resources.get("stripeKey") === ${JSON.stringify(SECRET)};`)).toBe(true);
        rmSync(join(mirror.root, "resources", "newKey.json"));
        await project.resources().save(secretSave("newKey", "sk_new", undefined));
        expect(await run('return resources.get("newKey") === "sk_new";')).toBe(true);
    });

    test("a new service written as two files is created and callable", async () => {
        await mirror.write("resources/greeter.json", '{ "kind": "service", "description": "says hi" }\n');
        await mirror.write("resources/greeter.js", 'export function hello(name) { return "hi " + name; }\n');
        const pushed = await mirror.push();
        expect(pushed.outcomes.map((outcome) => `${outcome.kind} ${outcome.path}`)).toEqual(
            expect.arrayContaining(["pushed resources/greeter.js", "pushed resources/greeter.json"]),
        );
        expect(await run('return await resources.get("greeter").hello("ada");')).toBe("hi ada");
        const [greeter] = await project.resources().list({ names: ["greeter"] });
        expect(greeter).toMatchObject({ kind: "service", version: 1, description: "says hi" });
    });

    test("a reader without script MANAGE sees placeholders and no resource files", async () => {
        const gateway = ClientGateway.of(reader, PROJECT);
        expect(new TextDecoder().decode(await gateway.read({ kind: ItemKind.SERVICE_SOURCE, name: "adder" }))).toBe(
            VALUE_HIDDEN,
        );
        expect(new TextDecoder().decode(await gateway.read({ kind: ItemKind.RESOURCE, name: "featureFlags" }))).toBe(
            VALUE_HIDDEN,
        );
        expect(
            JSON.parse(new TextDecoder().decode(await gateway.read({ kind: ItemKind.RESOURCE, name: "stripeKey" }))),
        ).toMatchObject({ kind: "secret" });
        const listing = await gateway.listing([]);
        expect(listing.forbidden.has(ItemKind.RESOURCE)).toBe(true);
        expect(listing.forbidden.has(ItemKind.SERVICE_SOURCE)).toBe(true);
    });

    test("deleting both files of a service deletes it on the server", async () => {
        rmSync(join(mirror.root, "resources", "greeter.js"));
        rmSync(join(mirror.root, "resources", "greeter.json"));
        const pushed = await mirror.push(true);
        expect(pushed.outcomes.map((outcome) => `${outcome.kind} ${outcome.path}`)).toEqual(
            expect.arrayContaining(["deleted resources/greeter.json", "deleted resources/greeter.js"]),
        );
        expect(await project.resources().list({ names: ["greeter"] })).toEqual([]);
    });
});
