import { describe, expect, test } from "vitest";
import { discoverTests } from "../../../src/core/testing/discovery.js";

function lines(...source: string[]): string {
    return source.join("\n");
}

describe("static test discovery", () => {
    test("nested suites put their name in the path of what they hold, with each call's line", () => {
        const found = discoverTests(
            lines(
                'import { describe, it, test } from "node:test";',
                'describe("pricing", () => {',
                '    it("applies the discount", () => {});',
                '    describe("vat", () => {',
                "        test('adds 21%', async () => {});",
                "    });",
                "});",
                'test("top level", () => {});',
            ),
        );
        expect(found).toEqual([
            { path: ["pricing"], line: 2, kind: "suite" },
            { path: ["pricing", "applies the discount"], line: 3, kind: "test" },
            { path: ["pricing", "vat"], line: 4, kind: "suite" },
            { path: ["pricing", "vat", "adds 21%"], line: 5, kind: "test" },
            { path: ["top level"], line: 8, kind: "test" },
        ]);
    });

    test("modifiers, suite and a plain template literal are recognised", () => {
        const found = discoverTests(
            lines(
                'suite.skip("later", () => { it.only("focused"); });',
                "test.todo(`write me`);",
                'describe . only ( "spaced" , () => {});',
                'it.each("not a modifier", () => {});',
            ),
        );
        expect(found.map((entry) => entry.path)).toEqual([["later"], ["later", "focused"], ["write me"], ["spaced"]]);
    });

    test("strings, comments, template literals and regex literals hide what they contain", () => {
        const found = discoverTests(
            lines(
                'const text = "it(\\"in a string\\") { not a brace";',
                '// it("in a line comment") {',
                '/* describe("in a block", () => {',
                '   test("still in it") */',
                "const template = `test(\"in a template\") ${ { a: '}' }.a } {`;",
                'const pattern = /it\\("in a regex"\\) [{]/g;',
                'const ratio = 4 / 2; it("after a division", () => {});',
                'describe("closing braces", () => { const x = "}"; it("inside", () => {}); });',
                'it("outside", () => {});',
            ),
        );
        expect(found).toEqual([
            { path: ["after a division"], line: 7, kind: "test" },
            { path: ["closing braces"], line: 8, kind: "suite" },
            { path: ["closing braces", "inside"], line: 8, kind: "test" },
            { path: ["outside"], line: 9, kind: "test" },
        ]);
    });

    test("computed names, member calls and other callees are left for the run's report", () => {
        const found = discoverTests(
            lines(
                "const name = 'dynamic';",
                "test(name, () => {});",
                "test(`case ${name}`, () => {});",
                "for (const n of [1, 2]) { it('loop ' + n); }",
                'object.test("a member", () => {});',
                'mytest("not ours");',
                "it",
                "  ;",
                'test(/* note */ "after a comment", () => {});',
                "describe('keeps nesting', () => { t.test('subtest'); it(\"real\"); });",
            ),
        );
        expect(found).toEqual([
            { path: ["after a comment"], line: 9, kind: "test" },
            { path: ["keeps nesting"], line: 10, kind: "suite" },
            { path: ["keeps nesting", "real"], line: 10, kind: "test" },
        ]);
    });

    test("escapes in names are decoded and line counts survive multi-line tokens", () => {
        const found = discoverTests(
            lines(
                "const multi = `one",
                "two`;",
                "/* a",
                "   b */",
                'it("tab\\there \\u00e9\\u{1F600} \\x41 \\q \\uZZ", () => {});',
                'it("continued \\',
                'line", () => {});',
                "const re = /a/; it(`plain`);",
                "return /x\\/y[/]/.test(s) && it('after a regex');",
            ),
        );
        expect(found).toEqual([
            { path: ["tab\there é\u{1F600} A q uZZ"], line: 5, kind: "test" },
            { path: ["continued line"], line: 6, kind: "test" },
            { path: ["plain"], line: 8, kind: "test" },
            { path: ["after a regex"], line: 9, kind: "test" },
        ]);
    });

    test("unterminated tokens end the scan without throwing", () => {
        expect(discoverTests('it("open')).toEqual([]);
        expect(discoverTests('it("a\nb")')).toEqual([]);
        expect(discoverTests("/* never closed it('x')")).toEqual([]);
        expect(discoverTests("`never closed it('x')")).toEqual([]);
        expect(discoverTests("it(`never closed")).toEqual([]);
        expect(discoverTests("x = /never closed")).toEqual([]);
        expect(discoverTests("// only a comment")).toEqual([]);
        expect(discoverTests("})) it('after stray closers')")).toEqual([
            { path: ["after stray closers"], line: 1, kind: "test" },
        ]);
    });
});
