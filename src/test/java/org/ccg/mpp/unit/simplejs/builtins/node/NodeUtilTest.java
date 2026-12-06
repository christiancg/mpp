package org.ccg.mpp.unit.simplejs.builtins.node;

import static org.ccg.mpp.unit.simplejs.builtins.node.NodeScripts.assertRun;

import org.junit.jupiter.api.Test;

public class NodeUtilTest {
    @Test
    public void test_inspect_formats_nested_values_like_node() {
        assertRun("\"{\\n  a: 1,\\n  b: 'two',\\n  c: [ 1, 2, { d: [Map] } ],\\n  e: Set(1) { "
                + "1 },\\n  f: [Function: f],\\n  g: null,\\n  h: undefined,\\n  i: 10n,\\n  j" + ": Symbol(s)\\n}\"",
                """
                        import { inspect } from "util";
                        const value = { a: 1, b: "two", c: [1, 2, { d: new Map([[1, 2]]) }], e: new Set([1]), f: () => 1, g: null,
                            h: undefined, i: 10n, j: Symbol("s") };
                        return JSON.stringify(inspect(value));
                        """);
    }

    @Test
    public void test_inspect_marks_circular_references_and_sparse_arrays() {
        assertRun(
                "[\"<ref *1> { name: 'c', self: [Circular *1] }\",\"[ 1, <1 empty item>, 3"
                        + " ]\",\"[Object: null prototype] {}\",\"\\\"it's\\\"\"]",
                """
                        import { inspect } from "util";
                        const circular = { name: "c" };
                        circular.self = circular;
                        return JSON.stringify([inspect(circular), inspect([1, , 3]), inspect(Object.create(null)), inspect("it's")]);
                        """);
    }

    @Test
    public void test_inspect_describes_builtin_objects() {
        assertRun(
                "[\"Promise { 4 }\",\"Uint8Array(2) [ 1, 2 ]\",\"1970-01-01T00:00:00.000Z\",\""
                        + "/x/g\",\"[Number: 3]\",\"ArrayBuffer { [Uint8Contents]: <00 00 00>, [byteL"
                        + "ength]: 3 }\",\"WeakMap { <items unknown> }\",\"Symbol(Symbol.iterator)\",\""
                        + "-0\",\"Map(1) { 'a' => { b: 1 } }\",\"<Buffer 68 69>\"]",
                """
                        import { inspect } from "util";
                        return JSON.stringify([inspect(Promise.resolve(4)), inspect(new Uint8Array([1, 2])), inspect(new Date(0)),
                            inspect(/x/g), inspect(new Number(3)), inspect(new ArrayBuffer(3)), inspect(new WeakMap()),
                            inspect(Symbol.iterator), inspect(-0), inspect(new Map([["a", { b: 1 }]])), inspect(Buffer.from("hi"))]);
                        """);
    }

    @Test
    public void test_inspect_names_functions_and_classes() {
        assertRun("[\"[class Foo]\",\"[class Bar extends Foo] { x: 1 }\",\"Bar {}\",\"[AsyncFunc"
                + "tion (anonymous)]\",\"[GeneratorFunction: g]\",\"{ g: [Getter] }\",\"[Functi" + "on: named]\"]",
                """
                        import { inspect } from "util";
                        class Foo {}
                        class Bar extends Foo { static x = 1; }
                        return JSON.stringify([inspect(Foo), inspect(Bar), inspect(new Bar()), inspect(async () => {}),
                            inspect(function* g() {}), inspect({ get g() { return 1; } }), inspect(function named() {})]);
                        """);
    }

    @Test
    public void test_inspect_honours_depth_breaks_long_arrays_and_shows_proxies() {
        assertRun(
                "[\"{ deep: { a: { b: [Object] } } }\",\"{ deep: [Object] }\",\"[\\n   0,  1,"
                        + "  2,  3,  4,  5,  6,  7,  8,\\n   9, 10, 11, 12, 13, 14, 15, 16, 17,\\n "
                        + " 18, 19, 20, 21, 22, 23, 24, 25, 26,\\n  27, 28, 29\\n]\",\"]\",\"Proxy({ a:"
                        + " 1 })\",\"Proxy [ { a: 1 }, {} ]\",\"{ 'a-b': 2, Symbol(s): 1 }\"]",
                """
                        import { inspect } from "util";
                        const proxy = new Proxy({ a: 1 }, {});
                        return JSON.stringify([inspect({ deep: { a: { b: { c: { d: 1 } } } } }),
                            inspect({ deep: { a: { b: { c: {} } } } }, { depth: 0 }), inspect(Array.from({ length: 30 }, (_, i) => i)),
                            inspect(Array.from({ length: 120 }, () => 0)).split("\\n").pop(), inspect(proxy),
                            inspect(proxy, { showProxy: true }), inspect({ [Symbol("s")]: 1, "a-b": 2 })]);
                        """);
    }

