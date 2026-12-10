package org.ccg.mpp.unit.simplejs.builtins.node;

import static org.ccg.mpp.unit.simplejs.builtins.node.NodeScripts.assertRun;

import org.junit.jupiter.api.Test;

public class NodeAssertTest {
    @Test
    public void test_ok_and_strict_equal_pass_and_fail() {
        assertRun("[\"PASS\",\"PASS\",{\"name\":\"AssertionError\",\"message\":\"Expected values to"
                + " be strictly equal:\\n\\n90 !== 95\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMe"
                + "ssage\":true,\"operator\":\"strictEqual\"},{\"name\":\"AssertionError\",\"messag"
                + "e\":\"No value argument passed to `assert.ok()`\",\"code\":\"ERR_ASSERTION\",\"g"
                + "eneratedMessage\":true,\"operator\":\"==\"},{\"name\":\"AssertionError\",\"messa"
                + "ge\":\"Values have same structure but are not reference-equal:\\n\\n{\\n  a: 1\\"
                + "n}\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"operator\":\"stri"
                + "ctEqual\"},{\"name\":\"AssertionError\",\"message\":\"Expected values to be stri"
                + "ctly equal:\\n+ actual - expected\\n\\n+ 'hello world'\\n- 'hello there'\\n     "
                + "    ^\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"operator\":\"s"
                + "trictEqual\"},{\"name\":\"AssertionError\",\"message\":\"Expected \\\"actual\\\""
                + " to be strictly unequal to: 1\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":"
                + "true,\"operator\":\"notStrictEqual\"}]", """
                        import assert from "node:assert";
                        import strict from "node:assert/strict";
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
                            outcome(() => assert.ok(1)),
                            outcome(() => assert.strictEqual(1, 1)),
                            outcome(() => assert.strictEqual(90, 95)),
                            outcome(() => assert.ok()),
                            outcome(() => assert.strictEqual({ a: 1 }, { a: 1 })),
                            outcome(() => assert.strictEqual("hello world", "hello there")),
                            outcome(() => assert.notStrictEqual(1, 1))]);
                        """);
    }

    @Test
    public void test_custom_message_and_error_message() {
        assertRun("[{\"name\":\"AssertionError\",\"message\":\"my message\\n\\n1 !== 2\\n\",\"code\""
                + ":\"ERR_ASSERTION\",\"generatedMessage\":false,\"operator\":\"strictEqual\"},{\"n"
                + "ame\":\"AssertionError\",\"message\":\"got 5\\n\\n1 !== 2\\n\",\"code\":\"ERR_AS"
                + "SERTION\",\"generatedMessage\":false,\"operator\":\"strictEqual\"},{\"name\":\"A"
                + "ssertionError\",\"message\":\"a=1 e=2\\n\\n1 !== 2\\n\",\"code\":\"ERR_ASSERTION"
                + "\",\"generatedMessage\":false,\"operator\":\"strictEqual\"},{\"name\":\"TypeErro"
                + "r\",\"message\":\"mine\"},{\"name\":\"AssertionError\",\"message\":\"zero\",\"co"
                + "de\":\"ERR_ASSERTION\",\"generatedMessage\":false,\"operator\":\"==\"},{\"name\""
                + ":\"AssertionError\",\"message\":\"custom\\n+ actual - expected\\n\\n  {\\n+   a:"
                + " 1\\n-   a: 2\\n  }\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":false,\""
                + "operator\":\"deepStrictEqual\"}]", """
                        import assert from "node:assert";
                        import strict from "node:assert/strict";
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
                        const custom = new TypeError("mine");
                        return JSON.stringify([
                            outcome(() => assert.strictEqual(1, 2, "my message")),
                            outcome(() => assert.strictEqual(1, 2, "got %d", 5)),
                            outcome(() => assert.strictEqual(1, 2, (a, e) => `a=${a} e=${e}`)),
                            outcome(() => assert.strictEqual(1, 2, custom)),
                            outcome(() => assert.ok(0, "zero")),
                            outcome(() => assert.deepStrictEqual({ a: 1 }, { a: 2 }, "custom"))]);
                        """);
    }

