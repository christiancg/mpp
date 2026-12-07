package org.ccg.mpp.unit.simplejs.builtins;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.SimpleHostBindings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

public class WebStreamsCodecsTest {
    private static final String HELPERS = """
            const encoder = new TextEncoder();
            async function compress(text, format) {
                const stream = new Blob([text]).stream().pipeThrough(new CompressionStream(format));
                return new Uint8Array(await new Response(stream).arrayBuffer());
            }
            async function decompress(bytes, format, split) {
                const ds = new DecompressionStream(format);
                const writer = ds.writable.getWriter();
                const text = new Response(ds.readable).text();
                for (let i = 0; i < bytes.length; i += split) {
                    writer.write(bytes.slice(i, i + split)).catch(() => undefined);
                }
                writer.close().catch(() => undefined);
                return text.then((value) => value, (e) => e.name + ": " + e.message);
            }
            const gz = await compress("hello gzip", "gzip");
            const withHeader = (flags, fields) => {
                const head = gz.slice(0, 10);
                head[3] = flags;
                return new Uint8Array([...head, ...fields, ...gz.slice(10)]);
            };
            const fields = [4, 0, 1, 2, 3, 4, ...encoder.encode("name.txt"), 0, ...encoder.encode("note"), 0, 0, 0];
            """;

    private static String run(String body) {
        final var result = new SimpleJs().run(HELPERS + body, SimpleHostBindings.empty());
        assertFalse(result.isError(), () -> result.getErrorName() + ": " + result.getErrorMessage());
        return result.getValue().asJsonString().getValue();
    }

    @ParameterizedTest
    @CsvSource({"1", "3", "1000"})
    public void test_a_gzip_header_with_every_optional_field_decodes_whatever_the_chunking(int split) {
        assertEquals("hello gzip",
                run("return await decompress(withHeader(4 | 8 | 16 | 2, fields), 'gzip', " + split + ");"));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "const bad = gz.slice(); bad[bad.length - 8] ^= 1; return await decompress(bad, 'gzip', 1000);"
                    + "|TypeError: DecompressionStream: The gzip data failed its CRC check.",
            "const bad = gz.slice(); bad[bad.length - 1] ^= 1; return await decompress(bad, 'gzip', 1000);"
                    + "|TypeError: DecompressionStream: The gzip data length does not match its trailer.",
            "return await decompress(gz.slice(0, gz.length - 3), 'gzip', 1000);"
                    + "|TypeError: DecompressionStream: The compressed data ended before the end of the stream.",
            "return await decompress(new Uint8Array([...gz, 1, 2]), 'gzip', 1000);"
                    + "|TypeError: DecompressionStream: Junk found after end of compressed data.",
            "const bad = gz.slice(); bad[0] = 0; return await decompress(bad, 'gzip', 1000);"
                    + "|TypeError: DecompressionStream: Incorrect gzip header.",
            "const bad = gz.slice(); bad[2] = 7; return await decompress(bad, 'gzip', 1000);"
                    + "|TypeError: DecompressionStream: Unknown gzip compression method.",
            "return await decompress(new Uint8Array([0x78, 0x3f, 0, 0, 0, 1, 0x4b, 0x04, 0]), 'deflate', 1000);"
                    + "|TypeError: DecompressionStream: A preset dictionary is not supported.",
            "return await decompress(new Uint8Array([0xff, 0xff, 0xff]), 'deflate-raw', 1000);"
                    + "|TypeError: DecompressionStream: invalid block type"})
    public void test_broken_compressed_input_errors_the_stream_with_a_type_error(String body, String expected) {
        assertEquals(expected, run(body));
    }

    @Test
    public void test_every_format_round_trips_and_the_output_is_a_plain_uint8array() {
        assertEquals("deflate:true:true,deflate-raw:true:true,gzip:true:true", run("""
                const results = [];
                for (const format of ["deflate", "deflate-raw", "gzip"]) {
                    const packed = await compress("abc".repeat(500), format);
                    const reader = new Blob([packed]).stream().pipeThrough(new DecompressionStream(format)).getReader();
                    const first = (await reader.read()).value;
                    results.push(format + ":" + (Object.getPrototypeOf(first) === Uint8Array.prototype) + ":"
                        + (packed.length < 1500));
                }
                return results.join(",");
                """));
    }

    @Test
    public void test_cancelling_a_codec_stream_releases_it_and_node_zlib_errors_carry_z_data_error() {
        assertEquals("cancelled|Z_DATA_ERROR|-3", run("""
                import zlib from "zlib";
                const cs = new CompressionStream("gzip");
                const writer = cs.writable.getWriter();
                writer.write(encoder.encode("x")).catch(() => undefined);
                await cs.readable.cancel("stop");
                const gunzip = zlib.createGunzip();
                const failure = await new Promise((resolve) => {
                    gunzip.on("error", (e) => resolve(e.code + "|" + e.errno));
                    gunzip.end(Buffer.from([1, 2, 3, 4]));
                });
                return "cancelled|" + failure;
                """));
    }
}
