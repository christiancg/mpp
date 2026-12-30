package org.ccg.mpp.unit.client.mcp;

import static org.ccg.mpp.unit.client.mcp.McpHarness.call;
import static org.ccg.mpp.unit.client.mcp.McpHarness.errorCode;
import static org.ccg.mpp.unit.client.mcp.McpHarness.isError;
import static org.ccg.mpp.unit.client.mcp.McpHarness.request;
import static org.ccg.mpp.unit.client.mcp.McpHarness.result;
import static org.ccg.mpp.unit.client.mcp.McpHarness.text;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import org.ccg.mpp.client.mcp.JsonRpc;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.unit.client.support.FakeHttpListener;
import org.ccg.mpp.unit.client.support.FakeLineServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class HttpRequestToolTest {
    private McpHarness mcp;
    private FakeHttpListener http;

    @BeforeEach
    void setUp() throws IOException {
        mcp = new McpHarness();
        http = new FakeHttpListener();
        listenerAt(http.port());
    }

    @AfterEach
    void tearDown() throws IOException {
        http.close();
        mcp.close();
    }

    private void listenerAt(int port) {
        mcp.server.reply("SERVER_INFO", FakeLineServer.ok("SERVER_INFO",
                "\"server\":{\"state\":\"READY\",\"http\":{\"port\":" + port + ",\"tlsEnabled\":false}}"));
    }

    private String callHttp(String arguments) {
        final var reply = mcp.single(call(1, "http_request", arguments));
        assertFalse(isError(reply), text(reply));
        return text(reply);
    }

    private int refusalCode(String arguments) {
        return errorCode(mcp.single(call(1, "http_request", arguments)));
    }

    private static int indexOf(byte[] haystack, byte[] needle) {
        for (var i = 0; i + needle.length <= haystack.length; i++) {
            if (Arrays.equals(haystack, i, i + needle.length, needle, 0, needle.length)) {
                return i;
            }
        }
        return -1;
    }

    @Test
    public void test_a_get_reaches_the_reported_listener_and_shows_the_reply() {
        http.answer("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 14\r\n\r\n",
                "[{\"_id\":\"t1\"}]");

        final var transcript = callHttp("{\"path\":\"/todo/todos?done=true\"}");

        final var sent = http.lastRequest();
        assertTrue(sent.startsWith("GET /todo/todos?done=true HTTP/1.1\r\n"), sent);
        assertTrue(sent.contains("\r\nHost: 127.0.0.1:" + http.port() + "\r\n"), sent);
        assertTrue(sent.contains("\r\nConnection: close\r\n"), sent);
        assertFalse(sent.contains("Content-Length"), sent);
        assertTrue(
                transcript.startsWith("GET http://127.0.0.1:" + http.port() + "/todo/todos?done=true\nHTTP 200 OK\n"),
                transcript);
        assertTrue(transcript.contains("content-type: application/json\n"), transcript);
        assertTrue(transcript.endsWith("\n\n[{\"_id\":\"t1\"}]"), transcript);
    }

    @Test
    public void test_a_json_body_is_sent_as_application_json() {
        callHttp("{\"path\":\"/todo/todos\",\"method\":\"post\",\"body\":{\"title\":\"write\"}}");

        final var sent = http.lastRequest();
        assertTrue(sent.startsWith("POST /todo/todos HTTP/1.1\r\n"), sent);
        assertTrue(sent.contains("\r\nContent-Type: application/json\r\n"), sent);
        assertTrue(sent.contains("\r\nContent-Length: 17\r\n"), sent);
        assertTrue(sent.endsWith("\r\n\r\n{\"title\":\"write\"}"), sent);
    }

    @Test
    public void test_a_string_body_is_text_unless_a_content_type_is_given() {
        callHttp("{\"path\":\"/p/notes\",\"method\":\"PUT\",\"body\":\"héllo\"}");
        assertTrue(http.lastRequest().contains("\r\nContent-Type: text/plain; charset=utf-8\r\n"));

        callHttp("{\"path\":\"/p/notes\",\"method\":\"PUT\",\"body\":\"a=1\","
                + "\"headers\":{\"content-type\":\"application/x-www-form-urlencoded\"}}");
        final var sent = http.lastRequest();
        assertTrue(sent.contains("\r\ncontent-type: application/x-www-form-urlencoded\r\n"), sent);
        assertFalse(sent.contains("text/plain"), sent);
    }

    @Test
    public void test_a_host_header_replaces_the_default_one() {
        callHttp("{\"path\":\"/app.js\",\"headers\":{\"Host\":\"shop.example.com\",\"Accept\":\"*/*\"}}");

        final var sent = http.lastRequest();
        assertTrue(sent.contains("\r\nHost: shop.example.com\r\n"), sent);
        assertFalse(sent.contains("127.0.0.1"), sent);
        assertTrue(sent.contains("\r\nAccept: */*\r\n"), sent);
    }

    @Test
    public void test_a_base64_body_goes_out_byte_for_byte_and_a_binary_reply_comes_back_as_base64() {
        final var image = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0, (byte) 0xff};
        http.answer("HTTP/1.1 201 Created\r\nContent-Type: image/png\r\nContent-Length: 6\r\n\r\n", image);

        final var transcript = callHttp("{\"path\":\"/p/uploads/a.png\",\"method\":\"POST\",\"bodyBase64\":\""
                + Base64.getEncoder().encodeToString(image) + "\"}");

        final var sent = http.received().getLast();
        assertTrue(http.lastRequest().contains("\r\nContent-Type: application/octet-stream\r\n"));
        final var bodyStart = indexOf(sent, "\r\n\r\n".getBytes(StandardCharsets.UTF_8)) + 4;
        assertArrayEquals(image, Arrays.copyOfRange(sent, bodyStart, sent.length));
        assertTrue(transcript.contains("HTTP 201 Created\n"), transcript);
        assertTrue(transcript.endsWith("[6 bytes, base64]\n" + Base64.getEncoder().encodeToString(image)), transcript);
    }

    @Test
    public void test_an_error_status_is_a_result_not_a_tool_failure() {
        final var body = "{\"error\":\"Internal Server Error\",\"runId\":\"r1\"}";
        http.answer("HTTP/1.1 500 Internal Server Error\r\nContent-Type: application/json\r\nContent-Length: "
                + body.length() + "\r\n\r\n", body);

        final var transcript = callHttp("{\"path\":\"/p/broken\"}");

        assertTrue(transcript.contains("\nHTTP 500 Internal Server Error\n"), transcript);
        assertTrue(transcript.endsWith("\n\n" + body), transcript);

        http.answer("HTTP/1.1 204\r\n\r\n", "");
        assertTrue(callHttp("{\"path\":\"/p/x\",\"method\":\"DELETE\"}").endsWith("\nHTTP 204\n"));
    }

    @Test
    public void test_head_reads_no_body_and_a_reply_without_length_is_read_to_the_end() {
        http.answer("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: 1234\r\n\r\n", "");
        final var head = callHttp("{\"path\":\"/p/\",\"method\":\"HEAD\"}");
        assertTrue(http.lastRequest().startsWith("HEAD /p/ HTTP/1.1\r\n"));
        assertTrue(head.endsWith("content-length: 1234\n"), head);

        http.answer("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nX-Twice: a\r\nX-Twice: b\r\n\r\n", "until close");
        final var unbounded = callHttp("{\"path\":\"/p/stream\"}");
        assertTrue(unbounded.contains("x-twice: a, b\n"), unbounded);
        assertTrue(unbounded.endsWith("\n\nuntil close"), unbounded);
    }

    @Test
    public void test_an_untyped_reply_is_text_only_when_it_is_utf8() {
        http.answer("HTTP/1.1 200 OK\r\nContent-Length: 3\r\n\r\n", "abc");
        assertTrue(callHttp("{\"path\":\"/p/x\"}").endsWith("\n\nabc"));

        http.answer("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n", new byte[]{(byte) 0xc3, (byte) 0x28});
        assertTrue(callHttp("{\"path\":\"/p/x\"}").endsWith("[2 bytes, base64]\nwyg="));
    }

    @Test
    public void test_a_listener_that_is_off_is_a_tool_failure() {
        mcp.server.reply("SERVER_INFO", FakeLineServer.ok("SERVER_INFO", "\"server\":{\"state\":\"READY\"}"));

        final var reply = mcp.single(call(1, "http_request", "{\"path\":\"/p/x\"}"));

        assertTrue(isError(reply));
        assertTrue(text(reply).contains("httpPort=0"), text(reply));
        assertTrue(http.received().isEmpty());
    }

    @Test
    public void test_an_unreachable_or_broken_listener_is_a_tool_failure() throws IOException {
        http.answer("NOT HTTP\r\n\r\n", "");
        final var malformed = mcp.single(call(1, "http_request", "{\"path\":\"/p/x\"}"));
        assertTrue(isError(malformed));
        assertTrue(text(malformed).contains("GET http://127.0.0.1:" + http.port() + "/p/x failed"), text(malformed));

        http.answer("HTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\n", "short");
        assertTrue(text(mcp.single(call(1, "http_request", "{\"path\":\"/p/x\"}"))).contains("5 of 10 body bytes"));

        final int closedPort;
        try (var probe = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = probe.getLocalPort();
        }
        listenerAt(closedPort);
        assertTrue(isError(mcp.single(call(1, "http_request", "{\"path\":\"/p/x\"}"))));
    }

    private void assertFailsWith(String head, String expected) {
        http.answer(head, "");
        final var reply = mcp.single(call(1, "http_request", "{\"path\":\"/p/x\"}"));
        assertTrue(isError(reply), text(reply));
        assertTrue(text(reply).contains(expected), text(reply));
    }

    @Test
    public void test_a_malformed_reply_is_a_tool_failure() {
        assertFailsWith("HTTP/1.1 abc OK\r\n\r\n", "invalid status");
        assertFailsWith("HTTP/1.1 200 OK\r\nno colon here\r\n\r\n", "malformed header line");
        assertFailsWith("HTTP/1.1 200 OK\r\nContent-Length: ten\r\n\r\n", "invalid Content-Length: ten");
        assertFailsWith("HTTP/1.1 200 OK\r\nContent-Length: -1\r\n\r\n", "invalid Content-Length: -1");
        assertFailsWith("HTTP/1.1 200 OK\r\nContent-Length: 99999999999\r\n\r\n", "over 16777216 bytes");
        assertFailsWith("HTTP/1.1 200 OK\r\nX-Big: " + "a".repeat(70_000) + "\r\n\r\n", "over 65536 bytes");
        assertFailsWith("HTTP/1.1 200 OK\r\nX-Unfinished: 1\r\n", "closed before the response head ended");
    }

    @Test
    public void test_bad_arguments_are_refused_before_anything_is_sent() {
        assertEquals(JsonRpc.INVALID_PARAMS, refusalCode("{}"));
        assertEquals(JsonRpc.INVALID_PARAMS, refusalCode("{\"path\":\"http://evil.example/x\"}"));
        assertEquals(JsonRpc.INVALID_PARAMS, refusalCode("{\"path\":\"/p/a b\"}"));
        assertEquals(JsonRpc.INVALID_PARAMS, refusalCode("{\"path\":\"/p/x#frag\"}"));
        assertEquals(JsonRpc.INVALID_PARAMS, refusalCode("{\"path\":\"/p/x\",\"method\":\"TRACE\"}"));
        assertEquals(JsonRpc.INVALID_PARAMS, refusalCode("{\"path\":\"/p/x\",\"headers\":[]}"));
        assertEquals(JsonRpc.INVALID_PARAMS, refusalCode("{\"path\":\"/p/x\",\"headers\":{\"Content-Length\":\"9\"}}"));
        assertEquals(JsonRpc.INVALID_PARAMS, refusalCode("{\"path\":\"/p/x\",\"headers\":{\"bad name\":\"v\"}}"));
        assertEquals(JsonRpc.INVALID_PARAMS,
                refusalCode("{\"path\":\"/p/x\",\"headers\":{\"X-A\":\"a\\r\\nX-B: b\"}}"));
        assertEquals(JsonRpc.INVALID_PARAMS, refusalCode("{\"path\":\"/p/x\",\"headers\":{\"X-A\":1}}"));
        assertEquals(JsonRpc.INVALID_PARAMS, refusalCode("{\"path\":\"/p/x\",\"body\":\"a\",\"bodyBase64\":\"YQ==\"}"));
        assertEquals(JsonRpc.INVALID_PARAMS, refusalCode("{\"path\":\"/p/x\",\"bodyBase64\":\"not base64!\"}"));
        assertEquals(JsonRpc.INVALID_PARAMS, refusalCode("{\"path\":\"/p/x\",\"method\":\"HEAD\",\"body\":\"a\"}"));
        assertTrue(http.received().isEmpty());
    }

    @Test
    public void test_null_optionals_are_the_defaults() {
        callHttp("{\"path\":\"/p/x\",\"method\":null,\"headers\":null,\"body\":null,\"bodyBase64\":null}");

        assertTrue(http.lastRequest().startsWith("GET /p/x HTTP/1.1\r\n"));
    }

    @Test
    public void test_every_user_sees_the_tool() {
        final var tools = result(mcp.single(request(1, "tools/list", null))).get("tools").asJsonArray();
        var listed = false;
        for (final JsonBaseElement tool : tools) {
            listed |= "http_request".equals(tool.asJsonObject().get("name").asJsonString().getValue());
        }
        assertTrue(listed);
    }
}