    @Test
    public void test_loose_functions_in_strict_mode_are_strict() {
        assertRun(
                "[{\"name\":\"AssertionError\",\"message\":\"Expected values to be strictly equal"
                        + ":\\n\\n1 !== '1'\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"ope"
                        + "rator\":\"strictEqual\"},\"PASS\",{\"name\":\"AssertionError\",\"message\":\"1 !"
                        + "= '1'\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"operator\":\"!=\""
                        + "},\"PASS\",true,true,\"function\"]",
                """
                        import assert from "node:assert";
                        import strict from "node:assert/strict";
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
                            outcome(() => strict.equal(1, "1")),
                            outcome(() => assert.equal(1, "1")),
                            outcome(() => assert.notEqual(1, "1")),
                            outcome(() => assert.equal(NaN, NaN)), strict.strict === strict, assert.strict === strict, typeof strict.AssertionError]);
                        """);
    }

    @Test
    public void test_deep_strict_equal_covers_kinds() {
        assertRun(
                "[{\"name\":\"AssertionError\",\"message\":\"Expected values to be strictly deep-"
                        + "equal:\\n+ actual - expected\\n... Skipped lines\\n\\n  {\\n    d: 1970-01-01T00"
                        + ":00:00.000Z,\\n    r: /a/g,\\n    x: 1,\\n    y: [\\n...\\n            1,\\n+   "
                        + "        2\\n-           3\\n          }\\n        }\\n      }\\n    ]\\n  }\\n\""
                        + ",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"operator\":\"deepStrictE"
                        + "qual\"},\"PASS\",{\"name\":\"AssertionError\",\"message\":\"Expected values to b"
                        + "e strictly deep-equal:\\n+ actual - expected\\n\\n+ [Object: null prototype] {}\\"
                        + "n- {}\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"operator\":\"d"
                        + "eepStrictEqual\"},{\"name\":\"AssertionError\",\"message\":\"Expected values to "
                        + "be strictly deep-equal:\\n+ actual - expected\\n\\n+ [Number: 1]\\n- [Number: 2]"
                        + "\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"operator\":\"deepSt"
                        + "rictEqual\"},{\"name\":\"AssertionError\",\"message\":\"Expected values to be st"
                        + "rictly deep-equal:\\n+ actual - expected\\n\\n+ [Error: a]\\n- [Error: b]\\n\",\""
                        + "code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"operator\":\"deepStrictEqua"
                        + "l\"},\"PASS\",{\"name\":\"AssertionError\",\"message\":\"Expected values to be s"
                        + "trictly deep-equal:\\n+ actual - expected\\n\\n  {\\n+   Symbol(s): 1\\n-   Symb"
                        + "ol(s): 2\\n  }\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"opera"
                        + "tor\":\"deepStrictEqual\"},{\"name\":\"AssertionError\",\"message\":\"Expected v"
                        + "alues to be strictly deep-equal:\\n+ actual - expected\\n\\n  [\\n    1,\\n+   <"
                        + "1 empty item>,\\n-   undefined,\\n    3\\n  ]\\n\",\"code\":\"ERR_ASSERTION\",\""
                        + "generatedMessage\":true,\"operator\":\"deepStrictEqual\"},{\"name\":\"AssertionE"
                        + "rror\",\"message\":\"Expected values to be strictly deep-equal:\\n+ actual - exp"
                        + "ected\\n\\n  Uint8Array(2) [\\n    1,\\n+   2\\n-   3\\n  ]\\n\",\"code\":\"ERR_"
                        + "ASSERTION\",\"generatedMessage\":true,\"operator\":\"deepStrictEqual\"},{\"name\""
                        + ":\"AssertionError\",\"message\":\"Expected values to be strictly deep-equal:\\n+"
                        + " actual - expected\\n\\n+ 0\\n- -0\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMe"
                        + "ssage\":true,\"operator\":\"deepStrictEqual\"},\"PASS\",\"PASS\",{\"name\":\"Ass"
                        + "ertionError\",\"message\":\"Expected values to be strictly deep-equal:\\n+ actua"
                        + "l - expected\\n\\n  Map(1) {\\n    {\\n+     k: 1\\n-     k: 2\\n    } => 'a'\\n"
                        + "  }\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"operator\":\"dee"
                        + "pStrictEqual\"}]",
                """
                        import assert from "node:assert";
                        import strict from "node:assert/strict";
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
                        const a = { x: 1, y: [1, 2, { z: new Map([["k", new Set([1, 2])]]) }], d: new Date(0), r: /a/g };
                        const b = { x: 1, y: [1, 2, { z: new Map([["k", new Set([1, 3])]]) }], d: new Date(0), r: /a/g };
                        const x = { n: 1 }; x.self = x; const y = { n: 1 }; y.self = y;
                        const s = Symbol("s");
                        return JSON.stringify([
                            outcome(() => assert.deepStrictEqual(a, b)),
                            outcome(() => assert.deepStrictEqual(a, { x: 1, y: [1, 2, { z: new Map([["k", new Set([2, 1])]]) }], d: new Date(0), r: /a/g })),
                            outcome(() => assert.deepStrictEqual(Object.create(null), {})),
                            outcome(() => assert.deepStrictEqual(new Number(1), new Number(2))),
                            outcome(() => assert.deepStrictEqual(new Error("a"), new Error("b"))),
                            outcome(() => assert.deepStrictEqual(x, y)),
                            outcome(() => assert.deepStrictEqual({ [s]: 1 }, { [s]: 2 })),
                            outcome(() => assert.deepStrictEqual([1, , 3], [1, undefined, 3])),
                            outcome(() => assert.deepStrictEqual(new Uint8Array([1, 2]), new Uint8Array([1, 3]))),
                            outcome(() => assert.deepStrictEqual(0, -0)),
                            outcome(() => assert.deepStrictEqual(NaN, NaN)),
                            outcome(() => assert.deepStrictEqual(new Map([[{ k: 1 }, "a"]]), new Map([[{ k: 1 }, "a"]]))),
                            outcome(() => assert.deepStrictEqual(new Map([[{ k: 1 }, "a"]]), new Map([[{ k: 2 }, "a"]])))]);
                        """);
    }

