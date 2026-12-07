package org.ccg.mpp.unit.simplejs.builtins;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.FetchRequest;
import org.ccg.mpp.simplejs.host.FetchResponse;
import org.ccg.mpp.simplejs.host.NetworkAccess;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.ScriptResult;
import org.ccg.mpp.unit.simplejs.host.NetworkHostBindings;
import org.junit.jupiter.api.Test;

public class FetchBinaryBodyTest {
    private static final byte[] EDGES = {0, 127, (byte) 128, (byte) 255};
    private final SimpleJs engine = new SimpleJs();

    private static ResourceLimits limits(long maxBytes) {
        return new ResourceLimits(-1, 2000, -1, false, true, List.of("*"), maxBytes, -1);
    }

    private ScriptResult run(String source, NetworkAccess network) {
        return engine.run(source, NetworkHostBindings.of(network, limits(-1)));
    }

    private static NetworkAccess answering(byte[] body) {
        return _ -> new FetchResponse(200, "OK", Map.of("content-type", "application/octet-stream"), body, null);
    }

    private static String text(ScriptResult result) {
        assertFalse(result.isError(), () -> result.getErrorName() + ": " + result.getErrorMessage());
        return result.getValue().asJsonString().getValue();
    }

    @Test
    public void test_array_buffer_returns_every_byte_unchanged() {
        final var source = """
                const r = await fetch('https://x/');
                const buffer = await r.arrayBuffer();
                return [buffer instanceof ArrayBuffer, buffer.byteLength, ...new Uint8Array(buffer)].join(',');
                """;
        assertEquals("true,4,0,127,128,255", text(run(source, answering(EDGES))));
    }

    @Test
    public void test_a_body_reads_once_and_clone_gives_an_independent_copy() {
        final var source = """
                const r = await fetch('https://x/');
                const copy = r.clone();
                const first = await r.bytes();
                first[0] = 9;
                const second = await copy.bytes();
                const again = await r.bytes().then(() => "read twice", (e) => e.name + ": " + e.message);
                return [first instanceof Uint8Array, second[0], second[3], second.length, r.bodyUsed, again].join(',');
                """;
        assertEquals("true,0,255,4,true,TypeError: Body is unusable: Body has already been consumed.",
                text(run(source, answering(EDGES))));
    }

    @Test
    public void test_text_and_json_decode_with_the_response_charset() {
        final NetworkAccess latin1 = _ -> new FetchResponse(200, "OK", Map.of(),
                "{\"word\":\"café\"}".getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.ISO_8859_1);
        final var source = """
                const r = await fetch('https://x/');
                const copy = r.clone();
                const text = await r.text();
                return text + '|' + text.length + '|' + (await copy.json()).word;
                """;
        assertEquals("{\"word\":\"café\"}|15|café", text(run(source, latin1)));
    }

    @Test
    public void test_binary_request_bodies_are_sent_as_their_bytes() {
        final var bodies = new ArrayList<byte[]>();
        final NetworkAccess capture = request -> {
            bodies.add(request.body());
            return new FetchResponse(200, "OK", Map.of(), "");
        };
        final var source = """
                const bytes = new Uint8Array([0, 127, 128, 255, 7]);
                await fetch('https://x/', { method: 'POST', body: bytes.subarray(0, 4) });
                await fetch('https://x/', { method: 'POST', body: bytes.buffer });
                await fetch('https://x/', { method: 'POST', body: new DataView(bytes.buffer, 1, 2) });
                await fetch('https://x/', { method: 'POST', body: Buffer.from([1, 2, 3]).subarray(1) });
                await fetch('https://x/', { method: 'POST', body: 'ñ' });
                await fetch('https://x/', { method: 'POST' });
                return 'sent';
                """;
        assertEquals("sent", text(run(source, capture)));
        assertArrayEquals(EDGES, bodies.get(0));
        assertArrayEquals(new byte[]{0, 127, (byte) 128, (byte) 255, 7}, bodies.get(1));
        assertArrayEquals(new byte[]{127, (byte) 128}, bodies.get(2));
        assertArrayEquals(new byte[]{2, 3}, bodies.get(3));
        assertArrayEquals("ñ".getBytes(StandardCharsets.UTF_8), bodies.get(4));
        assertNull(bodies.get(5));
    }

    @Test
    public void test_a_detached_array_buffer_body_is_a_type_error() {
        final var source = """
                const buffer = new ArrayBuffer(4);
                buffer.transfer();
                try { await fetch('https://x/', { method: 'POST', body: buffer }); return 'sent'; }
                catch (e) { return e.name + ': ' + e.message; }
                """;
        assertEquals("TypeError: The body's ArrayBuffer is detached", text(run(source, answering(EDGES))));
    }

    @Test
    public void test_the_size_cap_counts_bytes() {
        final var source = "const r = await fetch('https://x/');"
                + " try { await r.arrayBuffer(); return 'fetched'; } catch (e) { return e.message; }";
        final var result = engine.run(source, NetworkHostBindings.of(answering(new byte[5]), limits(4)));
        assertEquals("fetch response exceeds maximum size", text(result));
    }

    @Test
    public void test_cert_and_key_reach_the_request_together() {
        final var captured = new FetchRequest[1];
        final NetworkAccess capture = request -> {
            captured[0] = request;
            return new FetchResponse(200, "OK", Map.of(), "");
        };
        text(run("await fetch('https://x/', { cert: 'CERT', key: 'KEY' }); return 'ok';", capture));
        assertEquals("CERT", captured[0].tls().certPem());
        assertEquals("KEY", captured[0].tls().keyPem());
        assertNull(captured[0].tls().caPem());
    }

    @Test
    public void test_cert_and_key_options_are_validated() {
        final var source = "const attempt = (init) => fetch('https://x/', init).then(() => 'fetched',"
                + " e => e.name + ': ' + e.message);\n"
                + "return [await attempt({ cert: 'C' }), await attempt({ key: 'K' }),"
                + " await attempt({ cert: 'C', key: 1 })].join('|');";
        assertEquals(
                "TypeError: fetch: cert and key must be given together|TypeError: fetch: cert and key must be"
                        + " given together|TypeError: fetch: key must be a string",
                text(run(source, answering(EDGES))));
    }
}
