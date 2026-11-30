package org.ccg.mpp.unit.simplejs.builtins.fs;

import static org.ccg.mpp.unit.simplejs.builtins.fs.FsTestSupport.eval;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class FsBufferInteropTest {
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
    public void test_reads_are_buffers_and_concat_of_reads_equals_one_read() {
        assertEquals("[true,true,true]",
                eval("fs.writeFileSync('/a', 'ab'); fs.writeFileSync('/b', 'cd');"
                        + " fs.writeFileSync('/ab', 'abcd'); const joined = Buffer.concat([fs.readFileSync('/a'),"
                        + " fs.readFileSync('/b')]); return [Buffer.isBuffer(fs.readFileSync('/a')),"
                        + " joined.equals(fs.readFileSync('/ab')), joined.toString('base64') === fs.readFileSync('/ab',"
                        + " 'base64')];"));
    }

    @Test
    public void test_writes_accept_a_buffer_and_a_view_of_one() {
        assertEquals("\"68690a|6869\"",
                eval("const b = Buffer.from('hi\\n'); fs.writeFileSync('/b', b);"
                        + " fs.writeFileSync('/v', b.subarray(0, 2)); return fs.readFileSync('/b', 'hex') + '|'"
                        + " + fs.readFileSync('/v', 'hex');"));
    }

    @Test
    public void test_binary_content_survives_a_round_trip() {
        assertEquals("true", eval("const bytes = Buffer.alloc(256); for (let i = 0; i < 256; i++) bytes[i] = i;"
                + " fs.writeFileSync('/bin', bytes); return fs.readFileSync('/bin').equals(bytes);"));
    }
}
