package org.ccg.mpp.unit.ops.entrypoint;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonBytes;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.http.HttpBody;
import org.ccg.mpp.http.HttpResponse;
import org.ccg.mpp.http.MediaTypes;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.entrypoint.InvalidEnvelopeException;
import org.ccg.mpp.ops.entrypoint.ReplyEnvelope;
import org.junit.jupiter.api.Test;

public class ReplyEnvelopeTest {
    private final EJson eJson = IocContainer.get(EJson.class);

    private JsonObject json(String text) {
        return eJson.fromJson(text, JsonObject.class);
    }

    private static String body(HttpResponse response) {
        return new String(response.body(), StandardCharsets.UTF_8);
    }

    private void assertRefused(ReplyEnvelope envelope, String changes) {
        assertThrows(InvalidEnvelopeException.class, () -> assertNotNull(envelope.withChanges(json(changes))));
    }

    private ReplyEnvelope target() throws InvalidEnvelopeException {
        return ReplyEnvelope.of(200, json("{\"Content-Type\":\"application/json\",\"X-Trace\":\"t1\"}"),
                json("{\"_id\":\"o1\"}"));
    }

    @Test
    public void test_with_changes_merges_headers_case_insensitively() throws Exception {
        final var changed = target().withChanges(json("{\"headers\":{\"x-trace\":\"t2\",\"X-New\":\"n\"}}"));

        assertEquals(
                Map.of("Content-Type", List.of("application/json"), "x-trace", List.of("t2"), "X-New", List.of("n")),
                changed.headers());
    }

    @Test
    public void test_a_null_header_removes_it() throws Exception {
        final var changed = target().withChanges(json("{\"headers\":{\"X-TRACE\":null}}"));

        assertEquals(Map.of("Content-Type", List.of("application/json")), changed.headers());
    }

    @Test
    public void test_body_and_status_are_replaced() throws Exception {
        final var changed = target().withChanges(json("{\"status\":202,\"body\":\"done\"}"));

        assertEquals(202, changed.status());
        assertEquals("done", changed.body().asJsonString().getValue());
        assertEquals(target().headers(), changed.headers());
    }

    @Test
    public void test_no_changes_keep_the_envelope() throws Exception {
        final var original = target();

        assertEquals(original, original.withChanges(new JsonObject()));
        assertEquals(original, original.withChanges(json("{\"headers\":null}")));
    }

    @Test
    public void test_server_owned_headers_are_dropped() throws Exception {
        final var changed = target()
                .withChanges(json("{\"headers\":{\"Content-Length\":\"1\",\"connection\":\"close\"}}"));

        assertFalse(changed.headers().containsKey("Content-Length"));
        assertFalse(changed.headers().containsKey("connection"));
    }

    @Test
    public void test_a_non_token_name_or_control_value_is_refused() throws Exception {
        final var original = target();

        assertRefused(original, "{\"headers\":{\"a b\":\"x\"}}");
        assertRefused(original, "{\"headers\":{\"X-A\":\"a\\r\\nb\"}}");
        assertRefused(original, "{\"headers\":\"x\"}");
        assertThrows(InvalidEnvelopeException.class,
                () -> assertNotNull(ReplyEnvelope.of(200, json("{\"X-A\":null}"), null)));
    }

    @Test
    public void test_to_args_shapes_status_headers_and_body() throws Exception {
        final var args = target().toArgs();

        assertEquals(200.0, args.get("status").asJsonNumber().doubleValue());
        assertEquals("t1", args.get("headers").asJsonObject().get("x-trace").asJsonString().getValue());
        assertEquals("o1", args.get("body").asJsonObject().get("_id").asJsonString().getValue());
    }

    @Test
    public void test_a_failure_carries_its_run_id() {
        final var response = ReplyEnvelope.failure("run-9").toHttpResponse();

        assertEquals(500, response.status());
        assertEquals("{\"error\":\"Internal Server Error\",\"runId\":\"run-9\"}", body(response));
        assertEquals(HttpResponse.JSON, response.header(HttpResponse.CONTENT_TYPE));
    }

    @Test
    public void test_a_failure_without_a_run_id_omits_it() {
        assertEquals("{\"error\":\"Internal Server Error\"}", body(ReplyEnvelope.failure(null).toHttpResponse()));
    }