    @Test
    public void test_deep_equal_loose_rules() {
        assertRun("[\"PASS\",\"PASS\",{\"name\":\"AssertionError\",\"message\":\"Expected values to"
                + " be loosely deep-equal:\\n\\n[\\n  1,\\n  <1 empty item>,\\n  3\\n]\\n\\nshould "
                + "loosely deep-equal\\n\\n[\\n  1,\\n  undefined,\\n  3\\n]\",\"code\":\"ERR_ASSER"
                + "TION\",\"generatedMessage\":true,\"operator\":\"deepEqual\"},\"PASS\",\"PASS\",{"
                + "\"name\":\"AssertionError\",\"message\":\"Expected values to be loosely deep-equ"
                + "al:\\n\\n{\\n  a: 1\\n}\\n\\nshould loosely deep-equal\\n\\n{\\n  a: 2\\n}\",\"c"
                + "ode\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"operator\":\"deepEqual\"},{\""
                + "name\":\"AssertionError\",\"message\":\"Expected values not to be loosely deep-e"
                + "qual:\\n\\n{\\n  a: 1\\n}\\n\\nshould not loosely deep-equal\\n\\n{\\n  a: '1'\\"
                + "n}\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"operator\":\"notDeep"
                + "Equal\"},{\"name\":\"AssertionError\",\"message\":\"Expected \\\"actual\\\" not "
                + "to be loosely deep-equal to:\\n\\n{\\n  a: 1\\n}\",\"code\":\"ERR_ASSERTION\",\""
                + "generatedMessage\":true,\"operator\":\"notDeepEqual\"},{\"name\":\"AssertionErro"
                + "r\",\"message\":\"Expected \\\"actual\\\" not to be strictly deep-equal to:\\n\\"
                + "n{\\n  a: 1\\n}\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"oper"
                + "ator\":\"notDeepStrictEqual\"}]", """
                        import assert from "node:assert";
                        import strict from "node:assert/strict";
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
                        class A { constructor() { this.v = 1; } }
                        return JSON.stringify([
                            outcome(() => assert.deepEqual(Object.create(null), {})),
                            outcome(() => assert.deepEqual({ a: 1, b: "2" }, { a: "1", b: 2 })),
                            outcome(() => assert.deepEqual([1, , 3], [1, undefined, 3])),
                            outcome(() => assert.deepEqual(0, -0)),
                            outcome(() => assert.deepEqual(new A(), { v: 1 })),
                            outcome(() => assert.deepEqual({ a: 1 }, { a: 2 })),
                            outcome(() => assert.notDeepEqual({ a: 1 }, { a: "1" })),
                            outcome(() => assert.notDeepEqual({ a: 1 }, { a: 1 })),
                            outcome(() => assert.notDeepStrictEqual({ a: 1 }, { a: 1 }))]);
                        """);
    }

