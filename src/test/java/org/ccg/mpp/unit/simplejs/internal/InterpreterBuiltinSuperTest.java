package org.ccg.mpp.unit.simplejs.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.ccg.mpp.simplejs.internal.Interpreter;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

public class InterpreterBuiltinSuperTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            4 | class M extends Map { set(k, v) { return super.set(k, v * 2); } } const m = new M(); m.set('a', 2); m.get('a')
            101 | class M extends Map { get size() { return super.size + 100; } } const m = new M(); m.set(1, 1); m.size
            2 | class A extends Array { push(x) { return super.push(x + 1); } } const v = new A(); v.push(1); v[0]
            true | class A extends Array { static from(x) { return super.from(x); } } A.from([1, 2]) instanceof A
            2,4 | class A extends Array { map(f) { return super.map(f); } } new A(1, 2).map(x => x * 2).join()
            E:Error: x | class E extends Error { toString() { return 'E:' + super.toString(); } } new E('x').toString()
            1 | class S extends Set { add(x) { return super.add(x); } } new S().add(1).size
            2020 | class D extends Date { year() { return super.getFullYear(); } } new D(2020, 5, 15).year()
            true | class P extends Promise { static resolve(v) { return super.resolve(v); } } P.resolve(1) instanceof P
            7 | class U extends Uint8Array { fill7() { return super.fill(7); } } new U(2).fill7()[1]
            true | class R extends RegExp { exec(s) { return super.exec(s); } } new R('a').test('a')
            3 | class W extends WeakMap { set(k, v) { return super.set(k, v); } } const k = {}; new W().set(k, 3).get(k)
            2 | class T extends Temporal.PlainDate { next() { return super.add({ days: 1 }); } } new T(2026, 1, 1).next().day
            AB | class St extends String { up() { return super.toUpperCase(); } } new St('ab').up()
            """)
    public void test_super_calls_reach_built_in_parents(String expected, String source) {
        assertEquals(expected, JsCoercion.toStr(Interpreter.run(source), null));
    }
}
