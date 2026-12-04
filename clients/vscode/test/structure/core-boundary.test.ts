import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { expect, test } from "vitest";

const CORE = join(import.meta.dirname, "..", "..", "src", "core");
const EDITOR_IMPORT = /from\s+["']vscode["']|import\(\s*["']vscode["']\s*\)|require\(\s*["']vscode["']\s*\)/;

test("nothing under src/core imports the editor API, so the whole core runs and is covered outside the editor", () => {
    const files = readdirSync(CORE, { recursive: true, encoding: "utf8" }).filter((name) => name.endsWith(".ts"));
    expect(files.length).toBeGreaterThan(0);
    const offenders = files.filter((name) => EDITOR_IMPORT.test(readFileSync(join(CORE, name), "utf8")));
    expect(offenders).toEqual([]);
});
