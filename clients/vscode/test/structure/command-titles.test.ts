import { readFileSync } from "node:fs";
import { join } from "node:path";
import { expect, test } from "vitest";
import { commandTitles } from "../../src/core/command-titles.js";

const ROOT = join(import.meta.dirname, "..", "..");
const manifest: unknown = JSON.parse(readFileSync(join(ROOT, "package.json"), "utf8"));
const titles = commandTitles(manifest);

test("a failure names its command by title, without the dots that announce a question", () => {
    expect(titles.get("mpp.callProcedure")).toBe("Call Procedure");
    expect(titles.get("mpp.pushFile")).toBe("Push This File");
    expect(titles.get("mpp.loadMore")).toBe("Load More");
    expect(commandTitles({}).get("mpp.pushFile")).toBeUndefined();
    expect(commandTitles({ contributes: { commands: [null, { command: "mpp.pushFile" }] } }).size).toBe(3);
});

test("every command the extension registers has a title", () => {
    const extension = readFileSync(join(ROOT, "src", "extension.ts"), "utf8");
    const registered = [...extension.matchAll(/"(mpp\.\w+)":/g)].map((match) => match[1] ?? "");
    expect(registered.length).toBeGreaterThan(50);
    expect(registered.filter((id) => !titles.has(id))).toEqual([]);
});

test("every command title the README quotes in bold with its dots is a title of the extension", () => {
    const readme = readFileSync(join(ROOT, "README.md"), "utf8").replaceAll(/\s+/g, " ");
    const quoted = [...readme.matchAll(/\*\*(?:MPP: )?([A-Z][^*]*\w\.\.\.)\*\*/g)].map((match) => match[1] ?? "");
    const contributed = readFileSync(join(ROOT, "package.json"), "utf8");
    const lenses = readFileSync(join(ROOT, "src", "vscode", "code-lenses.ts"), "utf8");
    expect(quoted.length).toBeGreaterThan(0);
    expect(quoted.filter((title) => !contributed.includes(`"${title}"`) && !lenses.includes(`${title}"`))).toEqual([]);
});