    @Test
    public void test_partial_deep_strict_equal() {
        assertRun(
                "[\"PASS\",{\"name\":\"AssertionError\",\"message\":\"Expected values to be parti"
                        + "ally and strictly deep-equal:\\n+ actual - expected\\n\\n  {\\n+   a: 1,\\n    b"
                        + ": {\\n+     c: 2,\\n+     d: 3\\n-     c: 3\\n    }\\n  }\\n\",\"code\":\"ERR_AS"
                        + "SERTION\",\"generatedMessage\":true,\"operator\":\"partialDeepStrictEqual\"},\"P"
                        + "ASS\",{\"name\":\"AssertionError\",\"message\":\"Expected values to be partially"
                        + " and strictly deep-equal:\\n+ actual - expected\\n\\n  [\\n+   1,\\n+   2,\\n+  "
                        + " 3,\\n    4,\\n-   2\\n  ]\\n\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":"
                        + "true,\"operator\":\"partialDeepStrictEqual\"},\"PASS\",\"PASS\"]",
                """
                        import assert from "node:assert";
                        import strict from "node:assert/strict";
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
                            outcome(() => assert.partialDeepStrictEqual({ a: 1, b: { c: 2, d: 3 } }, { b: { c: 2 } })),
                            outcome(() => assert.partialDeepStrictEqual({ a: 1, b: { c: 2, d: 3 } }, { b: { c: 3 } })),
                            outcome(() => assert.partialDeepStrictEqual([1, 2, 3, 4], [2, 4])),
                            outcome(() => assert.partialDeepStrictEqual([1, 2, 3, 4], [4, 2])),
                            outcome(() => assert.partialDeepStrictEqual(new Set([1, 2, 3]), new Set([3]))),
                            outcome(() => assert.partialDeepStrictEqual(new Map([[1, { a: 1, b: 2 }]]), new Map([[1, { a: 1 }]])))]);
                        """);
    }

