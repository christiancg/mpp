import { build, type BuildOptions } from "esbuild";
import { copyFile, mkdir, mkdtemp, readdir, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { createRequire } from "node:module";
import { join } from "node:path";

const ROOT = join(import.meta.dirname, "..");
const withTests = process.argv.includes("--tests");

const shared: BuildOptions = {
    bundle: true,
    platform: "node",
    format: "cjs",
    target: "node22",
    external: ["vscode"],
    alias: { "jsonc-parser": "jsonc-parser/lib/esm/main.js" },
    sourcemap: true,
    tsconfig: join(ROOT, "tsconfig.json"),
    logLevel: "warning",
};

await copyFile(join(ROOT, "..", "..", "LICENSE"), join(ROOT, "LICENSE"));

await build({
    ...shared,
    entryPoints: [join(ROOT, "src", "extension.ts")],
    outfile: join(ROOT, "dist", "extension.cjs"),
    minify: !withTests,
});

await build({
    ...shared,
    entryPoints: [join(ROOT, "src", "core", "typescript-plugin.ts")],
    outfile: join(ROOT, "typescript-plugin", "index.js"),
    sourcemap: false,
    minify: !withTests,
    footer: { js: "module.exports = module.exports.init;" },
});

await build({
    bundle: true,
    platform: "browser",
    format: "iife",
    target: "es2023",
    entryPoints: [join(ROOT, "src", "webview", "document-browser.ts")],
    outfile: join(ROOT, "dist", "document-browser.js"),
    tsconfig: join(ROOT, "src", "webview", "tsconfig.json"),
    minify: !withTests,
    sourcemap: withTests,
    logLevel: "warning",
});

interface SchemaModule {
    readonly allSchemas: () => [string, unknown][];
}

async function writeSchemas(): Promise<void> {
    const scratch = await mkdtemp(join(tmpdir(), "mpp-schemas-"));
    const bundle = join(scratch, "json-schemas.cjs");
    try {
        await build({ ...shared, entryPoints: [join(ROOT, "src", "core", "json-schemas.ts")], outfile: bundle });
        const { allSchemas } = createRequire(import.meta.url)(bundle) as SchemaModule;
        const folder = join(ROOT, "dist", "schemas");
        await mkdir(folder, { recursive: true });
        for (const [file, schema] of allSchemas()) {
            await writeFile(join(folder, file), `${JSON.stringify(schema, undefined, 4)}\n`);
        }
    } finally {
        await rm(scratch, { recursive: true, force: true });
    }
}

await writeSchemas();

if (withTests) {
    const suites = join(ROOT, "test", "vscode");
    const entries = (await readdir(suites)).filter((name) => name.endsWith(".test.ts"));
    await build({
        ...shared,
        entryPoints: entries.map((name) => join(suites, name)),
        outdir: join(ROOT, "out"),
        outExtension: { ".js": ".cjs" },
        define: { "import.meta.dirname": "__dirname" },
    });
}
