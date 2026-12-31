import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { expect, test } from "vitest";

const ROOT = join(import.meta.dirname, "..", "..");
const SOURCES = join(ROOT, "src");
const CONTEXT_KEY = /(?<![\w.])mpp\.\w+/g;

interface Conditional {
    readonly command?: string;
    readonly when?: string;
}

interface Manifest {
    readonly contributes: {
        readonly menus: Readonly<Record<string, readonly Conditional[]>>;
        readonly viewsWelcome: readonly Conditional[];
        readonly keybindings?: readonly Conditional[];
    };
}

const {
    menus,
    viewsWelcome,
    keybindings = [],
} = (JSON.parse(readFileSync(join(ROOT, "package.json"), "utf8")) as Manifest).contributes;

function keysSetInTheSources(): Set<string> {
    const setters = readdirSync(SOURCES, { recursive: true, encoding: "utf8" })
        .filter((name) => name.endsWith(".ts"))
        .map((name) => readFileSync(join(SOURCES, name), "utf8"))
        .filter((source) => source.includes('"setContext"'));
    return new Set(setters.flatMap((source) => [...source.matchAll(/"(mpp\.\w+)"/g)].map((match) => match[1] ?? "")));
}

test("every mpp context key a when clause reads is set by the extension, or its menu entry never appears", () => {
    const clauses = [...Object.values(menus).flat(), ...viewsWelcome, ...keybindings].map((entry) => entry.when ?? "");
    const read = new Set(clauses.flatMap((clause) => [...clause.matchAll(CONTEXT_KEY)].map(([key]) => key)));
    expect(read.size).toBeGreaterThan(0);
    const known = keysSetInTheSources();
    expect([...read].filter((key) => !known.has(key))).toEqual([]);
});

test("the Explorer offers the file commands on the files of a mirror and not on its folders", () => {
    const entries = menus["explorer/context"] ?? [];
    expect(entries.map((entry) => entry.command)).toEqual(["mpp.pushFile", "mpp.compareWithServer"]);
    for (const { when } of entries) {
        expect(when?.split(" && ").sort()).toEqual([
            "!explorerResourceIsFolder",
            "resourceDirname in mpp.mirrorDirectories",
            "resourceScheme == file",
        ]);
    }
});