    @Test
    public void test_a_changed_body_picks_its_content_type() throws Exception {
        final var asText = ReplyEnvelope.of(200, null, json("{\"a\":1}")).withChanges(json("{\"body\":\"plain\"}"))
                .toHttpResponse();

        assertEquals(HttpResponse.PLAIN_TEXT, asText.header(HttpResponse.CONTENT_TYPE));
        assertEquals("plain", body(asText));
        assertEquals(0, ReplyEnvelope.of(200, null, new JsonString("x")).withChanges(json("{\"body\":null}"))
                .toHttpResponse().body().length);
    }

    @Test
    public void test_a_bytes_body_is_written_raw_as_octet_stream() throws Exception {
        final var raw = new byte[]{0, (byte) 0xFF, 7};
        final var response = ReplyEnvelope.of(201, null, new JsonBytes(raw)).toHttpResponse();

        assertEquals(201, response.status());
        assertArrayEquals(raw, response.body());
        assertEquals(MediaTypes.OCTET_STREAM, response.header(HttpResponse.CONTENT_TYPE));
        final var typed = ReplyEnvelope.of(200, json("{\"Content-Type\":\"image/png\"}"), new JsonBytes(raw))
                .toHttpResponse();
        assertEquals("image/png", typed.header(HttpResponse.CONTENT_TYPE));
    }

    @Test
    public void test_array_header_keeps_every_value_in_order() throws Exception {
        final var envelope = ReplyEnvelope.of(200, json("{\"Set-Cookie\":[\"a=1\",\"b=2\"]}"), null);

        assertEquals(List.of("a=1", "b=2"), envelope.headers().get("Set-Cookie"));
        assertEquals(List.of("a=1", "b=2"), envelope.toHttpResponse().headers().get("Set-Cookie"));
    }

    @Test
    public void test_array_of_numbers_and_booleans_is_accepted() throws Exception {
        final var envelope = ReplyEnvelope.of(200, json("{\"X-Mixed\":[1,true,\"s\"]}"), null);

        assertEquals(List.of("1", "true", "s"), envelope.headers().get("X-Mixed"));
    }

    @Test
    public void test_empty_array_is_invalid() {
        assertThrows(InvalidEnvelopeException.class,
                () -> assertNotNull(ReplyEnvelope.of(200, json("{\"X-A\":[]}"), null)));
    }

    @Test
    public void test_array_with_object_item_is_invalid() {
        assertThrows(InvalidEnvelopeException.class,
                () -> assertNotNull(ReplyEnvelope.of(200, json("{\"X-A\":[\"ok\",{\"a\":1}]}"), null)));
    }

    @Test
    public void test_array_item_with_control_character_is_invalid() {
        assertThrows(InvalidEnvelopeException.class,
                () -> assertNotNull(ReplyEnvelope.of(200, json("{\"X-A\":[\"ok\",\"a\\r\\nb\"]}"), null)));
    }

    @Test
    public void test_later_scalar_replaces_earlier_array_case_insensitively() throws Exception {
        final var envelope = ReplyEnvelope.of(200, json("{\"Set-Cookie\":[\"a=1\",\"b=2\"]}"), null)
                .withChanges(json("{\"headers\":{\"set-cookie\":\"c=3\"}}"));

        assertEquals(Map.of("set-cookie", List.of("c=3")), envelope.headers());
    }

    @Test
    public void test_to_args_single_value_is_string_several_are_array() throws Exception {
        final var headers = ReplyEnvelope.of(200, json("{\"Set-Cookie\":[\"a=1\",\"b=2\"],\"X-One\":[\"1\"]}"), null)
                .toArgs().get("headers").asJsonObject();

        assertEquals(2, headers.get("set-cookie").asJsonArray().size());
        assertEquals("1", headers.get("x-one").asJsonString().getValue());
    }

    @Test
    public void test_server_owned_header_array_is_dropped() throws Exception {
        final var envelope = ReplyEnvelope.of(200, json("{\"Connection\":[\"close\",\"x\"]}"), null);

        assertTrue(envelope.headers().isEmpty());
    }

