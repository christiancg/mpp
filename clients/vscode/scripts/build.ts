import { build, type BuildOptions } from "esbuild";
import { copyFile } from "node:fs/promises";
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

if (withTests) {
    await build({
        ...shared,
        entryPoints: [join(ROOT, "test", "vscode", "suite.test.ts")],
        outfile: join(ROOT, "out", "suite.test.cjs"),
        define: { "import.meta.dirname": "__dirname" },
    });
}