    @Test
    public void test_throws_validation_forms() {
        assertRun("[\"PASS\",{\"name\":\"AssertionError\",\"message\":\"The error is expected to be"
                + " an instance of \\\"RangeError\\\". Received \\\"TypeError\\\"\\n\\nError messag"
                + "e:\\n\\nx\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"operator\":\""
                + "throws\"},\"PASS\",\"PASS\",\"PASS\",{\"name\":\"AssertionError\",\"message\":\""
                + "Expected values to be strictly deep-equal:\\n+ actual - expected\\n\\n  Comparis"
                + "on {\\n+   message: 'x'\\n-   message: 'z'\\n  }\\n\",\"code\":\"ERR_ASSERTION\""
                + ",\"generatedMessage\":true,\"operator\":\"throws\"},{\"name\":\"AssertionError\""
                + ",\"message\":\"The \\\"check\\\" validation function is expected to return \\\"t"
                + "rue\\\". Received false\\n\\nCaught error:\\n\\nTypeError: x\",\"code\":\"ERR_AS"
                + "SERTION\",\"generatedMessage\":true,\"operator\":\"throws\"},{\"name\":\"Asserti"
                + "onError\",\"message\":\"Missing expected exception.\",\"code\":\"ERR_ASSERTION\""
                + ",\"generatedMessage\":false,\"operator\":\"throws\"},{\"name\":\"AssertionError\""
                + ",\"message\":\"Missing expected exception (TypeError): needed\",\"code\":\"ERR_A"
                + "SSERTION\",\"generatedMessage\":false,\"operator\":\"throws\"},{\"name\":\"TypeE"
                + "rror\",\"message\":\"The argument 'error' may not be an empty object. Received {"
                + "}\",\"code\":\"ERR_INVALID_ARG_VALUE\"},{\"name\":\"TypeError\",\"message\":\"Th"
                + "e \\\"error\\\" argument must be of type function or an instance of Error, RegEx"
                + "p, or Object. Received type number (5)\",\"code\":\"ERR_INVALID_ARG_TYPE\"},{\"n"
                + "ame\":\"TypeError\",\"message\":\"The \\\"fn\\\" argument must be of type functi"
                + "on. Received type number (1)\",\"code\":\"ERR_INVALID_ARG_TYPE\"},{\"name\":\"Ty"
                + "peError\",\"message\":\"The \\\"error/message\\\" argument is ambiguous. The err"
                + "or message \\\"x\\\" is identical to the message.\",\"code\":\"ERR_AMBIGUOUS_ARG"
                + "UMENT\"},{\"name\":\"AssertionError\",\"message\":\"Expected values to be strict"
                + "ly deep-equal:\\n+ actual - expected\\n\\n+ 5\\n- {\\n-   a: 1\\n- }\\n\",\"code"
                + "\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"operator\":\"throws\"},{\"name\""
                + ":\"AssertionError\",\"message\":\"Got unwanted exception.\\nActual message: \\\""
                + "boom\\\"\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":false,\"operator\":\""
                + "doesNotThrow\"},\"PASS\"]", """
                        import assert from "node:assert";
                        import strict from "node:assert/strict";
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
                        const boom = () => { throw new TypeError("x"); };
                        return JSON.stringify([
                            outcome(() => assert.throws(boom, TypeError)),
                            outcome(() => assert.throws(boom, RangeError)),
                            outcome(() => assert.throws(boom, /x/)),
                            outcome(() => assert.throws(boom, /y/)),
                            outcome(() => assert.throws(boom, { message: "x", name: "TypeError" })),
                            outcome(() => assert.throws(boom, { message: "z" })),
                            outcome(() => assert.throws(boom, function check() { return false; })),
                            outcome(() => assert.throws(() => {})),
                            outcome(() => assert.throws(() => {}, TypeError, "needed")),
                            outcome(() => assert.throws(boom, {})),
                            outcome(() => assert.throws(boom, 5)),
                            outcome(() => assert.throws(1)),
                            outcome(() => assert.throws(boom, "x")),
                            outcome(() => assert.throws(() => { throw 5; }, { a: 1 })),
                            outcome(() => assert.doesNotThrow(() => { throw new Error("boom"); })),
                            outcome(() => assert.doesNotThrow(() => {}))]);
                        """);
    }

    @Test
    public void test_rejects_and_does_not_reject() {
        assertRun("[\"PASS\",\"PASS\",{\"name\":\"AssertionError\",\"message\":\"Missing expected r"
                + "ejection (TypeError).\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":false,\""
                + "operator\":\"rejects\"},{\"name\":\"TypeError\",\"message\":\"Expected instance "
                + "of Promise to be returned from the \\\"promiseFn\\\" function but got type numbe"
                + "r (1).\",\"code\":\"ERR_INVALID_RETURN_VALUE\"},{\"name\":\"TypeError\",\"messag"
                + "e\":\"The \\\"promiseFn\\\" argument must be of type function or an instance of "
                + "Promise. Received type number (5)\",\"code\":\"ERR_INVALID_ARG_TYPE\"},\"PASS\","
                + "{\"name\":\"AssertionError\",\"message\":\"Got unwanted rejection.\\nActual mess"
                + "age: \\\"no\\\"\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":false,\"operat"
                + "or\":\"doesNotReject\"}]", """
                        import assert from "node:assert";
                        import strict from "node:assert/strict";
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
                            await settle(assert.rejects(Promise.reject(new TypeError("t")), TypeError)),
                            await settle(assert.rejects(async () => { throw new Error("a"); }, /a/)),
                            await settle(assert.rejects(Promise.resolve(1), TypeError)),
                            await settle(assert.rejects(() => 1)),
                            await settle(assert.rejects(5)),
                            await settle(assert.doesNotReject(Promise.resolve(1))),
                            await settle(assert.doesNotReject(Promise.reject(new Error("no"))))]);
                        """);
    }

