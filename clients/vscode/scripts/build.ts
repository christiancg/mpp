import { build, type BuildOptions } from "esbuild";
import { copyFile, readdir } from "node:fs/promises";
import { join } from "node:path";

const ROOT = join(import.meta.dirname, "..");
const withTests = process.argv.includes("--tests");

const shared: BuildOptions = {
    bundle: true,
    platform: "node",
    format: "cjs",
    target: "node22",
    external: ["vscode"],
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
