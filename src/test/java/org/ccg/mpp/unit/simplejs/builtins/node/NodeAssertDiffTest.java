package org.ccg.mpp.unit.simplejs.builtins.node;

import static org.ccg.mpp.unit.simplejs.builtins.node.NodeScripts.assertRun;

import org.junit.jupiter.api.Test;

public class NodeAssertDiffTest {
    @Test
    public void test_headline_per_operator() {
        assertRun(
                "[{\"name\":\"AssertionError\",\"message\":\"Expected values to be strictly deep-"
                        + "equal:\\n+ actual - expected\\n\\n  [\\n+   1\\n-   2\\n  ]\\n\",\"code\":\"ERR_"
                        + "ASSERTION\",\"generatedMessage\":true,\"operator\":\"deepStrictEqual\"},{\"name\""
                        + ":\"AssertionError\",\"message\":\"Expected values to be partially and strictly d"
                        + "eep-equal:\\n+ actual - expected\\n\\n  {\\n+   a: 1,\\n    b: {\\n+     c: 2,\\"
                        + "n+     d: 3\\n-     c: 3\\n    }\\n  }\\n\",\"code\":\"ERR_ASSERTION\",\"generat"
                        + "edMessage\":true,\"operator\":\"partialDeepStrictEqual\"},{\"name\":\"AssertionE"
                        + "rror\",\"message\":\"Expected \\\"actual\\\" to be reference-equal to \\\"expect"
                        + "ed\\\":\\n+ actual - expected\\n\\n+ [Function (anonymous)]\\n- [Function (anony"
                        + "mous)]\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"operator\":\""
                        + "strictEqual\"},{\"name\":\"AssertionError\",\"message\":\"Expected \\\"actual\\\""
                        + " to be strictly unequal to:\\n\\n'same text'\",\"code\":\"ERR_ASSERTION\",\"gene"
                        + "ratedMessage\":true,\"operator\":\"notStrictEqual\"},{\"name\":\"AssertionError\""
                        + ",\"message\":\"Expected \\\"actual\\\" not to be reference-equal to \\\"expected"
                        + "\\\":\\n\\n{\\n  a: 1\\n}\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":t"
                        + "rue,\"operator\":\"notStrictEqual\"},{\"name\":\"AssertionError\",\"message\":\""
                        + "Expected \\\"actual\\\" not to be strictly deep-equal to:\\n\\n[\\n  1,\\n  2\\n"
                        + "]\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"operator\":\"notDe"
                        + "epStrictEqual\"},{\"name\":\"AssertionError\",\"message\":\"1 == 2\",\"code\":\""
                        + "ERR_ASSERTION\",\"generatedMessage\":true,\"operator\":\"==\"},{\"name\":\"Asser"
                        + "tionError\",\"message\":\"1 != 1\",\"code\":\"ERR_ASSERTION\",\"generatedMessage"
                        + "\":true,\"operator\":\"!=\"}]",
                """
                        import assert from "node:assert";
                        const describe = (e) => ({ name: e.name, message: e.message, code: e.code,
                            generatedMessage: e.generatedMessage, operator: e.operator });
                        const outcome = (f) => {
                            try {
                                f();
                                return "PASS";
                            } catch (e) {
                                return describe(e);
                            }
                        };
                        const settle = async (p) => {
                            try {
                                await p;
                                return "PASS";
                            } catch (e) {
                                return describe(e);
                            }
                        };
                        return JSON.stringify([
                            outcome(() => assert.deepStrictEqual([1], [2])),
                            outcome(() => assert.partialDeepStrictEqual({ a: 1, b: { c: 2, d: 3 } }, { b: { c: 3 } })),
                            outcome(() => assert.strictEqual(() => 1, () => 1)),
                            outcome(() => assert.notStrictEqual("same text", "same text")),
                            outcome(() => { const o = { a: 1 }; assert.notStrictEqual(o, o); }),
                            outcome(() => assert.notDeepStrictEqual([1, 2], [1, 2])),
                            outcome(() => assert.equal(1, 2)),
                            outcome(() => assert.notEqual(1, 1))]);
                        """);
    }

