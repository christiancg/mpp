package org.ccg.mpp.unit.ops.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import org.ccg.mpp.ops.live.LiveEventFormat;
import org.junit.jupiter.api.Test;

public class LiveEventFormatTest {
    private static String text(byte[] bytes) {
        return new String(bytes, StandardCharsets.UTF_8);
    }

    @Test
    public void test_a_message_event_has_no_event_line() {
        assertEquals("id: message.h1\ndata: [1]\n\n",
                text(LiveEventFormat.event("message", "h1", "[1]".getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    public void test_a_named_event_carries_its_name() {
        assertEquals("id: order.h2\nevent: order\ndata: []\n\n",
                text(LiveEventFormat.event("order", "h2", "[]".getBytes(StandardCharsets.UTF_8))));
        assertEquals("order.h2", LiveEventFormat.idOf("order", "h2"));
    }

    private static final String ESCAPED_NEWLINE = "\\" + "u000a";

    @Test
    public void test_end_quotes_its_name_and_reason() {
        assertEquals(
                "event: end\ndata: {\"name\":\"order\",\"reason\":\"a \\\"b\\\" \\\\ " + ESCAPED_NEWLINE + "\"}\n\n",
                text(LiveEventFormat.end("order", "a \"b\" \\ \n")));
    }

    @Test
    public void test_retry_and_keep_alive_framing() {
        assertEquals("retry: 3500\n\n", text(LiveEventFormat.retry(3500)));
        assertEquals(": keep-alive\n\n", text(LiveEventFormat.keepAlive()));
    }

    @Test
    public void test_encoded_results_never_break_a_data_line() {
        final var json = "[{\"s\":\"a\\nb\\rc\\u2028d\\u0000\"}]";
        final var event = text(LiveEventFormat.event("message", "h", json.getBytes(StandardCharsets.UTF_8)));
        final var data = event.substring(event.indexOf("data: "), event.length() - 2);

        assertFalse(data.contains("\n"), data);
        assertFalse(data.contains("\r"), data);
        assertTrue(event.endsWith("\n\n"));
    }
}
