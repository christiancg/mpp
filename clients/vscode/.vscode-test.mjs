import { mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";
import process from "node:process";
import { defineConfig } from "@vscode/test-cli";

const jar = resolve(process.env.MPP_JAR ?? join(import.meta.dirname, "..", "..", "target", "mpp.jar"));

export default defineConfig({
    files: "out/suite.test.cjs",
    version: process.env.VSCODE_TEST_VERSION ?? "stable",
    workspaceFolder: mkdtempSync(join(tmpdir(), "mpp-vscode-workspace-")),
    launchArgs: ["--disable-extensions"],
    env: { MPP_JAR: jar },
    mocha: { ui: "tdd", timeout: 180_000 },
});