    @Test
    public void test_object_and_array_diffs() {
        assertRun(
                "[{\"name\":\"AssertionError\",\"message\":\"Expected values to be strictly deep-"
                        + "equal:\\n+ actual - expected\\n\\n  {\\n    a: 1,\\n    b: [\\n      1,\\n      "
                        + "2,\\n+     3\\n-     4\\n    ]\\n  }\\n\",\"code\":\"ERR_ASSERTION\",\"generated"
                        + "Message\":true,\"operator\":\"deepStrictEqual\"},{\"name\":\"AssertionError\",\""
                        + "message\":\"Expected values to be strictly deep-equal:\\n+ actual - expected\\n\\"
                        + "n  [\\n    {\\n      id: 1,\\n      tags: [\\n+       'a'\\n-       'b'\\n      "
                        + "]\\n    },\\n    {\\n      id: 2\\n    }\\n\",\"code\":\"ERR_ASSERTION\",\"gener"
                        + "atedMessage\":true,\"operator\":\"deepStrictEqual\"},{\"name\":\"AssertionError\""
                        + ",\"message\":\"Expected values to be strictly deep-equal:\\n+ actual - expected\\"
                        + "n\\n+ {\\n+   a: 1\\n+ }\\n- [\\n-   1\\n- ]\\n\",\"code\":\"ERR_ASSERTION\",\"g"
                        + "eneratedMessage\":true,\"operator\":\"deepStrictEqual\"}]",
                """
                        import assert from "node:assert";
                        const describe = (e) => ({ name: e.name, message: e.message, code: e.code,
                            generatedMessage: e.generatedMessage, operator: e.operator });
                        const outcome = (f) => {
                            try {
                                f();
                                return "PASS";
                            } catch (e) {
                                return describe(e);
                            }
                        };
                        const settle = async (p) => {
                            try {
                                await p;
                                return "PASS";
                            } catch (e) {
                                return describe(e);
                            }
                        };
                        return JSON.stringify([
                            outcome(() => assert.deepStrictEqual({ a: 1, b: [1, 2, 3] }, { a: 1, b: [1, 2, 4] })),
                            outcome(() => assert.deepStrictEqual([{ id: 1, tags: ["a"] }, { id: 2 }], [{ id: 1, tags: ["b"] }, { id: 2 }])),
                            outcome(() => assert.deepStrictEqual({ a: 1 }, [1]))]);
                        """);
    }

    @Test
    public void test_collapsed_unchanged_runs() {
        assertRun(
                "[{\"name\":\"AssertionError\",\"message\":\"Expected values to be strictly deep-"
                        + "equal:\\n+ actual - expected\\n... Skipped lines\\n\\n  [\\n    0,\\n    1,\\n  "
                        + "  2,\\n    3,\\n...\\n    14,\\n+   15,\\n-   -1,\\n    16,\\n    17,\\n    18,\\"
                        + "n    19,\\n    20,\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"o"
                        + "perator\":\"deepStrictEqual\"},{\"name\":\"AssertionError\",\"message\":\"Expect"
                        + "ed values to be strictly deep-equal:\\n+ actual - expected\\n... Skipped lines\\"
                        + "n\\n  [\\n    1,\\n    2,\\n    3,\\n    4,\\n...\\n    14,\\n+   15\\n-   16\\n"
                        + "  ]\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"operator\":\"dee"
                        + "pStrictEqual\"},{\"name\":\"AssertionError\",\"message\":\"Expected values to be"
                        + " strictly deep-equal:\\n+ actual - expected\\n\\n  {\\n    a: 1,\\n    b: 2,\\n "
                        + "   c: 3,\\n    d: 4,\\n    e: 5,\\n    f: 6,\\n+   g: 7\\n-   g: 8\\n  }\\n\",\""
                        + "code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"operator\":\"deepStrictEqua" + "l\"}]",
                """
                        import assert from "node:assert";
                        const describe = (e) => ({ name: e.name, message: e.message, code: e.code,
                            generatedMessage: e.generatedMessage, operator: e.operator });
                        const outcome = (f) => {
                            try {
                                f();
                                return "PASS";
                            } catch (e) {
                                return describe(e);
                            }
                        };
                        const settle = async (p) => {
                            try {
                                await p;
                                return "PASS";
                            } catch (e) {
                                return describe(e);
                            }
                        };
                        const left = Array.from({ length: 30 }, (_, i) => i);
                        const right = Array.from({ length: 30 }, (_, i) => (i === 15 ? -1 : i));
                        return JSON.stringify([
                            outcome(() => assert.deepStrictEqual(left, right)),
                            outcome(() => assert.deepStrictEqual([1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15], [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 16])),
                            outcome(() => assert.deepStrictEqual({ a: 1, b: 2, c: 3, d: 4, e: 5, f: 6, g: 7 }, { a: 1, b: 2, c: 3, d: 4, e: 5, f: 6, g: 8 }))]);
                        """);
    }

