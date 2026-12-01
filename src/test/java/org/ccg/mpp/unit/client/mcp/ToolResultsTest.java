package org.ccg.mpp.unit.client.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.client.mcp.ToolResults;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.unit.client.support.FakeLineServer;
import org.junit.jupiter.api.Test;

public class ToolResultsTest {
    private static String text(JsonObject result) {
        return result.get("content").asJsonArray().get(0).asJsonObject().get("text").asJsonString().getValue();
    }

    private static boolean isError(JsonObject result) {
        return result.get("isError").asJsonBoolean().getValue();
    }

    @Test
    public void test_ok_reply_is_not_error() {
        final var result = ToolResults.fromReply(FakeLineServer.ok("SAVE"));
        assertFalse(isError(result));
        assertEquals("text",
                result.get("content").asJsonArray().get(0).asJsonObject().get("type").asJsonString().getValue());
    }

    @Test
    public void test_error_reply_is_error() {
        assertTrue(isError(ToolResults.fromReply(FakeLineServer.error("SAVE", "FORBIDDEN", "403-1"))));
        assertTrue(isError(ToolResults.fromReply("not json")));
    }

    @Test
    public void test_empty_result_codes_are_not_errors() {
        for (final var code : ToolResults.EMPTY_RESULT_CODES) {
            assertFalse(isError(ToolResults.fromReply(FakeLineServer.error("AGGREGATE", "NOT_FOUND", code))), code);
        }
        assertTrue(isError(ToolResults.fromReply(FakeLineServer.error("GET_SCHEMA", "NOT_FOUND", "404-4"))));
    }

    @Test
    public void test_long_reply_is_truncated_with_note() {
        final var reply = FakeLineServer.ok("AGGREGATE",
                "\"results\":\"" + "x".repeat(ToolResults.MAX_TEXT_CHARS) + "\"");
        final var text = text(ToolResults.fromReply(reply));
        assertTrue(text.startsWith(reply.substring(0, ToolResults.MAX_TEXT_CHARS)));
        assertTrue(text.contains("truncated at " + ToolResults.MAX_TEXT_CHARS + " of " + reply.length()));
        assertTrue(text.contains("LIMIT"));
    }

    @Test
    public void test_reply_at_exact_limit_is_untouched() {
        final var prefix = "{\"status\":\"OK\",\"pad\":\"";
        final var reply = prefix + "y".repeat(ToolResults.MAX_TEXT_CHARS - prefix.length() - 2) + "\"}";
        assertEquals(ToolResults.MAX_TEXT_CHARS, reply.length());
        assertEquals(reply, text(ToolResults.fromReply(reply)));
    }

    @Test
    public void test_failure_and_success_messages() {
        assertTrue(isError(ToolResults.failure("nope")));
        assertEquals("nope", text(ToolResults.failure("nope")));
        assertFalse(isError(ToolResults.success("done")));
    }
}
