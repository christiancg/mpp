package org.ccg.mpp.unit.simplejs.builtins.buffer;

import static org.ccg.mpp.unit.simplejs.builtins.buffer.BufferScripts.assertEval;
import static org.ccg.mpp.unit.simplejs.builtins.buffer.BufferScripts.error;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

public class BufferNumbersTest {
    private static final String BYTES = "const b = Buffer.from([0x01, 0x02, 0x03, 0x04, 0xff, 0xfe, 0xfd, 0xfc]); ";

    @Test
    public void test_every_fixed_width_read() {
        assertEval("1,255,-1,-2", BYTES + "[b.readUInt8(0), b.readUInt8(4), b.readInt8(4), b.readInt8(5)]");
        assertEval("513,258,-257,-2",
                BYTES + "[b.readUInt16LE(0), b.readUInt16BE(0), b.readInt16LE(4)," + " b.readInt16BE(4)]");
        assertEval("67305985,16909060,-50462977,-66052",
                BYTES + "[b.readUInt32LE(0), b.readUInt32BE(0)," + " b.readInt32LE(4), b.readInt32BE(4)]");
        assertEval("4294901244", BYTES + "b.readUInt32BE(4)");
        assertEval("true", BYTES + "b.readUint16LE(0) === b.readUInt16LE(0)");
    }

    @Test
    public void test_floats_round_trip_with_nan_and_infinities() {
        assertEval("1.5,-0.25", "const b = Buffer.alloc(8); b.writeFloatLE(1.5); b.writeFloatBE(-0.25, 4);"
                + " [b.readFloatLE(0), b.readFloatBE(4)]");
        assertEval("3.141592653589793", "const b = Buffer.alloc(8); b.writeDoubleBE(Math.PI); b.readDoubleBE()");
        assertEval("NaN,Infinity,-Infinity",
                "const b = Buffer.alloc(24); b.writeDoubleLE(NaN);"
                        + " b.writeDoubleLE(Infinity, 8); b.writeDoubleLE(-Infinity, 16);"
                        + " [b.readDoubleLE(0), b.readDoubleLE(8), b.readDoubleLE(16)]");
        assertEval("0000c07f", "const b = Buffer.alloc(4); b.writeFloatLE(NaN); b.toString('hex')");
    }

    @Test
    public void test_bigint_reads_and_writes() {
        assertEval("18446744073709551615,-1",
                "const b = Buffer.alloc(8, 0xff); [b.readBigUInt64LE()," + " b.readBigInt64BE()].map(String)");
        assertEval("8,0102030405060708",
                "const b = Buffer.alloc(8);" + " [b.writeBigUInt64BE(0x0102030405060708n), b.toString('hex')]");
        assertEval("-2", "const b = Buffer.alloc(8); b.writeBigInt64LE(-2n); String(b.readBigInt64LE())");
        assertEval("true", "Buffer.alloc(8).readBigUint64LE === Buffer.alloc(8).readBigUInt64LE");
        assertEquals("RangeError ERR_OUT_OF_RANGE", error("Buffer.alloc(8).writeBigUInt64LE(2n ** 64n)"));
        assertEquals("RangeError ERR_OUT_OF_RANGE", error("Buffer.alloc(8).writeBigInt64LE(2n ** 63n)"));
        assertEquals("TypeError ERR_INVALID_ARG_TYPE", error("Buffer.alloc(8).writeBigInt64LE(1)"));
    }

    @Test
    public void test_writes_return_the_next_offset_and_check_their_value() {
        assertEval("1,fe00", "const b = Buffer.alloc(2); [b.writeUInt8(254), b.toString('hex')]");
        assertEval("4,ffff", "const b = Buffer.alloc(4); [b.writeInt16BE(-1, 2), b.toString('hex').slice(4)]");
        assertEval("4,deadbeef", "const b = Buffer.alloc(4); [b.writeUint32BE(0xdeadbeef), b.toString('hex')]");
        assertEquals("RangeError ERR_OUT_OF_RANGE", error("Buffer.alloc(1).writeUInt8(256)"));
        assertEquals("RangeError ERR_OUT_OF_RANGE", error("Buffer.alloc(1).writeInt8(-129)"));
        assertEquals("RangeError ERR_OUT_OF_RANGE", error("Buffer.alloc(4).writeUInt32LE(-1)"));
    }

    @Test
    public void test_variable_width_forms() {
        assertEval("1108152157446", "Buffer.from([1, 2, 3, 4, 5, 6]).readUIntBE(0, 6)");
        assertEval("197121", "Buffer.from([1, 2, 3]).readUIntLE(0, 3)");
        assertEval("-1", "Buffer.from([0xff, 0xff, 0xff]).readIntBE(0, 3)");
        assertEval("3,563412", "const b = Buffer.alloc(3); [b.writeUIntLE(0x123456, 0, 3), b.toString('hex')]");
        assertEval("2,ff85", "const b = Buffer.alloc(2); [b.writeIntBE(-123, 0, 2), b.toString('hex')]");
        assertEval("true", "Buffer.alloc(2).readUintBE === Buffer.alloc(2).readUIntBE");
        assertEquals("RangeError ERR_OUT_OF_RANGE", error("Buffer.alloc(8).readUIntLE(0, 7)"));
        assertEquals("TypeError ERR_INVALID_ARG_TYPE", error("Buffer.alloc(8).readUIntLE(0)"));
    }

    @Test
    public void test_bounds_errors() {
        assertEquals("RangeError ERR_BUFFER_OUT_OF_BOUNDS", error("Buffer.alloc(2).readUInt32LE()"));
        assertEquals("RangeError ERR_OUT_OF_RANGE", error("Buffer.alloc(4).readUInt16LE(3)"));
        assertEquals("RangeError ERR_OUT_OF_RANGE", error("Buffer.alloc(4).readUInt8(-1)"));
        assertEquals("RangeError ERR_OUT_OF_RANGE", error("Buffer.alloc(4).readUInt8(1.5)"));
        assertEquals("TypeError ERR_INVALID_ARG_TYPE", error("Buffer.alloc(4).readUInt8('1')"));
        assertEquals("TypeError ERR_INVALID_ARG_TYPE", error("Buffer.prototype.readUInt8.call({}, 0)"));
    }
}
