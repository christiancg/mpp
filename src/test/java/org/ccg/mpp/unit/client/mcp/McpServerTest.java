package org.ccg.mpp.unit.client.mcp;

import static org.ccg.mpp.unit.client.mcp.McpHarness.call;
import static org.ccg.mpp.unit.client.mcp.McpHarness.errorCode;
import static org.ccg.mpp.unit.client.mcp.McpHarness.request;
import static org.ccg.mpp.unit.client.mcp.McpHarness.result;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import org.ccg.mpp.client.ClientException;
import org.ccg.mpp.client.mcp.JsonRpc;
import org.ccg.mpp.client.mcp.McpTool;
import org.ccg.mpp.client.mcp.McpToolCatalogue;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class McpServerTest {
    private McpHarness mcp;

    @BeforeEach
    void setUp() throws IOException {
        mcp = new McpHarness();
    }

    @AfterEach
    void tearDown() throws IOException {
        mcp.close();
    }

    private static String initialize(String version) {
        return request(1, "initialize", "{\"protocolVersion\":\"" + version + "\",\"capabilities\":{}}");
    }

    private static int toolCount(JsonBaseElement reply) {
        return result(reply.asJsonObject()).get("tools").asJsonArray().size();
    }

    @Test
    public void test_initialize_echoes_a_supported_version() {
        final var reply = result(mcp.single(initialize("2025-06-18")));
        assertEquals("2025-06-18", reply.get("protocolVersion").asJsonString().getValue());
        final var serverInfo = reply.get("serverInfo").asJsonObject();
        assertEquals("mpp", serverInfo.get("name").asJsonString().getValue());
        assertEquals("dev", serverInfo.get("version").asJsonString().getValue());
        assertTrue(reply.get("capabilities").asJsonObject().has("tools"));
        assertTrue(reply.get("capabilities").asJsonObject().has("resources"));
        assertTrue(reply.get("instructions").asJsonString().getValue().contains("'alice'"));
        assertTrue(reply.get("instructions").asJsonString().getValue().contains("server_info's http field"));
    }

    @Test
    public void test_initialize_answers_the_newest_for_an_unknown_version() {
        final var reply = result(mcp.single(initialize("2099-01-01")));
        assertEquals("2025-11-25", reply.get("protocolVersion").asJsonString().getValue());
        assertEquals("2025-11-25",
                result(mcp.single(request(1, "initialize", null))).get("protocolVersion").asJsonString().getValue());
    }

    @Test
    public void test_notifications_get_no_reply() {
        final var replies = mcp.run("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}",
                "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\",\"params\":{\"requestId\":1}}",
                "{\"jsonrpc\":\"2.0\"}", "", request(9, "ping", null));
        assertEquals(1, replies.size());
        assertEquals(9, replies.getFirst().get("id").asJsonNumber().getValue().intValue());
    }

    @Test
    public void test_ping_answers_empty_object() {
        assertTrue(result(mcp.single(request(1, "ping", null))).isEmpty());
    }

    @Test
    public void test_unknown_method_is_method_not_found() {
        assertEquals(JsonRpc.METHOD_NOT_FOUND, errorCode(mcp.single(request(1, "prompts/list", null))));
    }

    @Test
    public void test_batch_line_is_invalid_request() {
        assertEquals(JsonRpc.INVALID_REQUEST, errorCode(mcp.single("[" + request(1, "ping", null) + "]")));
    }

    @Test
    public void test_unparsable_line_is_parse_error() {
        final var reply = mcp.single("{not json");
        assertEquals(JsonRpc.PARSE_ERROR, errorCode(reply));
        assertTrue(reply.get("id").isJsonNull());
    }

    @Test
    public void test_request_without_method_is_invalid_request() {
        assertEquals(JsonRpc.INVALID_REQUEST, errorCode(mcp.single("{\"jsonrpc\":\"2.0\",\"id\":4}")));
    }

    @Test
    public void test_non_object_params_is_invalid_params() {
        assertEquals(JsonRpc.INVALID_PARAMS,
                errorCode(mcp.single("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\",\"params\":[1]}")));
    }

    @Test
    public void test_oversized_line_is_drained_and_refused() {
        final var replies = mcp.withArgs("--max-reply-bytes", "4096").run("{\"pad\":\"" + "x".repeat(10_000) + "\"}",
                request(2, "ping", null));
        assertEquals(2, replies.size());
        assertEquals(JsonRpc.INVALID_REQUEST, errorCode(replies.get(0)));
        assertTrue(result(replies.get(1)).isEmpty());
    }

    @Test
    public void test_ids_are_echoed_as_sent() {
        final var replies = mcp.run(request("abc", "ping", null), request(7, "ping", null));
        assertEquals("abc", replies.get(0).get("id").asJsonString().getValue());
        assertEquals(7, replies.get(1).get("id").asJsonNumber().getValue().intValue());
    }

    @Test
    public void test_tools_list_hides_admin_only_for_non_admin() {
        final var visible = toolCount(mcp.single(request(1, "tools/list", null)));
        final var adminOnly = (int) McpToolCatalogue.load().tools().stream().filter(McpTool::adminOnly).count();
        assertEquals(McpToolCatalogue.load().tools().size() - adminOnly, visible);
    }

    @Test
    public void test_tools_list_shows_all_for_admin() {
        mcp.asAdmin();
        assertEquals(McpToolCatalogue.load().tools().size(), toolCount(mcp.single(request(1, "tools/list", null))));
    }

    @Test
    public void test_tool_listing_carries_its_reference() {
        mcp.asAdmin();
        final var tools = result(mcp.single(request(1, "tools/list", null))).get("tools").asJsonArray();
        final var descriptions = new ArrayList<String>();
        for (final var tool : tools) {
            descriptions.add(tool.asJsonObject().get("description").asJsonString().getValue());
        }
        assertTrue(descriptions.stream().anyMatch(text -> text.contains("mpp://protocol/save_entrypoint")));
    }

    @Test
    public void test_unknown_tool_is_invalid_params() {
        assertEquals(JsonRpc.INVALID_PARAMS, errorCode(mcp.single(call(1, "no_such_tool", "{}"))));
    }

    @Test
    public void test_non_object_arguments_is_invalid_params() {
        assertEquals(JsonRpc.INVALID_PARAMS, errorCode(mcp.single(call(1, "list_projects", "[1]"))));
    }

    @Test
    public void test_missing_arguments_are_an_empty_object() {
        final var reply = mcp.single(request(1, "tools/call", "{\"name\":\"list_projects\"}"));
        assertFalse(McpHarness.isError(reply));
        assertTrue(mcp.server.types().contains("LIST_PROJECTS"));
    }

    @Test
    public void test_eof_closes_connection_and_exits_zero() {
        mcp.run(request(1, "ping", null));
        assertEquals(ClientException.OK, mcp.exitCode());
        assertEquals("CLOSE_CONNECTION", mcp.server.types().getLast());
    }

    @Test
    public void test_stdout_carries_only_json_rpc_lines() {
        final var replies = mcp.run(initialize("2025-06-18"), request(2, "tools/list", null),
                call(3, "list_projects", "{}"), "{bad", request(4, "resources/list", null));
        assertEquals(5, replies.size());
        for (final var reply : replies) {
            assertEquals("2.0", reply.get("jsonrpc").asJsonString().getValue());
        }
        assertEquals(5, mcp.stdout().split("\n").length);
    }

    @Test
    public void test_resources_list_and_read() {
        final var listed = result(mcp.single(request(1, "resources/list", null))).get("resources").asJsonArray();
        assertTrue(listed.size() > 100);
        final var read = result(
                mcp.single(request(2, "resources/read", "{\"uri\":\"mpp://protocol/save_entrypoint\"}")));
        final var content = read.get("contents").asJsonArray().get(0).asJsonObject();
        assertEquals("text/markdown", content.get("mimeType").asJsonString().getValue());
        assertTrue(content.get("text").asJsonString().getValue().startsWith("### `SAVE_ENTRYPOINT`"));
    }

    @Test
    public void test_unknown_resource_is_resource_not_found() {
        assertEquals(JsonRpc.RESOURCE_NOT_FOUND,
                errorCode(mcp.single(request(1, "resources/read", "{\"uri\":\"mpp://protocol/nope\"}"))));
        assertEquals(JsonRpc.INVALID_PARAMS, errorCode(mcp.single(request(1, "resources/read", "{}"))));
    }
}
