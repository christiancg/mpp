package org.ccg.mpp.unit.simplejs.builtins.buffer;

import static org.ccg.mpp.unit.simplejs.builtins.buffer.BufferScripts.assertEval;
import static org.ccg.mpp.unit.simplejs.builtins.buffer.BufferScripts.error;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

public class BufferInstanceTest {
    @Test
    public void test_to_string_ranges() {
        assertEval("ell", "Buffer.from('hello').toString('utf8', 1, 4)");
        assertEval("llo", "Buffer.from('hello').toString(undefined, 2)");
        assertEval("", "Buffer.from('hello').toString('utf8', 9)");
        assertEval("", "Buffer.from('hello').toString('utf8', 3, 1)");
        assertEval("hello", "Buffer.from('hello').toString('utf8', -4, 99)");
        assertEval("hello", "Buffer.from('hello').toLocaleString()");
    }

    @Test
    public void test_every_encoding_round_trips() {
        for (final var encoding : new String[]{"utf8", "base64", "base64url", "hex", "latin1", "utf16le"}) {
            assertEval("héllo", "Buffer.from(Buffer.from('h\\u00e9llo').toString('" + encoding + "'), '" + encoding
                    + "').toString()");
        }
        assertEval("aGVsbG8=", "Buffer.from('hello').toString('base64')");
        assertEval("aGVsbG8", "Buffer.from('hello').toString('base64url')");
        assertEval("hi", "Buffer.from([0xe8, 0xe9]).toString('ascii') === 'hi' ? 'hi' : 'no'");
    }

    @Test
    public void test_node_decoding_quirks() {
        assertEval("��", "Buffer.from([0xff, 0xfe]).toString()");
        assertEval("efbfbd", "Buffer.from('\\ud800').toString('hex')");
        assertEval("ab", "Buffer.from('abc', 'hex').toString('hex')");
        assertEval("", "Buffer.from('zz', 'hex').toString('hex')");
        assertEval("hi", "Buffer.from('a G k = ! junk', 'base64').toString()");
        assertEval("68", "Buffer.from([0x68, 0x00, 0x69]).toString('utf16le') === 'h' ? '68' : 'x'");
    }

    @Test
    public void test_to_json_shape_and_equals() {
        assertEval("{\"type\":\"Buffer\",\"data\":[1,2]}", "JSON.stringify(Buffer.from([1, 2]))");
        assertEval("true,false",
                "[Buffer.from('a').equals(Buffer.from('a')), Buffer.from('a').equals(Buffer.from('b'))]");
        assertEval("true", "Buffer.from('a').equals(new Uint8Array([97]))");
        assertEquals("TypeError ERR_INVALID_ARG_TYPE", error("Buffer.from('a').equals('a')"));
    }

    @Test
    public void test_compare_with_ranges() {
        assertEval("0", "Buffer.from('abcd').compare(Buffer.from('xbcx'), 1, 3, 1, 3)");
        assertEval("-1", "Buffer.from('abc').compare(Buffer.from('abd'))");
        assertEval("1", "Buffer.from('abc').compare(Buffer.from('abc'), 3)");
        assertEval("-1", "Buffer.from('abc').compare(Buffer.from('abc'), 0, 3, 3)");
        assertEquals("RangeError ERR_OUT_OF_RANGE", error("Buffer.from('a').compare(Buffer.from('a'), 0, 5)"));
    }

    @Test
    public void test_slice_and_subarray_are_shared_views() {
        assertEval("hEllo", "const s = Buffer.from('hello'); s.slice(1, 3)[0] = 0x45; s.toString()");
        assertEval("lo", "Buffer.from('hello').subarray(-2).toString()");
        assertEval("", "Buffer.from('hello').subarray(4, 2).toString()");
        assertEval("true", "Buffer.isBuffer(Buffer.from('hello').slice(1))");
    }

    @Test
    public void test_copy_overlapping_and_out_of_range() {
        assertEval("3,ababc", "const b = Buffer.from('abcde'); const n = b.copy(b, 2, 0, 3); [n, b.toString()]");
        assertEval("2,xyc", "const t = Buffer.from('abc'); [Buffer.from('xyz').copy(t, 0, 0, 2), t.toString()]");
        assertEval("1,abx", "const t = Buffer.from('abc'); [Buffer.from('xyz').copy(t, 2), t.toString()]");
        assertEval("0", "Buffer.from('xyz').copy(Buffer.alloc(2), 5)");
        assertEquals("RangeError ERR_OUT_OF_RANGE", error("Buffer.from('xyz').copy(Buffer.alloc(2), -1)"));
        assertEquals("RangeError ERR_OUT_OF_RANGE", error("Buffer.from('xyz').copy(Buffer.alloc(2), 0, 9)"));
        assertEquals("RangeError ERR_OUT_OF_RANGE", error("Buffer.from('xyz').copy(Buffer.alloc(2), 0, 0, -1)"));
    }

    @Test
    public void test_fill_forms() {
        assertEval("6161616161", "Buffer.alloc(5).fill('a').toString('hex')");
        assertEval("0061610000", "Buffer.alloc(5).fill('a', 1, 3).toString('hex')");
        assertEval("6869686968", "Buffer.alloc(5).fill('aGk=', 'base64').toString('hex')");
        assertEval("0000", "Buffer.from('ab').fill('').toString('hex')");
        assertEval("0101", "Buffer.alloc(2).fill(257).toString('hex')");
        assertEquals("TypeError ERR_INVALID_ARG_VALUE", error("Buffer.alloc(2).fill('zz', 'hex')"));
        assertEquals("RangeError ERR_OUT_OF_RANGE", error("Buffer.alloc(2).fill(1, 0, 3)"));
    }

    @Test
    public void test_write_forms() {
        assertEval("5,hello", "const b = Buffer.alloc(5); [b.write('hello'), b.toString()]");
        assertEval("2,\u0000hi\u0000\u0000", "const b = Buffer.alloc(5); [b.write('hi', 1), b.toString()]");
        assertEval("0,ab", "const b = Buffer.from('ab'); [b.write('xyz', 0, 0, 'utf8'), b.toString()]");
        assertEval("2,6869", "const b = Buffer.alloc(2); [b.write('6869', 'hex'), b.toString('hex')]");
        assertEval("2", "Buffer.alloc(3).write('\\u00e9\\u00e9')");
        assertEquals("TypeError ERR_INVALID_ARG_TYPE", error("Buffer.alloc(2).write(5)"));
        assertEquals("RangeError ERR_OUT_OF_RANGE", error("Buffer.alloc(2).write('a', 3)"));
    }

    @Test
    public void test_a_buffer_is_a_uint8_array() {
        assertEval("true", "Buffer.from('abc') instanceof Uint8Array");
        assertEval("104,105", "[...Buffer.from('hi')].join(',')");
        assertEval("ij", "Buffer.from('hi').map(x => x + 1).toString()");
        assertEval("98", "Buffer.from('abc').find(x => x > 97)");
        assertEval("abc", "Buffer.from('cba').sort().toString()");
        assertEval("3", "Buffer.from('abc').byteLength");
    }
}
