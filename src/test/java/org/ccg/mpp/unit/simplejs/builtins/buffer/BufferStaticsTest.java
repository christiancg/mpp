package org.ccg.mpp.unit.simplejs.builtins.buffer;

import static org.ccg.mpp.unit.simplejs.builtins.buffer.BufferScripts.assertEval;
import static org.ccg.mpp.unit.simplejs.builtins.buffer.BufferScripts.error;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

public class BufferStaticsTest {
    @Test
    public void test_from_every_source_type() {
        assertEval("68656c6c6f", "Buffer.from('hello').toString('hex')");
        assertEval("010203", "Buffer.from([1, 2, 3]).toString('hex')");
        assertEval("ff00", "Buffer.from([255, 256]).toString('hex')");
        assertEval("0100", "Buffer.from(new Uint16Array([1, 256])).toString('hex')");
        assertEval("6869", "Buffer.from(Buffer.from('hi')).toString('hex')");
        assertEval("0203", "Buffer.from({ length: 2, 0: 2, 1: 3 }).toString('hex')");
        assertEval("0708", "Buffer.from({ type: 'Buffer', data: [7, 8] }).toString('hex')");
    }

    @Test
    public void test_from_an_array_buffer_shares_its_memory() {
        assertEval("9,1", "const ab = new Uint8Array([1, 2, 3]).buffer; const b = Buffer.from(ab, 1, 1);"
                + " new Uint8Array(ab)[1] = 9; [b[0], b.length]");
        assertEquals("RangeError ERR_BUFFER_OUT_OF_BOUNDS", error("Buffer.from(new ArrayBuffer(2), 3)"));
        assertEquals("RangeError ERR_BUFFER_OUT_OF_BOUNDS", error("Buffer.from(new ArrayBuffer(2), 1, 2)"));
    }

    @Test
    public void test_from_every_encoding() {
        assertEval("hi", "Buffer.from('aGk=', 'base64').toString()");
        assertEval("hi", "Buffer.from('aGk', 'base64url').toString()");
        assertEval("hi", "Buffer.from('6869', 'hex').toString()");
        assertEval("e9", "Buffer.from('\\u00e9', 'latin1').toString('hex')");
        assertEval("e9", "Buffer.from('\\u00e9', 'binary').toString('hex')");
        assertEval("e9", "Buffer.from('\\u00e9', 'ascii').toString('hex')");
        assertEval("6800", "Buffer.from('h', 'utf16le').toString('hex')");
        assertEval("6800", "Buffer.from('h', 'ucs2').toString('hex')");
        assertEval("c3a9", "Buffer.from('\\u00e9', 'UTF-8').toString('hex')");
    }

    @Test
    public void test_an_unknown_encoding_is_a_type_error() {
        assertEquals("TypeError ERR_UNKNOWN_ENCODING", error("Buffer.from('x', 'nope')"));
        assertEquals("TypeError ERR_INVALID_ARG_TYPE", error("Buffer.from(5)"));
    }

    @Test
    public void test_alloc_fill_forms() {
        assertEval("000000", "Buffer.alloc(3).toString('hex')");
        assertEval("070707", "Buffer.alloc(3, 7).toString('hex')");
        assertEval("ababa", "Buffer.alloc(5, 'ab').toString()");
        assertEval("6869", "Buffer.alloc(2, 'aGk=', 'base64').toString('hex')");
        assertEval("010201", "Buffer.alloc(3, Buffer.from([1, 2])).toString('hex')");
        assertEval("0000", "Buffer.allocUnsafe(2).toString('hex')");
        assertEval("0000", "Buffer.allocUnsafeSlow(2).toString('hex')");
        assertEquals("TypeError ERR_INVALID_ARG_TYPE", error("Buffer.alloc('3')"));
        assertEquals("RangeError ERR_OUT_OF_RANGE", error("Buffer.alloc(-1)"));
    }

    @Test
    public void test_concat_with_and_without_a_total_length() {
        assertEval("abcd", "Buffer.concat([Buffer.from('ab'), Buffer.from('cd')]).toString()");
        assertEval("abc", "Buffer.concat([Buffer.from('ab'), Buffer.from('cd')], 3).toString()");
        assertEval("61620000", "Buffer.concat([Buffer.from('ab')], 4).toString('hex')");
        assertEval("0", "Buffer.concat([]).length");
        assertEquals("TypeError ERR_INVALID_ARG_TYPE", error("Buffer.concat(['x'])"));
        assertEquals("TypeError ERR_INVALID_ARG_TYPE", error("Buffer.concat('x')"));
    }

    @Test
    public void test_concat_skips_empty_parts_wherever_they_are() {
        assertEval("6162", "Buffer.concat([Buffer.alloc(0), Buffer.from('ab')]).toString('hex')");
        assertEval("616263", "Buffer.concat([Buffer.from('a'), Buffer.alloc(0), Buffer.from('bc')]).toString('hex')");
        assertEval("6162", "Buffer.concat([Buffer.from('ab'), new Uint8Array(0)]).toString('hex')");
        assertEval("0203", "const b = Buffer.from([1, 2, 3]); Buffer.concat([b.subarray(1, 1), b.subarray(1)])"
                + ".toString('hex')");
        assertEval("616200", "Buffer.concat([Buffer.alloc(0), Buffer.from('ab')], 3).toString('hex')");
        assertEval("0", "Buffer.concat([Buffer.alloc(0), Buffer.alloc(0)]).length");
    }

    @Test
    public void test_byte_length_is_encod_aware() {
        assertEval("6", "Buffer.byteLength('h\\u00e9llo')");
        assertEval("4", "Buffer.byteLength('\\ud83d\\ude00')");
        assertEval("3", "Buffer.byteLength('\\ud800')");
        assertEval("2", "Buffer.byteLength('aGk=', 'base64')");
        assertEval("8", "Buffer.byteLength(new ArrayBuffer(8))");
        assertEval("4", "Buffer.byteLength(new Uint16Array(2))");
        assertEval("3", "Buffer.byteLength(new DataView(new ArrayBuffer(3)))");
    }

    @Test
    public void test_is_buffer_is_encoding_and_compare() {
        assertEval("true,false,false",
                "[Buffer.isBuffer(Buffer.alloc(1)), Buffer.isBuffer(new Uint8Array(1))," + " Buffer.isBuffer('x')]");
        assertEval("true,true,false,false", "[Buffer.isEncoding('utf8'), Buffer.isEncoding('HEX'),"
                + " Buffer.isEncoding('nope'), Buffer.isEncoding(1)]");
        assertEval("-1,0,1,-1",
                "[Buffer.compare(Buffer.from('a'), Buffer.from('b')),"
                        + " Buffer.compare(Buffer.from('a'), Buffer.from('a')), Buffer.compare(Buffer.from('b'),"
                        + " Buffer.from('a')), Buffer.compare(Buffer.from('a'), Buffer.from('ab'))]");
        assertEval("b,c", "[Buffer.from('c'), Buffer.from('b')].sort(Buffer.compare).join(',')");
    }

    @Test
    public void test_the_constructor_and_inherited_statics() {
        assertEval("3", "new Buffer('abc').length");
        assertEval("4", "Buffer(4).length");
        assertEval("hi", "Buffer.of(104, 105).toString()");
        assertEval("true", "Object.getPrototypeOf(Buffer) === Uint8Array");
        assertEval("true", "Buffer[Symbol.species] === Buffer");
        assertEval("8192", "Buffer.poolSize");
        assertEquals("true", BufferScripts.eval("Buffer.prototype.constructor === Buffer"));
    }
}
