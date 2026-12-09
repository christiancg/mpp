import { statSync } from "node:fs";
import { join } from "node:path";
import { MppClient } from "mpp-client";
import { afterAll, beforeAll, describe, expect, test } from "vitest";
import { ClientGateway } from "../../src/core/catalogue.js";
import { SHARED_MODULE_REFUSAL } from "../../src/core/classify.js";
import { prepareJsProject } from "../../src/core/js-project.js";
import { ItemKind } from "../../src/core/layout.js";
import { SOURCE_HIDDEN } from "../../src/core/shared-modules.js";
import { DECLARATIONS_FOLDER, typeErrors } from "../unit/support/js-check.js";
import { jsService } from "../unit/support/js-service.js";
import { MirrorHarness, serverIt } from "./support.js";

const it = serverIt();
const PROJECT = "shared_shop";
const READER = "shared_reader";
const READER_PASSWORD = "Reader-Pass-7xK2";
const PRICING = "export const vat = 0.21;\nexport function gross(net = 0) { return net * (1 + vat); }\n";
const TOTAL = 'import { gross } from "shared/pricing";\nimport args from "args";\nreturn gross(args.net);\n';
const PRICING_ITEM = { kind: ItemKind.SHARED_MODULE, name: "pricing" };
let mirror: MirrorHarness;
let reader: MppClient;

beforeAll(async () => {
    const project = it.client.project(PROJECT);
    await project.create();
    await it.client.project("shared_other").create();
    await it.client.sharedModules.save({ name: "pricing", source: PRICING, description: "VAT", projects: [PROJECT] });
    await it.client.sharedModules.save({ name: "billing", source: "export const x = 1;", projects: ["shared_other"] });
    await project.procedures().save({ name: "total", script: TOTAL });
    await it.client
        .admin()
        .users()
        .create(READER, READER_PASSWORD, { projects: { [PROJECT]: "READ" } });
    reader = await MppClient.connect(it.settings({ credentials: { username: READER, password: READER_PASSWORD } }));
    mirror = new MirrorHarness(it.client, PROJECT);
    await prepareJsProject(mirror.root, DECLARATIONS_FOLDER);
});

afterAll(async () => {
    mirror.dispose();
    await reader.close();
});

describe("shared modules in a mirror", () => {
    test("a pull writes the modules shared with the project, read-only, and the remote copy opens", async () => {
        const pulled = await mirror.pull();
        expect(pulled.pulled).toEqual(expect.arrayContaining(["procedures/total.js", "shared/pricing.js"]));
        expect(pulled.pulled).not.toContain("shared/billing.js");
        expect(mirror.read("shared/pricing.js")).toBe(PRICING);
        expect(statSync(join(mirror.root, "shared", "pricing.js")).mode & 0o222).toBe(0);
        expect(new TextDecoder().decode(await mirror.gateway.read(PRICING_ITEM))).toBe(PRICING);
        expect((await mirror.pull()).pulled).toEqual([]);
    });

    test("the editor resolves the import: no diagnostics, the exports complete and the definition is the module", () => {
        expect(typeErrors(mirror.root)).toEqual([]);
        const service = jsService(mirror.root);
        const draft = 'import {  } from "shared/pricing";\n';
        expect(service.completionsAt("procedures/total.js", draft, "import { ")).toEqual(
            expect.arrayContaining(["vat", "gross"]),
        );
        expect(service.definitionOf("procedures/total.js", TOTAL, "return gro")).toEqual(["shared/pricing.js"]);
    });

    test("an edited module is refused on push, the server keeps its copy and the next pull restores it", async () => {
        await mirror.write("shared/pricing.js", "export const vat = 0;\n");
        const pushed = await mirror.push(true);
        expect(pushed.outcomes).toEqual([
            {
                path: "shared/pricing.js",
                kind: "refused",
                message: SHARED_MODULE_REFUSAL,
                code: undefined,
                line: undefined,
                column: undefined,
            },
        ]);
        const [stored] = await it.client.sharedModules.list({ project: PROJECT, includeSource: true });
        expect(stored?.source).toBe(PRICING);
        expect((await mirror.pull()).pulled).toEqual(["shared/pricing.js"]);
        expect(mirror.read("shared/pricing.js")).toBe(PRICING);
    });

    test("a module no longer shared with the project is removed by the next pull", async () => {
        await it.client.sharedModules.save({ name: "pricing", source: PRICING, projects: ["shared_other"] });
        const pulled = await mirror.pull();
        expect(pulled.removed).toEqual(["shared/pricing.js"]);
        expect(pulled.conflicts).toEqual([]);
        await it.client.sharedModules.save({ name: "pricing", source: PRICING, projects: [PROJECT] });
    });

    test("a reader without script MANAGE sees a placeholder instead of the source", async () => {
        const gateway = ClientGateway.of(reader, PROJECT);
        expect(new TextDecoder().decode(await gateway.read(PRICING_ITEM))).toBe(SOURCE_HIDDEN);
        expect((await reader.sharedModules.list({ project: PROJECT })).map((module) => module.name)).toEqual([
            "pricing",
        ]);
        expect((await gateway.listing([])).forbidden.has(ItemKind.SHARED_MODULE)).toBe(true);
    });
});
