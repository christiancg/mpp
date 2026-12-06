package org.ccg.mpp.unit.simplejs.builtins;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

public class FetchFormBodyTest {
    private final SimpleJs engine = new SimpleJs();
    private final List<FetchRequest> requests = new ArrayList<>();
    private final NetworkAccess capture = request -> {
        requests.add(request);
        return new FetchResponse(200, "OK", Map.of("Content-Type", "Image/PNG"), "png-bytes");
    };

    private ScriptResult run(String source) {
        return engine.run(source,
                NetworkHostBindings.of(capture, new ResourceLimits(-1, 5000, -1, false, true, List.of("*"), -1, -1)));
    }

    private static String body(FetchRequest request) {
        return new String(request.body(), StandardCharsets.UTF_8);
    }

    @Test
    public void test_url_search_params_bodies_are_form_urlencoded() {
        assertFalse(
                run("await fetch('https://x/', { method: 'POST', body: new URLSearchParams({ a: '1 2', b: 'é' }) });"
                        + " return 'ok';").isError());
        assertEquals("a=1+2&b=%C3%A9", body(requests.getFirst()));
        assertEquals("application/x-www-form-urlencoded;charset=UTF-8",
                requests.getFirst().headers().get("content-type"));
    }

    @Test
    public void test_blob_bodies_send_their_bytes_and_type_unless_a_content_type_is_given() {
        assertFalse(
                run("""
                        await fetch('https://x/', { method: 'PUT', body: new Blob(['{"a":1}'], { type: 'application/json' }) });
                        await fetch('https://x/', { method: 'PUT', body: new Blob(['raw']), headers: { 'Content-Type': 'text/csv' } });
                        await fetch('https://x/', { method: 'PUT', body: new Blob(['untyped']) });
                        return 'ok';""")
                        .isError());
        assertEquals("{\"a\":1}", body(requests.get(0)));
        assertEquals("application/json", requests.get(0).headers().get("content-type"));
        assertEquals("text/csv", requests.get(1).headers().get("content-type"));
        assertFalse(requests.get(1).headers().containsKey("Content-Type"));
        assertFalse(requests.get(2).headers().containsKey("content-type"));
    }

    @Test
    public void test_form_data_bodies_are_multipart_with_a_boundary() {
        assertFalse(run("""
                const form = new FormData();
                form.append("title", "line1\\nline2");
                form.append("upload", new Blob([new Uint8Array([0, 255])], { type: "image/png" }), "a\\"b.png");
                form.append("plain", new Blob(["x"]));
                await fetch('https://x/', { method: 'POST', body: form });
                return 'ok';""").isError());
        final var contentType = requests.getFirst().headers().get("content-type");
        assertTrue(contentType.startsWith("multipart/form-data; boundary=----MPPFormBoundary"), contentType);
        final var boundary = contentType.substring(contentType.indexOf("boundary=") + 9);
        final var text = new String(requests.getFirst().body(), StandardCharsets.ISO_8859_1);
        assertEquals("--" + boundary + "\r\nContent-Disposition: form-data; name=\"title\"\r\n\r\nline1\r\nline2\r\n--"
                + boundary + "\r\nContent-Disposition: form-data; name=\"upload\"; filename=\"a%22b.png\"\r\n"
                + "Content-Type: image/png\r\n\r\n\u0000ÿ\r\n--" + boundary
                + "\r\nContent-Disposition: form-data; name=\"plain\"; filename=\"blob\"\r\n"
                + "Content-Type: application/octet-stream\r\n\r\nx\r\n--" + boundary + "--\r\n", text);
    }

    @Test
    public void test_a_response_reads_as_a_blob_typed_by_its_content_type() {
        final var result = run("const blob = await (await fetch('https://x/')).blob();"
                + " return [blob.type, blob.size, await blob.text(), blob instanceof Blob].join('|');");
        assertEquals("image/png|9|png-bytes|true", result.getValue().asJsonString().getValue());
    }
}
