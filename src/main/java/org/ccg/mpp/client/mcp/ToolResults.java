package org.ccg.mpp.client.mcp;

import java.util.Set;
import org.ccg.mpp.client.ReplyHeader;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;

public final class ToolResults {
    public static final int MAX_TEXT_CHARS = 100_000;
    public static final Set<String> EMPTY_RESULT_CODES = Set.of("404-2", "404-3", "404-5");

    private ToolResults() {
    }

    public static JsonObject fromReply(String rawReply) {
        final var header = ReplyHeader.of(rawReply);
        return text(truncated(rawReply), !header.isOk() && !isEmptyResult(header.errorCode()));
    }

    private static boolean isEmptyResult(String errorCode) {
        return errorCode != null && EMPTY_RESULT_CODES.contains(errorCode);
    }

    public static JsonObject failure(String message) {
        return text(message, true);
    }

    public static JsonObject success(String message) {
        return text(message, false);
    }

    static String truncated(String text) {
        if (text.length() <= MAX_TEXT_CHARS) {
            return text;
        }
        return text.substring(0, MAX_TEXT_CHARS) + "\n[reply truncated at " + MAX_TEXT_CHARS + " of " + text.length()
                + " characters; narrow the request: a LIMIT step, a MAP that keeps fewer fields, or a READ_FILE"
                + " length]";
    }

    private static JsonObject text(String text, boolean failed) {
        final var item = new JsonObject();
        item.add("type", new JsonString("text"));
        item.add("text", new JsonString(text));
        final var content = new JsonArray();
        content.add(item);
        final var result = new JsonObject();
        result.add("content", content);
        result.add("isError", JsonBoolean.of(failed));
        return result;
    }
}