    @Test
    public void test_match_if_error_and_fail() {
        assertRun("[\"PASS\",{\"name\":\"AssertionError\",\"message\":\"The input did not match the"
                + " regular expression /x/. Input:\\n\\n'abc'\\n\",\"code\":\"ERR_ASSERTION\",\"gen"
                + "eratedMessage\":true,\"operator\":\"match\"},{\"name\":\"AssertionError\",\"mess"
                + "age\":\"The \\\"string\\\" argument must be of type string. Received type number"
                + " (1)\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":true,\"operator\":\"match"
                + "\"},{\"name\":\"TypeError\",\"message\":\"The \\\"regexp\\\" argument must be an"
                + " instance of RegExp. Received type string ('x')\",\"code\":\"ERR_INVALID_ARG_TYP"
                + "E\"},{\"name\":\"AssertionError\",\"message\":\"The input was expected to not ma"
                + "tch the regular expression /b/. Input:\\n\\n'abc'\\n\",\"code\":\"ERR_ASSERTION\""
                + ",\"generatedMessage\":true,\"operator\":\"doesNotMatch\"},\"PASS\",{\"name\":\"A"
                + "ssertionError\",\"message\":\"ifError got unwanted exception: e1\",\"code\":\"ER"
                + "R_ASSERTION\",\"generatedMessage\":false,\"operator\":\"ifError\"},{\"name\":\"A"
                + "ssertionError\",\"message\":\"ifError got unwanted exception: 'boom'\",\"code\":"
                + "\"ERR_ASSERTION\",\"generatedMessage\":false,\"operator\":\"ifError\"},{\"name\""
                + ":\"AssertionError\",\"message\":\"Failed\",\"code\":\"ERR_ASSERTION\",\"generate"
                + "dMessage\":true,\"operator\":\"fail\"},{\"name\":\"AssertionError\",\"message\":"
                + "\"x\",\"code\":\"ERR_ASSERTION\",\"generatedMessage\":false,\"operator\":\"fail\""
                + "},{\"name\":\"TypeError\",\"message\":\"The \\\"actual\\\" and \\\"expected\\\" "
                + "arguments must be specified\",\"code\":\"ERR_MISSING_ARGS\"},{\"name\":\"TypeErr"
                + "or\",\"message\":\"The \\\"message\\\" argument is ambiguous. The error message "
                + "was passed as error object \\\"TypeError: t\\\" has trailing arguments that woul"
                + "d be ignored.\",\"code\":\"ERR_AMBIGUOUS_ARGUMENT\"}]", """
                        import assert from "node:assert";
                        import strict from "node:assert/strict";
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
                            outcome(() => assert.match("abc", /b/)),
                            outcome(() => assert.match("abc", /x/)),
                            outcome(() => assert.match(1, /x/)),
                            outcome(() => assert.match("x", "x")),
                            outcome(() => assert.doesNotMatch("abc", /b/)),
                            outcome(() => assert.ifError(null)),
                            outcome(() => assert.ifError(new Error("e1"))),
                            outcome(() => assert.ifError("boom")),
                            outcome(() => assert.fail()),
                            outcome(() => assert.fail("x")),
                            outcome(() => assert.strictEqual(1)),
                            outcome(() => assert.strictEqual(1, 2, new TypeError("t"), 1))]);
                        """);
    }
}