    private static HttpResponse servedFile(HttpBody stream) {
        final var headers = new LinkedHashMap<String, String>();
        headers.put(HttpResponse.CONTENT_TYPE, "text/html");
        headers.put("ETag", "\"v1\"");
        headers.put("Last-Modified", "Mon, 14 Dec 2026 10:00:00 GMT");
        headers.put("Accept-Ranges", "bytes");
        headers.put("Content-Range", "bytes 0-3/10");
        headers.put("Content-Encoding", "br");
        headers.put("Cache-Control", "no-cache");
        return HttpResponse.streamed(206, headers, stream);
    }

    private static HttpBody fourBytes() {
        return new HttpBody() {
            @Override
            public long length() {
                return 4;
            }

            @Override
            public void writeTo(OutputStream out) {
            }
        };
    }

    @Test
    public void test_served_keeps_the_stream_and_args_body_is_null() {
        final var stream = fourBytes();
        final var envelope = ReplyEnvelope.served(servedFile(stream));

        assertSame(stream, envelope.stream());
        assertTrue(envelope.toArgs().get("body").isJsonNull());
        assertEquals("text/html",
                envelope.toArgs().get("headers").asJsonObject().get("content-type").asJsonString().getValue());
        final var response = envelope.toHttpResponse();
        assertSame(stream, response.stream());
        assertEquals(206, response.status());
        assertEquals("\"v1\"", response.header("ETag"));
    }

    @Test
    public void test_served_decodes_a_json_error_body() {
        final var envelope = ReplyEnvelope.served(HttpResponse.error(404, "No entrypoint serves this path"));

        assertNull(envelope.stream());
        assertEquals("No entrypoint serves this path",
                envelope.body().asJsonObject().get("error").asJsonString().getValue());
        assertFalse(envelope.headers().containsKey(HttpResponse.CONTENT_TYPE));
        final var response = envelope.toHttpResponse();
        assertEquals(HttpResponse.JSON, response.header(HttpResponse.CONTENT_TYPE));
        assertEquals("{\"error\":\"No entrypoint serves this path\"}", body(response));
    }

    @Test
    public void test_body_change_drops_the_stream_and_representation_headers() throws Exception {
        final var changed = ReplyEnvelope.served(servedFile(fourBytes()))
                .withChanges(json("{\"status\":200,\"body\":\"replaced\"}"));

        assertNull(changed.stream());
        assertEquals(Map.of("Cache-Control", List.of("no-cache")), changed.headers());
        final var response = changed.toHttpResponse();
        assertEquals(HttpResponse.PLAIN_TEXT, response.header(HttpResponse.CONTENT_TYPE));
        assertEquals("replaced", body(response));
    }

    @Test
    public void test_status_and_header_changes_keep_the_stream() throws Exception {
        final var stream = fourBytes();
        final var changed = ReplyEnvelope.served(servedFile(stream))
                .withChanges(json("{\"status\":200,\"headers\":{\"X-Guard\":\"ok\"}}"));

        assertSame(stream, changed.stream());
        assertEquals("\"v1\"", changed.toHttpResponse().header("ETag"));
        assertEquals("ok", changed.toHttpResponse().header("X-Guard"));
        assertEquals(200, changed.status());
    }

    @Test
    public void test_a_long_header_name_is_quoted_cut_short() {
        final var longName = "x".repeat(100_000);
        final var invalid = assertThrows(InvalidEnvelopeException.class,
                () -> assertNotNull(ReplyEnvelope.of(200, json("{\"" + longName + "\":[]}"), null)));
        final var notToken = assertThrows(InvalidEnvelopeException.class,
                () -> assertNotNull(ReplyEnvelope.of(200, json("{\"" + longName + " \":\"v\"}"), null)));

        assertTrue(invalid.getMessage().length() < 200, invalid.getMessage().length() + " chars");
        assertTrue(invalid.getMessage().contains("x".repeat(64) + "…"), invalid.getMessage());
        assertTrue(notToken.getMessage().length() < 200, notToken.getMessage().length() + " chars");
        final var shortName = assertThrows(InvalidEnvelopeException.class,
                () -> assertNotNull(ReplyEnvelope.of(200, json("{\"x-short\":[]}"), null)));
        assertEquals("the header 'x-short' is an empty array", shortName.getMessage());
    }
}
