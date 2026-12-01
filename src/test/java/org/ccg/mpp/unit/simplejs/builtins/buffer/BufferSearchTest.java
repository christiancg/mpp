package org.ccg.mpp.unit.simplejs.builtins.buffer;

import static org.ccg.mpp.unit.simplejs.builtins.buffer.BufferScripts.assertEval;
import static org.ccg.mpp.unit.simplejs.builtins.buffer.BufferScripts.error;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

public class BufferSearchTest {
    private static final String HAYSTACK = "const b = Buffer.from('this is a buffer is'); ";

    @Test
    public void test_string_buffer_and_number_needles() {
        assertEval("2,10,105,-1", HAYSTACK + "[b.indexOf('is'), b.indexOf(Buffer.from('buffer')), b.indexOf(105)"
                + " === 2 ? 105 : 0, b.indexOf('nope')]");
        assertEval("17,true,false", HAYSTACK + "[b.lastIndexOf('is'), b.includes('buf'), b.includes('xyz')]");
        assertEval("0", HAYSTACK + "b.indexOf(116 + 256)");
        assertEval("0", HAYSTACK + "b.indexOf(new Uint8Array([116, 104]))");
    }

    @Test
    public void test_byte_offsets() {
        assertEval("5,17,-1", HAYSTACK + "[b.indexOf('is', 3), b.indexOf('is', -3), b.indexOf('is', 99)]");
        assertEval("5,2,-1", HAYSTACK + "[b.lastIndexOf('is', 16), b.lastIndexOf('is', -16), b.lastIndexOf('t', -99)]");
        assertEval("0,19", HAYSTACK + "[b.indexOf(''), b.indexOf('', 99)]");
    }

    @Test
    public void test_an_encoding_on_the_needle() {
        assertEval("10", HAYSTACK + "b.indexOf('YnVmZmVy', 'base64')");
        assertEval("10", HAYSTACK + "b.indexOf('627566666572', 0, 'hex')");
        assertEquals("TypeError ERR_INVALID_ARG_TYPE", error(HAYSTACK + "b.indexOf({})"));
        assertEquals("TypeError ERR_UNKNOWN_ENCODING", error(HAYSTACK + "b.indexOf('x', 0, 'nope')"));
    }
}
