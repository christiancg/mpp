package org.ccg.mpp.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

public class HttpResponseWriterTest {

    private static String written(HttpResponse response, boolean keepAlive) throws IOException {
        final var out = new ByteArrayOutputStream();
        HttpResponseWriter.write(out, response, keepAlive);
        return out.toString(StandardCharsets.UTF_8);
    }

    @Test
    public void test_writes_status_headers_length_and_body() throws IOException {
        final var response = new HttpResponse(201, Map.of("Location", "/shop/orders/o1"),
                "{}".getBytes(StandardCharsets.UTF_8), false);

        assertEquals(String.join("\r\n", "HTTP/1.1 201 Created", "Location: /shop/orders/o1", "Content-Length: 2",
                "Connection: keep-alive", "", "{}"), written(response, true));
    }

    @Test
    public void test_no_content_and_not_modified_carry_no_body_or_length() throws IOException {
        for (final var status : new int[]{204, 304, 101}) {
            final var text = written(
                    new HttpResponse(status, Map.of(), "ignored".getBytes(StandardCharsets.UTF_8), false), false);

            assertFalse(text.contains("Content-Length"), text);
            assertTrue(text.endsWith("Connection: close\r\n\r\n"), text);
        }
    }

    @Test
    public void test_unlisted_codes_use_their_class_phrase() {
        assertEquals("Not Found", HttpResponseWriter.reasonOf(404));
        assertEquals("Informational", HttpResponseWriter.reasonOf(199));
        assertEquals("Success", HttpResponseWriter.reasonOf(299));
        assertEquals("Redirection", HttpResponseWriter.reasonOf(399));
        assertEquals("Client Error", HttpResponseWriter.reasonOf(499));
        assertEquals("Server Error", HttpResponseWriter.reasonOf(599));
    }

    @Test
    public void test_an_error_reply_is_escaped_json() {
        final var response = HttpResponse.error(400, "bad \"quote\" \\ and\ncontrol");

        assertEquals("{\"error\":\"bad \\\"quote\\\" \\\\ andcontrol\"}",
                new String(response.body(), StandardCharsets.UTF_8));
        assertEquals(HttpResponse.JSON, response.header(HttpResponse.CONTENT_TYPE));
        assertFalse(response.closes());
    }

    @Test
    public void test_closing_and_with_header_return_copies() {
        final var response = HttpResponse.error(503, "busy");
        final var closing = response.closing();

        assertTrue(closing.closes());
        assertSame(closing, closing.closing());
        assertEquals("1", response.withHeader("Retry-After", "1").header("Retry-After"));
        assertFalse(response.headers().containsKey("Retry-After"));
    }

    private static HttpBody helloBody() {
        final var bytes = "hello".getBytes(StandardCharsets.UTF_8);
        return new HttpBody() {
            @Override
            public long length() {
                return bytes.length;
            }

            @Override
            public void writeTo(java.io.OutputStream out) throws IOException {
                out.write(bytes);
            }
        };
    }

    @Test
    public void test_a_streamed_body_writes_its_length_and_its_bytes() throws IOException {
        final var response = HttpResponse.streamed(200, Map.of("ETag", "\"7\""), helloBody()).withHeader("A", "b")
                .closing();
        assertEquals(String.join("\r\n", "HTTP/1.1 200 OK", "ETag: \"7\"", "A: b", "Content-Length: 5",
                "Connection: close", "", "hello"), written(response, false));
        assertEquals(5, response.contentLength());
    }

    @Test
    public void test_head_writes_the_headers_get_would_and_no_body() throws IOException {
        final var out = new ByteArrayOutputStream();
        HttpResponseWriter.write(out, HttpResponse.streamed(200, Map.of(), helloBody()), true, true);
        assertEquals(String.join("\r\n", "HTTP/1.1 200 OK", "Content-Length: 5", "Connection: keep-alive", ""),
                out.toString(StandardCharsets.UTF_8).stripTrailing() + "\r\n");
        final var plain = new ByteArrayOutputStream();
        HttpResponseWriter.write(plain, HttpResponse.error(404, "nope"), false, true);
        assertFalse(plain.toString(StandardCharsets.UTF_8).contains("nope"));
    }

    @Test
    public void test_a_not_modified_reply_has_no_length_and_no_body() throws IOException {
        final var text = written(new HttpResponse(304, Map.of("ETag", "\"1\""), null, false), true);
        assertFalse(text.contains("Content-Length"));
        assertTrue(text.endsWith("\r\n\r\n"));
    }

    @Test
    public void test_multi_value_header_writes_one_line_per_value() throws IOException {
        final var headers = new LinkedHashMap<String, List<String>>();
        headers.put("Set-Cookie", List.of("a=1; Path=/", "b=2; Path=/"));
        final var response = new HttpResponse(200, headers, null, false, null);

        assertEquals(String.join("\r\n", "HTTP/1.1 200 OK", "Set-Cookie: a=1; Path=/", "Set-Cookie: b=2; Path=/",
                "Content-Length: 0", "Connection: keep-alive", "", ""), written(response, true));
    }

    @Test
    public void test_single_value_constructor_unchanged_bytes() throws IOException {
        final var single = new HttpResponse(200, Map.of("X-A", "1"), "x".getBytes(StandardCharsets.UTF_8), false);
        final var listed = new HttpResponse(200, Map.of("X-A", List.of("1")), "x".getBytes(StandardCharsets.UTF_8),
                false, null);

        assertEquals(written(listed, false), written(single, false));
        assertEquals("1", single.header("x-a"));
    }
}
