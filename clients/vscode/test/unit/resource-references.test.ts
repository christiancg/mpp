import { describe, expect, test } from "vitest";
import { resourceReferences } from "../../src/core/resource-references.js";

function found(text: string): string[] {
    return resourceReferences(text).map(
        (reference) => `${reference.call} ${reference.name} ${text.slice(reference.start, reference.end)}`,
    );
}

describe("resource references", () => {
    test("every way of importing resources is followed to its calls", () => {
        const text = [
            'import resources from "resources";',
            "import * as r from 'resources';",
            'import { get as read, instantiate } from "resources";',
            'const a = resources.get("flags");',
            "const b = r.instantiate('pgPool');",
            'const c = read("apiKey", 1);',
            "const d = instantiate(`svc_one`);",
            'const e = resources . get ( "spaced" );',
        ].join("\n");
        expect(found(text)).toEqual([
            "get flags flags",
            "instantiate pgPool pgPool",
            "get apiKey apiKey",
            "instantiate svc_one svc_one",
            "get spaced spaced",
        ]);
    });

    test("a default and named import together bind both", () => {
        const text = 'import res, { get } from "resources";\nres.get("one1");\nget("two2");';
        expect(found(text)).toEqual(["get one1 one1", "get two2 two2"]);
    });

    test("calls that are not on the imported module, or not a literal valid name, are ignored", () => {
        const text = [
            'import resources from "resources";',
            'other.get("nope");',
            'myresources.get("nope2");',
            "resources.get(name);",
            'resources.get("bad name");',
            'resources.has("flags");',
            "resources.get(`${prefix}x`);",
        ].join("\n");
        expect(found(text)).toEqual([]);
    });

    test("a file that does not import resources has no references", () => {
        expect(found('resources.get("flags");')).toEqual([]);
        expect(found('import resources from "resource";\nresources.get("flags");')).toEqual([]);
    });

    test("names that mean something to a regular expression are matched literally", () => {
        const text = 'import { get as $get } from "resources";\n$get("flags");\nxget("other");';
        expect(found(text)).toEqual(["get flags flags"]);
    });
});
