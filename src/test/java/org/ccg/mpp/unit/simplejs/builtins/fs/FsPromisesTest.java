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

public class FsPromisesTest {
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
    public void test_every_function_settles_once_per_form() {
        final var calls = Arrays.stream(FsFormsSupport.CALLS)
                .map(call -> " kinds.push(await fs.promises." + call[0] + "(" + call[1] + ").then(v => typeof v));")
                .collect(Collectors.joining());
        assertEquals(
                "[\"string\",\"undefined\",\"undefined\",\"object\",\"object\",\"object\",\"string\","
                        + "\"undefined\",\"undefined\",\"undefined\",\"undefined\",\"undefined\",\"undefined\"]",
                eval(FsFormsSupport.SETUP + " const kinds = [];" + calls + " return kinds;"));
    }

    @Test
    public void test_fs_promises_and_the_module_are_one_object() {
        assertEquals("[true,true,true]",
                eval("const a = await import('fs/promises');"
                        + " const b = await import('node:fs/promises'); return [a.default === fs.promises,"
                        + " b.default === fs.promises, fs.promises.constants === fs.constants];"));
        assertEquals("\"abc\"", FsTestSupport.json(FsTestSupport.run("import { readFile, writeFile } from"
                + " 'fs/promises'; await writeFile('/n.txt', 'abc'); return await readFile('/n.txt', 'utf8');")));
    }

    @Test
    public void test_a_failure_rejects_and_is_catchable() {
        assertEquals("[\"ENOENT\",\"ENOENT\",true]",
                eval("const viaCatch = await fs.promises.readFile('/none')"
                        + " .catch(e => e.code); let viaTry; try { await fs.promises.stat('/none'); }"
                        + " catch (e) { viaTry = e.code; } const typed = await fs.promises.readFile(5).catch(e =>"
                        + " e instanceof TypeError); return [viaCatch, viaTry, typed];"));
    }

    @Test
    public void test_the_promise_is_already_settled() {
        assertEquals("[\"sync done\",\"then\"]",
                eval("fs.writeFileSync('/p', 'x'); const order = [];"
                        + " const pending = fs.promises.readFile('/p').then(() => order.push('then'));"
                        + " order.push('sync done'); await pending; return order;"));
    }
}
