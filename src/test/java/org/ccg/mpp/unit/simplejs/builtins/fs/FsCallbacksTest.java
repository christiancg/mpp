package org.ccg.mpp.unit.simplejs.builtins.fs;

import static org.ccg.mpp.unit.simplejs.builtins.fs.FsTestSupport.eval;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class FsCallbacksTest {
    @BeforeAll
    static void setUp() throws Exception {
        FsTestSupport.setUpServer();
    }

    @AfterAll
    static void tearDown() throws Exception {
        FsTestSupport.tearDownServer();
    }

    @BeforeEach
    void start() throws Exception {
        FsTestSupport.startFiles();
    }

    @AfterEach
    void stop() {
        FsTestSupport.stopFiles();
    }

    @Test
    public void test_every_function_calls_back_with_null_and_its_value() {
        final var calls = Arrays.stream(FsFormsSupport.CALLS).map(call -> " seen.push(await new Promise(r => fs."
                + call[0] + "(" + call[1] + ", (err, v) => r(String(err) + ':' + typeof v))));")
                .collect(Collectors.joining());
        assertEquals(
                "[\"null:string\",\"null:undefined\",\"null:undefined\",\"null:object\",\"null:object\","
                        + "\"null:object\",\"null:string\",\"null:undefined\",\"null:undefined\",\"null:undefined\","
                        + "\"null:undefined\",\"null:undefined\",\"null:undefined\"]",
                eval(FsFormsSupport.SETUP + " const seen = [];" + calls + " return seen;"));
    }

    @Test
    public void test_an_error_is_the_only_argument() {
        assertEquals("[\"ENOENT\",1]", eval("return new Promise(r => fs.readFile('/none', function (err) {"
                + " r([err.code, arguments.length]); }));"));
    }

    @Test
    public void test_the_callback_runs_on_a_later_tick() {
        assertEquals("[\"after\",\"callback\"]",
                eval("const order = []; fs.writeFile('/c', 'x', () =>"
                        + " order.push('callback')); order.push('after'); await new Promise(r => setTimeout(r, 0));"
                        + " return order;"));
    }

    @Test
    public void test_a_missing_callback_is_a_type_error() {
        assertEquals("\"TypeError ERR_INVALID_ARG_TYPE\"",
                eval("try { fs.readFile('/x'); }" + " catch (e) { return e.name + ' ' + e.code; }"));
    }

    @Test
    public void test_a_throwing_callback_does_not_corrupt_the_loop() {
        assertEquals("[\"next\",\"x\"]",
                eval("fs.writeFile('/c', 'x', () => { throw new Error('boom'); });"
                        + " const next = await new Promise(r => fs.stat('/c', () => r('next')));"
                        + " return [next, fs.readFileSync('/c', 'utf8')];"));
    }
}
