package org.ccg.mpp.unit.simplejs.builtins.zlib;

import static org.ccg.mpp.unit.simplejs.builtins.zlib.ZlibModuleTest.ZLIB;
import static org.ccg.mpp.unit.simplejs.builtins.zlib.ZlibModuleTest.limits;
import static org.ccg.mpp.unit.simplejs.builtins.zlib.ZlibModuleTest.text;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.SimpleHostBindings;
import org.junit.jupiter.api.Test;

public class ZlibErrorsTest {
    private final SimpleJs engine = new SimpleJs();

    private String failure(String call) {
        return text(engine.run(
                ZLIB + "try { " + call + "; return 'no error'; }\n"
                        + "catch (e) { return e.name + '|' + (e.code ?? '') + '|' + e.message; }",
                new SimpleHostBindings(new JsonObject(), null, null, limits(-1))));
    }

    @Test
    public void test_data_that_is_not_compressed_is_a_z_data_error() {
        assertEquals("Error|Z_DATA_ERROR|zlib: Not in GZIP format", failure("zlib.gunzipSync('plain text')"));
        assertEquals("Error|Z_DATA_ERROR|zlib: incorrect header check", failure("zlib.inflateSync('plain text')"));
        assertEquals("Error|Z_DATA_ERROR|zlib: invalid stored block lengths",
                failure("zlib.inflateRawSync(new Uint8Array([0, 1, 2, 3, 4, 5]))"));
    }

    @Test
    public void test_a_damaged_gzip_trailer_is_a_z_data_error() {
        assertEquals("Error|Z_DATA_ERROR|zlib: Corrupt GZIP trailer", failure("""
                const gzipped = zlib.gzipSync("checked");
                gzipped[gzipped.length - 5] ^= 0xff;
                zlib.gunzipSync(gzipped)"""));
    }

    @Test
    public void test_truncated_input_is_a_z_buf_error() {
        assertEquals("Error|Z_BUF_ERROR|zlib: unexpected end of file",
                failure("const z = zlib.gzipSync('truncated data'); zlib.gunzipSync(z.subarray(0, z.length - 6))"));
        assertEquals("Error|Z_BUF_ERROR|zlib: unexpected end of file",
                failure("const z = zlib.deflateSync('truncated data'); zlib.inflateSync(z.subarray(0, 4))"));
        assertEquals("Error|Z_BUF_ERROR|zlib: unexpected end of file", failure("zlib.gunzipSync(new Uint8Array(0))"));
    }

    @Test
    public void test_arguments_are_validated() {
        assertEquals("TypeError||zlib: the data must be a string, a Buffer, a TypedArray, a DataView or an ArrayBuffer",
                failure("zlib.gzipSync(42)"));
        assertEquals("no error", failure("if (zlib.gunzipSync(zlib.gzipSync('x', 9)).toString() !== 'x') throw 1"));
        assertEquals("RangeError||zlib: level must be an integer from -1 to 9",
                failure("zlib.gzipSync('x', { level: 10 })"));
        assertEquals("RangeError||zlib: level must be an integer from -1 to 9",
                failure("zlib.gzipSync('x', { level: 1.5 })"));
        assertEquals("RangeError||zlib: maxOutputLength must be an integer from 1 to 2147483639",
                failure("zlib.gunzipSync(zlib.gzipSync('x'), { maxOutputLength: 0 })"));
        assertEquals("RangeError||zlib: value must be an integer from 0 to 4294967295", failure("zlib.crc32('x', -1)"));
        assertEquals("TypeError||zlib: the data's ArrayBuffer is detached",
                failure("const b = new ArrayBuffer(4); b.transfer(); zlib.gzipSync(b)"));
    }
}
