package org.ccg.mpp.unit.simplejs.internal;

import static org.junit.jupiter.api.Assertions.*;

import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsString;
import org.junit.jupiter.api.Test;

public class InterpreterForLoopTest {
    private static double num(String source) {
        return ((JsNumber) Interpreter.run(source)).getValue();
    }

    private static String str(String source) {
        return ((JsString) Interpreter.run(source)).getValue();
    }

    @Test
    public void test_for_of_array() {
        assertEquals(6, num("let s = 0; for (const x of [1, 2, 3]) s += x; s"));
    }

    @Test
    public void test_for_of_string() {
        assertEquals("abc", str("let s = ''; for (const c of 'abc') s += c; s"));
    }

    @Test
    public void test_for_of_with_destructuring() {
        assertEquals(10, num("let s = 0; for (const [a, b] of [[1, 2], [3, 4]]) s += a + b; s"));
    }

    @Test
    public void test_for_of_let_closure_per_iteration() {
        final var source = """
                let fns = [];
                for (const x of [1, 2, 3]) fns.push(() => x);
                fns[0]() + fns[1]() + fns[2]()
                """;
        assertEquals(6, num(source));
    }

    @Test
    public void test_for_of_break_continue() {
        assertEquals(3, num("let s = 0; for (const x of [1, 2, 3, 4]) { if (x === 3) break; s += x; } s"));
        assertEquals(4, num("let s = 0; for (const x of [1, 2, 3, 4]) { if (x % 2 === 0) continue; s += x; } s"));
    }

    @Test
    public void test_for_of_labeled_break() {
        final var source = """
                let s = 0;
                outer: for (const x of [1, 2, 3]) {
                    for (const y of [1, 2, 3]) {
                        if (x + y === 4) break outer;
                        s += 1;
                    }
                }
                s
                """;
        assertEquals(2, num(source));
    }

    @Test
    public void test_for_of_non_iterable_throws() {
        assertThrows(TypeErrorException.class, () -> Interpreter.run("for (const x of 5) {}"));
    }

    @Test
    public void test_for_in_object_keys() {
        assertEquals("ab", str("let s = ''; for (const k in {a: 1, b: 2}) s += k; s"));
    }

    @Test
    public void test_for_in_array_indices() {
        assertEquals("012", str("let s = ''; for (const i in [9, 8, 7]) s += i; s"));
    }

    @Test
    public void test_for_in_and_object_keys_see_the_own_properties_of_exotic_objects() {
        assertEquals("prop1,prop2|x|z|prop1,prop2",
                str("const date = new Date(0); date.prop1 = 1; date.prop2 = 2;"
                        + " const map = new Map(); map.x = 1; const re = /a/; re.z = 3;"
                        + " const keys = (o) => { const out = []; for (const k in o) out.push(k); return out.join(); };"
                        + " [keys(date), keys(map), keys(re), Object.keys(date).join()].join('|')"));
    }

    @Test
    public void test_for_in_string_indices() {
        assertEquals("01", str("let s = ''; for (const i in 'ab') s += i; s"));
    }

    @Test
    public void test_for_in_over_null_undefined_no_iteration() {
        assertEquals(0, num("let s = 0; for (const k in null) s++; for (const k in undefined) s++; s"));
    }

    @Test
    public void test_for_in_assignment_target() {
        assertEquals("y", str("let k; let last = ''; for (k in {x: 1, y: 2}) last = k; last"));
    }

    @Test
    public void test_for_in_skips_key_deleted_during_iteration() {
        final var source = """
                let obj = {aa: 1, ba: 2, ca: 3};
                let out = '';
                for (const key in obj) {
                    if (key === 'aa') delete obj.ba;
                    out += key + obj[key];
                }
                out
                """;
        assertEquals("aa1ca3", str(source));
    }

    @Test
    public void test_for_const_binding_update_throws_type_error() {
        assertThrows(TypeErrorException.class, () -> Interpreter.run("for (const i = 0; i < 1; i++) {}"));
    }

    @Test
    public void test_for_of_custom_iterable() {
        final var source = """
                let obj = {
                    [Symbol.iterator]() {
                        let i = 0;
                        return { next() { return i < 3 ? {value: i++, done: false} : {value: 0, done: true}; } };
                    }
                };
                let s = 0;
                for (const x of obj) s += x;
                s
                """;
        assertEquals(3, num(source));
    }

