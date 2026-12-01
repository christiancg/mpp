package org.ccg.mpp.unit.client.mcp;

import static org.ccg.mpp.unit.client.mcp.McpHarness.call;
import static org.ccg.mpp.unit.client.mcp.McpHarness.errorCode;
import static org.ccg.mpp.unit.client.mcp.McpHarness.isError;
import static org.ccg.mpp.unit.client.mcp.McpHarness.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import org.ccg.mpp.client.Connection;
import org.ccg.mpp.client.mcp.JsonRpc;
import org.ccg.mpp.client.mcp.McpError;
import org.ccg.mpp.client.mcp.McpToolCatalogue;
import org.ccg.mpp.client.mcp.WireToolCall;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.unit.client.support.FakeLineServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class WireToolCallTest {
    private static final EJson eJson = IocContainer.get(EJson.class);
    private static final McpToolCatalogue catalogue = McpToolCatalogue.load();
    private McpHarness mcp;

    @BeforeEach
    void setUp() throws IOException {
        mcp = new McpHarness();
    }

    @AfterEach
    void tearDown() throws IOException {
        mcp.close();
    }

    @Test
    public void test_request_is_arguments_plus_operation_type() {
        final var tool = catalogue.byName("find_by_id").orElseThrow();
        final var arguments = eJson.fromJson("{\"projectName\":\"shop\",\"collectionName\":\"orders\",\"_id\":\"o-1\"}",
                JsonObject.class);
        final var request = WireToolCall.requestFor(tool, arguments);
        assertEquals("FIND_BY_ID", Connection.stringOf(request, "type"));
        assertEquals(arguments, request.copyWithout("type"));
    }

    @Test
    public void test_type_argument_is_refused() {
        final var tool = catalogue.byName("list_projects").orElseThrow();
        final var refusal = assertThrows(McpError.class,
                () -> WireToolCall.requestFor(tool, eJson.fromJson("{\"type\":\"DROP_PROJECT\"}", JsonObject.class)));
        assertEquals(JsonRpc.INVALID_PARAMS, refusal.code());
        assertEquals(JsonRpc.INVALID_PARAMS, errorCode(mcp.single(call(1, "list_projects", "{\"type\":\"X\"}"))));
        assertFalse(mcp.server.types().contains("X"));
    }

    @Test
    public void test_ok_reply_is_relayed_as_is() {
        mcp.server.reply("CREATE_PROJECT", FakeLineServer.ok("CREATE_PROJECT"));
        final var reply = mcp.single(call(1, "create_project", "{\"projectName\":\"shop\"}"));
        assertFalse(isError(reply));
        assertEquals(FakeLineServer.ok("CREATE_PROJECT"), text(reply));
        final var sent = mcp.server.requests().stream()
                .filter(request -> "CREATE_PROJECT".equals(Connection.stringOf(request, "type"))).findFirst()
                .orElseThrow();
        assertEquals("shop", Connection.stringOf(sent, "projectName"));
    }

    @Test
    public void test_forbidden_reply_is_error_result_with_code() {
        mcp.server.reply("CREATE_USER", FakeLineServer.error("CREATE_USER", "FORBIDDEN", "403-1"));
        final var reply = mcp.single(call(1, "create_user", "{\"username\":\"bob\",\"password\":\"Secret-1234\"}"));
        assertTrue(isError(reply));
        assertTrue(text(reply).contains("403-1"));
        assertTrue(mcp.server.types().contains("CREATE_USER"));
    }

    @Test
    public void test_client_failure_becomes_error_result() {
        mcp.withArgs("--max-reply-bytes", "512");
        mcp.server.reply("AGGREGATE", FakeLineServer.ok("AGGREGATE", "\"results\":\"" + "x".repeat(2_000) + "\""));
        final var reply = mcp.single(call(1, "aggregate",
                "{\"projectName\":\"shop\",\"collectionName\":\"orders\",\"aggregationSteps\":[]}"));
        assertTrue(isError(reply));
        assertTrue(text(reply).contains("longer than 512 bytes"));
    }
}