    @Test
    public void test_primitive_short_form() {
        assertRun("[{\"name\":\"AssertionError\",\"message\":\"Expected values to be strictly equal"
                + ":\\n\\n1 !== '1'\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"ope"
                + "rator\":\"strictEqual\"},{\"name\":\"AssertionError\",\"message\":\"Expected val"
                + "ues to be strictly equal:\\n+ actual - expected\\n\\n+ 0\\n- -0\\n\",\"code\":\""
                + "ERR_ASSERTION\",\"generatedMessage\":true,\"operator\":\"strictEqual\"},{\"name\""
                + ":\"AssertionError\",\"message\":\"Expected values to be strictly equal:\\n\\ntru"
                + "e !== false\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"operator"
                + "\":\"strictEqual\"},{\"name\":\"AssertionError\",\"message\":\"Expected values t"
                + "o be strictly equal:\\n+ actual - expected\\n\\n+ null\\n- undefined\\n\",\"code"
                + "\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"operator\":\"strictEqual\"},{\""
                + "name\":\"AssertionError\",\"message\":\"Expected values to be strictly equal:\\n"
                + "\\n10n !== 11n\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"opera"
                + "tor\":\"strictEqual\"}]", """
                        import assert from "node:assert";
                        const describe = (e) => ({ name: e.name, message: e.message, code: e.code,
                            generatedMessage: e.generatedMessage, operator: e.operator });
                        const outcome = (f) => {
                            try {
                                f();
                                return "PASS";
                            } catch (e) {
                                return describe(e);
                            }
                        };
                        const settle = async (p) => {
                            try {
                                await p;
                                return "PASS";
                            } catch (e) {
                                return describe(e);
                            }
                        };
                        return JSON.stringify([
                            outcome(() => assert.strictEqual(1, "1")),
                            outcome(() => assert.strictEqual(0, -0)),
                            outcome(() => assert.strictEqual(true, false)),
                            outcome(() => assert.strictEqual(null, undefined)),
                            outcome(() => assert.strictEqual(10n, 11n))]);
                        """);
    }