    @Test
    public void test_for_of_early_close_calls_return() {
        final var source = """
                let closed = false;
                let obj = {
                    [Symbol.iterator]() {
                        let i = 0;
                        return {
                            next() { return {value: i++, done: false}; },
                            return() { closed = true; return {done: true}; }
                        };
                    }
                };
                for (const x of obj) { if (x === 2) break; }
                closed
                """;
        assertTrue(((JsBoolean) Interpreter.run(source)).getValue());
    }

    @Test
    public void test_for_of_plain_object_not_iterable() {
        assertThrows(TypeErrorException.class, () -> Interpreter.run("for (const x of {a: 1}) {}"));
    }

    @Test
    public void test_iterator_to_array_reduce_for_each() {
        assertEquals("2,4,6", str("function* g(){yield 1;yield 2;yield 3;} g().map(x=>x*2).toArray().join(',')"));
        assertEquals(6, num("function* g(){yield 1;yield 2;yield 3;} g().reduce((a, b) => a + b, 0)"));
        assertEquals(6, num("function* g(){yield 1;yield 2;yield 3;} let s=0; g().forEach(x=>s+=x); s"));
    }

    @Test
    public void test_for_of_string_astral() {
        assertEquals(2, num("let n = 0; for (const c of 'a\\u{1F600}') { n++; } n"));
        assertEquals("😀", str("let last = ''; for (const c of 'a\\u{1F600}') { last = c; } last"));
    }

    @Test
    public void test_for_of_string_break() {
        assertEquals(1, num("let n = 0; for (const c of 'a\\u{1F600}b') { n++; break; } n"));
    }

    @Test
    public void test_for_of_over_object_with_generator_symbol_iterator() {
        final var source = """
                class C { *[Symbol.iterator]() { yield 7; } }
                let s = 0; for (const x of new C()) s += x; s
                """;
        assertEquals(7, num(source));
    }

    @Test
    public void test_patched_array_iterator_is_used_by_every_iteration_form() {
        final var patch = """
                Array.prototype[Symbol.iterator] = function () {
                  let sent = false;
                  return { next() { return sent ? { done: true } : (sent = true, { value: 42, done: false }); } };
                };
                """;
        assertEquals(42, num(patch + "let r = 0; for (const x of [1, 2, 3]) r = x; r"));
        assertEquals(42, num(patch + "[...[1, 2, 3]][0]"));
        assertEquals(42, num(patch + "const [a] = [1, 2, 3]; a"));
    }

    private static String visitsOfLabelSet(String loop, String target) {
        return str("let visits = 0; let i = 0; a: b: c: "
                + loop.formatted("i++; visits++; continue " + target + "; visits = -100;") + " '' + visits");
    }

    @Test
    public void test_continue_reaches_every_label_of_a_set() {
        for (final var loop : new String[]{"for (; i < 3;) { %s }", "while (i < 3) { %s }", "do { %s } while (i < 3);",
                "for (const k in { x: 0, y: 0, z: 0 }) { %s }", "for (const v of [0, 0, 0]) { %s }"}) {
            for (final var target : new String[]{"a", "b", "c"}) {
                assertEquals("3", visitsOfLabelSet(loop, target), loop + " " + target);
            }
        }
    }

    @Test
    public void test_nested_label_sets_stay_apart() {
        assertEquals(6, num("""
                let count = 0;
                a: b: for (let i = 0; i < 3; i++) {
                  c: d: for (let j = 0; j < 3; j++) {
                    count++;
                    if (j === 1) continue a;
                    continue c;
                  }
                }
                count
                """));
        assertEquals(1, num("let n = 0; a: b: for (;;) { for (;;) { n++; break a; } } n"));
        assertEquals(1, num("let n = 0; a: b: { n++; break a; } n"));
        assertEquals(1, num("let n = 0; a: b: switch (1) { case 1: n++; break a; default: n = 9; } n"));
        assertEquals(2, num("let n = 0; for (let i = 0; i < 2; i++) { a: b: { n++; continue; } } n"));
    }
}
