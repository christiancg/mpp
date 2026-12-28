package org.ccg.mpp.unit.simplejs.builtins;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsString;
import org.junit.jupiter.api.Test;

public class IteratorHelperBuiltinsTest {
    private static double num() {
        return ((JsNumber) Interpreter.run("function* g(){yield 1;yield 2;yield 3;} g().reduce((a, b) => a + b)"))
                .getValue();
    }

    private static String str(String source) {
        return ((JsString) Interpreter.run(source)).getValue();
    }

    @Test
    public void test_iterator_take_negative_throws() {
        final var source = """
                let result = 'no throw';
                try {
                    function* g() { yield 1; }
                    g().take(-1);
                } catch (e) {
                    result = e.name;
                }
                result
                """;
        assertEquals("RangeError", str(source));
    }

    @Test
    public void test_iterator_map_non_function_throws() {
        final var source = """
                let result = 'no throw';
                try {
                    function* g() { yield 1; }
                    g().map(5).next();
                } catch (e) {
                    result = e.name;
                }
                result
                """;
        assertEquals("TypeError", str(source));
    }

    @Test
    public void test_iterator_reduce_empty_no_initial_throws() {
        final var source = """
                let result = 'no throw';
                try {
                    function* g() {}
                    g().reduce((a, b) => a + b);
                } catch (e) {
                    result = e.name;
                }
                result
                """;
        assertEquals("TypeError", str(source));
    }

    @Test
    public void test_iterator_reduce_no_initial_seed() {
        assertEquals(6, num());
    }

    @Test
    public void test_iterator_every_true_and_find_missing() {
        assertEquals("true", str("function* g(){yield 1;yield 2;} String(g().every(x => x > 0))"));
        assertEquals("undefined", str("function* g(){yield 1;yield 2;} String(g().find(x => x > 5))"));
    }

    @Test
    public void test_iterator_take_and_drop_beyond_length() {
        assertEquals("1,2", str("function* g(){yield 1;yield 2;} g().take(10).toArray().join(',')"));
        assertEquals("", str("function* g(){yield 1;yield 2;} g().drop(10).toArray().join(',')"));
    }

    @Test
    public void test_iterator_flat_map_empty_inner() {
        assertEquals("1,3", str(
                "function* g(){yield 1;yield 2;yield 3;} g().flatMap(x => x === 2 ? [] : [x]).toArray().join(',')"));
    }

    @Test
    public void test_take_limit_validated_before_iteration() {
        final var source = """
                let closed = 'no';
                const closable = {
                    __proto__: Iterator.prototype,
                    get next() { throw new Error('next should not be read'); },
                    return() { closed = 'yes'; return {}; }
                };
                let thrown = 'none';
                try { closable.take(NaN); } catch (e) { thrown = e.name; }
                const coerced = [0, 1, 2].values().take({ valueOf() { return 2; } }).toArray().join('');
                thrown + ':' + closed + ':' + coerced
                """;
        assertEquals("RangeError:yes:01", str(source));
    }

    private static final String[] HELPERS = {"map(x => x)", "filter(() => true)", "take(5)", "drop(0)",
            "flatMap(x => [x])", "chunks(1)", "windows(1)"};

    @Test
    public void aThrowingStepCompletesTheHelper() {
        for (final var helper : HELPERS) {
            assertEquals("boom:true:true:1:0", str("""
                    let nexts = 0, returns = 0;
                    const source = { __proto__: Iterator.prototype, next() { nexts++; throw new Error('boom'); },
                        return() { returns++; return {}; } };
                    const helper = source.%s;
                    let thrown;
                    try { helper.next(); } catch (e) { thrown = e.message; }
                    [thrown, helper.next().done, helper.return().done, nexts, returns].join(':')
                    """.formatted(helper)), helper);
        }
    }

    @Test
    public void returnBeforeTheFirstStepCompletesTheHelperBeforeClosingTheSource() {
        for (final var helper : HELPERS) {
            assertEquals("true:true:true:1", str("""
                    let returns = 0, inner = [];
                    const source = { __proto__: Iterator.prototype, next() { throw new Error('stepped'); },
                        return() { returns++; inner = [helper.next().done, helper.return().done]; return {}; } };
                    const helper = source.%s;
                    const outer = helper.return().done;
                    [...inner, outer, returns].join(':')
                    """.formatted(helper)), helper);
        }
    }

    @Test
    public void reentrantCallsOfARunningHelperAreRefused() {
        assertEquals("TypeError:TypeError", str("""
                const names = [];
                const attempt = action => { try { action(); } catch (e) { names.push(e.name); } };
                const source = { __proto__: Iterator.prototype, next() { attempt(() => helper.next());
                    return { value: 1, done: false }; }, return() { attempt(() => helper.return()); return {}; } };
                const helper = source.map(x => x);
                helper.next();
                helper.return();
                names.join(':')
                """));
    }

    @Test
    public void aFailedCloseStillCompletesTheHelper() {
        assertEquals("close:true:1", str("""
                let returns = 0, thrown;
                const source = { __proto__: Iterator.prototype, next() { return { value: 1, done: false }; },
                    return() { returns++; throw new Error('close'); } };
                const helper = source.map(x => x);
                helper.next();
                try { helper.return(); } catch (e) { thrown = e.message; }
                [thrown, helper.return().done, returns].join(':')
                """));
    }

    @Test
    public void dropDoesNotReadTheValuesItSkips() {
        assertEquals("3", str("""
                let n = 0; const read = [];
                const source = { __proto__: Iterator.prototype, next() { const id = ++n;
                    return { done: false, get value() { read.push(id); return id; } }; } };
                source.drop(2).next();
                read.join()
                """));
    }

    @Test
    public void flatMapClosesOnlyTheOuterIteratorWhenTheInnerStepThrows() {
        final var script = """
                let outer = 0, inner = 0, thrown;
                const source = { __proto__: Iterator.prototype, next() { return { value: 1, done: false }; },
                    return() { outer++; return {}; } };
                const nested = { [Symbol.iterator]() { return this; }, %s };
                const helper = source.flatMap(() => nested);
                try { helper.next(); helper.return(); } catch (e) { thrown = e.message; }
                [thrown, outer, inner].join(':')
                """;
        assertEquals("step:1:0",
                str(script.formatted("next() { throw new Error('step'); }, return() { inner++; return {}; }")));
        assertEquals("close:1:1", str(script.formatted(
                "next() { return { value: 1, done: false }; }, return() { inner++; throw new Error('close'); }")));
    }
}