    @Test
    public void test_strings_and_multi_line_strings() {
        assertRun("[{\"name\":\"AssertionError\",\"message\":\"Expected values to be strictly equal"
                + ":\\n+ actual - expected\\n\\n+ 'line1\\\\nline2\\\\nline3'\\n- 'line1\\\\nlineX\\"
                + "\\nline3'\\n              ^\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\""
                + ":true,\"operator\":\"strictEqual\"},{\"name\":\"AssertionError\",\"message\":\"E"
                + "xpected values to be strictly equal:\\n+ actual - expected\\n\\n+ 'aaaaaaaaaaaaa"
                + "aaaaaaaaaaaaaaaaa'\\n- 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaab'\\n                      "
                + "          ^\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"operator"
                + "\":\"strictEqual\"},{\"name\":\"AssertionError\",\"message\":\"Expected values t"
                + "o be strictly equal:\\n\\n'ab' !== 'cd'\\n\",\"code\":\"ERR_ASSERTION\",\"genera"
                + "tedMessage\":true,\"operator\":\"strictEqual\"},{\"name\":\"AssertionError\",\"m"
                + "essage\":\"Expected values to be strictly equal:\\n+ actual - expected\\n\\n+ 'x"
                + "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"
                + "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"
                + "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"
                + "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"
                + "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"
                + "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"
                + "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx"
                + "xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx'\\n- 'y'\\n\",\"code\":\"ERR_ASSERTION\""
                + ",\"generatedMessage\":true,\"operator\":\"strictEqual\"},{\"name\":\"AssertionEr"
                + "ror\",\"message\":\"Expected values to be loosely deep-equal:\\n\\n{\\n  big: 'z"
                + "zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"
                + "zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"
                + "zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"
                + "zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"
                + "zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"
                + "zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz"
                + "zzzzzzzzzzzzzzzzzz...\\n\\nshould loosely deep-equal\\n\\n{\\n  big: 'y'\\n}\",\""
                + "code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"operator\":\"deepEqual\"}]", """
                        import assert from "node:assert";
                        const describe = (e) => ({ name: e.name, message: e.message, code: e.code,
                            generatedMessage: e.generatedMessage, operator: e.operator });
                        const outcome = (f) => {
                            try {
                                f();
                                return "PASS";
                            } catch (e) {
                                return describe(e);
                            }
                        };
                        const settle = async (p) => {
                            try {
                                await p;
                                return "PASS";
                            } catch (e) {
                                return describe(e);
                            }
                        };
                        return JSON.stringify([
                            outcome(() => assert.strictEqual("line1\\nline2\\nline3", "line1\\nlineX\\nline3")),
                            outcome(() => assert.strictEqual("a".repeat(30), "a".repeat(29) + "b")),
                            outcome(() => assert.strictEqual("ab", "cd")),
                            outcome(() => assert.strictEqual("x".repeat(600), "y")),
                            outcome(() => assert.deepEqual({ big: "z".repeat(600) }, { big: "y" }))]);
                        """);
    }

    @Test
    public void test_errors_compared_without_stacks() {
        assertRun("[{\"name\":\"AssertionError\",\"message\":\"Expected values to be strictly deep-"
                + "equal:\\n+ actual - expected\\n\\n+ [Error: a]\\n- [Error: b]\\n\",\"code\":\"ER"
                + "R_ASSERTION\",\"generatedMessage\":true,\"operator\":\"deepStrictEqual\"},{\"nam"
                + "e\":\"AssertionError\",\"message\":\"Expected values to be strictly deep-equal:\\"
                + "n+ actual - expected\\n\\n+ [TypeError: a]\\n- [RangeError: a]\\n\",\"code\":\"E"
                + "RR_ASSERTION\",\"generatedMessage\":true,\"operator\":\"deepStrictEqual\"}]", """
                        import assert from "node:assert";
                        const describe = (e) => ({ name: e.name, message: e.message, code: e.code,
                            generatedMessage: e.generatedMessage, operator: e.operator });
                        const outcome = (f) => {
                            try {
                                f();
                                return "PASS";
                            } catch (e) {
                                return describe(e);
                            }
                        };
                        const settle = async (p) => {
                            try {
                                await p;
                                return "PASS";
                            } catch (e) {
                                return describe(e);
                            }
                        };
                        return JSON.stringify([
                            outcome(() => assert.deepStrictEqual(new Error("a"), new Error("b"))),
                            outcome(() => assert.deepStrictEqual(new TypeError("a"), new RangeError("a")))]);
                        """);
    }
}
