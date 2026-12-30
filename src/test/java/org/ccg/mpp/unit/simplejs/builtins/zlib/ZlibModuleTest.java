package org.ccg.mpp.unit.simplejs.builtins.zlib;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.ScriptResult;
import org.ccg.mpp.simplejs.host.SimpleHostBindings;
import org.junit.jupiter.api.Test;

public class ZlibModuleTest {
    static final String ZLIB = "import zlib from \"zlib\";\nimport args from \"args\";\n";
    private static final byte[] SAMPLE = ("MPP ☕ " + "compressible text ".repeat(200)).getBytes(StandardCharsets.UTF_8);
    private final SimpleJs engine = new SimpleJs();

    static ResourceLimits limits(long memoryBudgetBytes) {
        return new ResourceLimits(-1, 10_000, -1, false, false, List.of(), -1, -1, false, false, 16, 100, 1000,
                memoryBudgetBytes);
    }

    ScriptResult run(String body, String input) {
        return run(body, input, limits(-1));
    }

    ScriptResult run(String body, String input, ResourceLimits limits) {
        final var args = new JsonObject();
        if (input != null) {
            args.add("input", input);
        }
        return engine.run(ZLIB + body, new SimpleHostBindings(args, null, null, limits));
    }

    static String text(ScriptResult result) {
        assertFalse(result.isError(), () -> result.getErrorName() + ": " + result.getErrorMessage());
        return result.getValue().asJsonString().getValue();
    }

    static String base64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    private byte[] scriptOutput(String call) {
        return Base64.getDecoder().decode(text(run("return " + call + ".toString('base64');", base64(SAMPLE))));
    }

    private static byte[] readAll(java.io.InputStream in) throws IOException {
        try (in) {
            return in.readAllBytes();
        }
    }

    @Test
    public void test_gzip_from_a_script_reads_with_the_jdk_and_the_other_way_round() throws IOException {
        final var gzipped = scriptOutput("zlib.gzipSync(Buffer.from(args.input, 'base64'))");
        assertArrayEquals(SAMPLE, readAll(new GZIPInputStream(new ByteArrayInputStream(gzipped))));
        final var jdk = new ByteArrayOutputStream();
        try (var out = new GZIPOutputStream(jdk)) {
            out.write(SAMPLE);
        }
        assertEquals(base64(SAMPLE),
                text(run("return zlib.gunzipSync(Buffer.from(args.input, 'base64'))" + ".toString('base64');",
                        base64(jdk.toByteArray()))));
    }

    @Test
    public void test_deflate_and_raw_deflate_interoperate_with_the_jdk() throws IOException {
        final var zlibbed = scriptOutput("zlib.deflateSync(Buffer.from(args.input, 'base64'))");
        assertArrayEquals(SAMPLE, readAll(new InflaterInputStream(new ByteArrayInputStream(zlibbed))));
        final var raw = scriptOutput("zlib.deflateRawSync(Buffer.from(args.input, 'base64'))");
        assertArrayEquals(SAMPLE, readAll(new InflaterInputStream(new ByteArrayInputStream(raw), new Inflater(true))));
        final var jdkRaw = new ByteArrayOutputStream();
        try (var out = new DeflaterOutputStream(jdkRaw, new Deflater(Deflater.DEFAULT_COMPRESSION, true))) {
            out.write(SAMPLE);
        }
        assertEquals(base64(SAMPLE),
                text(run("return zlib.inflateRawSync(Buffer.from(args.input, 'base64'))" + ".toString('base64');",
                        base64(jdkRaw.toByteArray()))));
    }

    @Test
    public void test_every_format_round_trips_text_and_binary_inputs() {
        final var body = """
                const bytes = new Uint8Array(256).map((_, i) => i);
                const pairs = [["gzipSync", "gunzipSync"], ["deflateSync", "inflateSync"], ["deflateRawSync", "inflateRawSync"],
                    ["gzipSync", "unzipSync"], ["deflateSync", "unzipSync"]];
                const results = [];
                for (const [pack, unpack] of pairs) {
                    results.push(zlib[unpack](zlib[pack]("héllo ☕")).toString() === "héllo ☕");
                    results.push(zlib[unpack](zlib[pack](bytes.buffer)).equals(Buffer.from(bytes)));
                    results.push(zlib[unpack](zlib[pack](new DataView(bytes.buffer, 1, 3))).toString("hex") === "010203");
                }
                results.push(zlib.gunzipSync(zlib.gzipSync("")).length === 0);
                return JSON.stringify(results);
                """;
        assertFalse(text(run(body, null)).contains("false"));
    }

    @Test
    public void test_the_level_option_trades_size_for_speed() {
        final var body = """
                const input = Buffer.from(args.input, "base64");
                const stored = zlib.deflateSync(input, { level: zlib.constants.Z_NO_COMPRESSION });
                const best = zlib.deflateSync(input, { level: 9 });
                return [stored.length > input.length, best.length < input.length / 10,
                    zlib.inflateSync(stored).equals(input), zlib.inflateSync(best).equals(input)].join();
                """;
        assertEquals("true,true,true,true", text(run(body, base64(SAMPLE))));
    }

    @Test
    public void test_concatenated_gzip_members_decompress_as_one_stream() {
        final var body = "return zlib.gunzipSync(Buffer.concat([zlib.gzipSync('one '), zlib.gzipSync('two')])).toString();";
        assertEquals("one two", text(run(body, null)));
    }

    @Test
    public void test_named_imports_and_the_node_specifier_work() {
        final var result = engine.run(
                "import { gzipSync, gunzipSync, constants } from \"node:zlib\";\n"
                        + "return gunzipSync(gzipSync('named')).toString() + constants.Z_BEST_COMPRESSION;",
                new SimpleHostBindings(new JsonObject(), null, null, limits(-1)));
        assertEquals("named9", text(result));
    }

    @Test
    public void test_crc32_matches_the_published_value_and_continues_a_running_checksum() {
        final var body = "return [zlib.crc32('hello'), zlib.crc32('123456789'), zlib.crc32('world', zlib.crc32('hello '))"
                + " === zlib.crc32('hello world'), zlib.crc32(new Uint8Array(0))].join();";
        assertEquals("907060870,3421780262,true,0", text(run(body, null)));
    }

    @Test
    public void test_a_decompression_bomb_stops_at_max_output_length_or_the_memory_budget() {
        final var bomb = new ByteArrayOutputStream();
        try (var out = new GZIPOutputStream(bomb)) {
            out.write(new byte[16 << 20]);
        } catch (IOException impossible) {
            throw new AssertionError(impossible);
        }
        final var capped = text(run(
                "try { zlib.gunzipSync(Buffer.from(args.input, 'base64'), { maxOutputLength: 1024 }); "
                        + "return 'inflated'; } catch (e) { return e.name + ': ' + e.message; }",
                base64(bomb.toByteArray())));
        assertEquals("RangeError: zlib: the output is larger than maxOutputLength (1024 bytes)", capped);
        final var budget = run("return zlib.gunzipSync(Buffer.from(args.input, 'base64')).length;",
                base64(bomb.toByteArray()), limits(4 << 20));
        assertTrue(budget.isError());
        assertTrue(budget.getErrorMessage().toLowerCase(java.util.Locale.ROOT).contains("memory"),
                budget.getErrorMessage());
    }
}
