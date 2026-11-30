package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.ccg.mpp.data.MiddlewarePhase;
import org.ccg.mpp.http.HttpRequest;
import org.ccg.mpp.http.HttpRequestHead;
import org.ccg.mpp.http.HttpResponse;
import org.ccg.mpp.http.MediaTypes;
import org.ccg.mpp.ops.HttpSiteDispatcher;
import org.ccg.mpp.test.TestGlobals;
import org.junit.jupiter.api.Test;

public class BinaryBodyTest extends MiddlewareHttpFixture {
    private static final byte[] RAW = {0, (byte) 0xFF, 7, (byte) 0xC3};
    private static final String OCTETS = "Content-Type: application/octet-stream\r\n";

    private static HttpResponse upload(byte[] body) throws IOException {
        final var text = "POST " + BASE + "/blob HTTP/1.1\r\n" + OCTETS + "\r\n";
        final var head = HttpRequestHead.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.ISO_8859_1)),
                4096);
        return HttpSiteDispatcher.handle(new HttpRequest(head, "127.0.0.1", body.length, () -> body));
    }

    @Test
    public void test_an_entrypoint_echoes_raw_bytes() throws Exception {
        expose("echo", "POST", "/blob", "import args from \"args\";\nreturn args.body;");
        final var response = upload(RAW);

        assertEquals(200, response.status());
        assertArrayEquals(RAW, response.body());
        assertEquals(MediaTypes.OCTET_STREAM, response.headers().get(HttpResponse.CONTENT_TYPE));
    }

    @Test
    public void test_the_body_reaches_the_script_as_a_buffer() throws Exception {
        expose("inspect", "POST", "/blob", "import args from \"args\";\nreturn {isBuffer: Buffer.isBuffer(args.body),"
                + " length: args.body.length, second: args.body[1], hex: args.body.toString(\"hex\")};");
        final var reply = json(upload(RAW));

        assertTrue(reply.get("isBuffer").asJsonBoolean().getValue());
        assertEquals(4.0, reply.get("length").asJsonNumber().doubleValue());
        assertEquals(255.0, reply.get("second").asJsonNumber().doubleValue());
        assertEquals("00ff07c3", text(reply, "hex"));
    }

    @Test
    public void test_an_envelope_keeps_its_declared_content_type() throws Exception {
        expose("png", "GET", "/img", "return {status: 201, headers: {\"Content-Type\": \"image/png\"},"
                + " body: Buffer.from([137, 80, 78, 71])};");
        final var response = call("GET " + BASE + "/img");

        assertEquals(201, response.status());
        assertEquals("image/png", response.headers().get(HttpResponse.CONTENT_TYPE));
        assertArrayEquals(new byte[]{(byte) 137, 80, 78, 71}, response.body());
    }

    @Test
    public void test_db_save_of_a_buffer_still_stores_numbers() throws Exception {
        expose("store", "POST", "/blob",
                "import db from \"db\";\nimport args from \"args\";\n" + "db.save(db.name, \"" + TestGlobals.COLL
                        + "\", {_id: \"binary1\", data: args.body});\n" + "return db.findById(db.name, \""
                        + TestGlobals.COLL + "\", \"binary1\");");
        final var stored = json(upload(RAW)).get("data").asJsonArray();

        assertEquals(4, stored.size());
        assertEquals(255.0, stored.get(1).asJsonNumber().doubleValue());
    }

    @Test
    public void test_a_middleware_replaces_a_body_with_a_buffer() throws Exception {
        expose("echo", "POST", "/blob", "import args from \"args\";\nreturn args.body;");
        middleware("rewrite", MiddlewarePhase.INGRESS, 1,
                "next({body: Buffer.concat([args.body, Buffer.from([9])])});");
        middleware("sign", MiddlewarePhase.EGRESS, 1,
                "next({body: Buffer.concat([Buffer.from(\"ok:\"), args.response.body])});");
        final var response = upload(new byte[]{1, 2});

        assertArrayEquals(new byte[]{'o', 'k', ':', 1, 2, 9}, response.body());
        assertEquals(MediaTypes.OCTET_STREAM, response.headers().get(HttpResponse.CONTENT_TYPE));
    }
}
