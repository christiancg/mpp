import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, test } from "vitest";
import { itemOf, type ItemKind, type MirrorItem } from "../../src/core/layout.js";

interface LayoutCase {
    readonly path: string;
    readonly kind: ItemKind | null;
    readonly name?: string;
    readonly collection?: string;
}

const CONTRACT = join(import.meta.dirname, "..", "..", "..", "protocol", "mirror-layout.json");
const CASES = (JSON.parse(readFileSync(CONTRACT, "utf8")) as { cases: LayoutCase[] }).cases;

function expectedOf(entry: LayoutCase): MirrorItem | undefined {
    if (entry.kind === null) {
        return undefined;
    }
    const item: MirrorItem = { kind: entry.kind, name: entry.name ?? "" };
    return entry.collection === undefined ? item : { ...item, collection: entry.collection };
}

describe("the shared mirror layout contract", () => {
    test("covers every kind", () => {
        expect(new Set(CASES.map((entry) => entry.kind)).size).toBe(11);
    });

    test.each(CASES.map((entry) => [JSON.stringify(entry.path), entry] as const))("%s", (_, entry) => {
        expect(itemOf(entry.path)).toEqual(expectedOf(entry));
    });
});