    @Test
    public void test_inspect_uses_a_custom_inspect_hook() {
        assertRun("[\"Custom<function>\",\"{ nested: Custom<function> }\"]", """
                import { inspect } from "util";
                const value = { [inspect.custom]: (depth, options) => `Custom<${typeof options.stylize}>` };
                return JSON.stringify([inspect(value), inspect({ nested: value })]);
                """);
    }

    @Test
    public void test_format_applies_every_placeholder() {
        assertRun(
                "[\"ada is 36.5 years and {\\\"a\\\":[1]}\",\"42%\",\"1.5\",\"[ 1, [length]: 1 ]\","
                        + "\"{ a: 1 }\",\"5n\",\"\",\"extra 1 two\",\"1 2\",\"custom\",\"%d\"]",
                """
                        import { format } from "util";
                        return JSON.stringify([format("%s is %d years and %j", "ada", 36.5, { a: [1] }), format("%i%%", 42.9),
                            format("%f", "1.5x"), format("%o", [1]), format("%O", { a: 1 }), format("%s", 5n), format("%c", "css"),
                            format("extra", 1, "two"), format(1, 2), format("%s", { toString() { return "custom"; } }), format("%d")]);
                        """);
    }

    @Test
    public void test_promisify_and_callbackify_bridge_callbacks_and_promises() {
        assertRun("[42,\"nope\",\"custom\",[null,2]]", """
                import { promisify, callbackify } from "util";
                const slow = promisify((n, callback) => setTimeout(() => callback(null, n * 2), 0));
                const failing = promisify((callback) => callback(new Error("nope")));
                const custom = () => {};
                custom[promisify.custom] = () => Promise.resolve("custom");
                const viaCallback = await new Promise((resolve) => callbackify(async (x) => x + 1)(1, (error, value) =>
                    resolve([error, value])));
                let failure;
                try { await failing(); } catch (error) { failure = error.message; }
                return JSON.stringify([await slow(21), failure, await promisify(custom)(), viaCallback]);
                """);
    }

    @Test
    public void test_types_classify_values() {
        assertRun("[true,true,true,true,true,true,true,true,false,true,true,true,true,tru" + "e,false,true,true]",
                """
                        import { types } from "util";
                        return JSON.stringify([types.isPromise(Promise.resolve()), types.isDate(new Date()), types.isRegExp(/a/),
                            types.isMap(new Map()), types.isSet(new Set()), types.isWeakMap(new WeakMap()), types.isProxy(new Proxy({}, {})),
                            types.isUint8Array(new Uint8Array(1)), types.isUint8Array(new Int8Array(1)), types.isNativeError(new TypeError()),
                            types.isBoxedPrimitive(new String("")), types.isAsyncFunction(async () => {}),
                            types.isGeneratorFunction(function* () {}), types.isArrayBuffer(new ArrayBuffer(1)), types.isPromise({ then() {} }),
                            types.isDataView(new DataView(new ArrayBuffer(1))), types.isArgumentsObject((function () { return arguments; })())]);
                        """);
    }

    @Test
    public void test_deep_equality_inherits_and_legacy_helpers() {
        assertRun("[true,false,true,true,\"hi\",false,true,\"red\",\"function\"]",
                """
                        import util from "util";
                        function Base() {}
                        Base.prototype.hello = function () { return "hi"; };
                        function Child() {}
                        util.inherits(Child, Base);
                        return JSON.stringify([util.isDeepStrictEqual({ a: [1, { b: 2 }] }, { a: [1, { b: 2 }] }),
                            util.isDeepStrictEqual([1], ["1"]), util.isDeepStrictEqual(new Map([[1, { a: 1 }]]), new Map([[1, { a: 1 }]])),
                            util.isDeepStrictEqual(NaN, NaN), new Child().hello(), Object.getPrototypeOf(Child) === Base,
                            util.isArray([]), util.stripVTControlCharacters("\\u001b[31mred\\u001b[39m"), typeof util.TextEncoder]);
                        """);
    }

    @Test
    public void test_deprecate_warns_once_and_still_calls_through() {
        assertRun("[3,5]", """
                import { deprecate } from "util";
                const add = deprecate((a, b) => a + b, "add is deprecated");
                return JSON.stringify([add(1, 2), add(2, 3)]);
                """);
    }
}
