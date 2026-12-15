package org.ccg.mpp.client;

import java.util.List;
import java.util.TreeSet;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.internal.JsonParser;

final class PushIndexes {
    private static final String NOT_FIELD_NAMES = "must be a JSON array of field names";

    private PushIndexes() {
    }

    static JsonObject request(String project, MirrorItem item, String text) {
        final var fields = fieldsOf(item, text);
        return fields.isEmpty() ? null : Requests.createIndexes(project, item.collection(), fields);
    }

    private static List<String> fieldsOf(MirrorItem item, String text) {
        final JsonBaseElement parsed;
        try {
            parsed = JsonParser.parse(text, Globals.CLIENT_MAX_REPLY_DEPTH, Integer.MAX_VALUE);
        } catch (RuntimeException | StackOverflowError e) {
            throw PushDefinitions.invalid(item, "is not valid JSON (" + e.getMessage() + ")");
        }
        if (!parsed.isJsonArray()) {
            throw PushDefinitions.invalid(item, NOT_FIELD_NAMES);
        }
        final var fields = new TreeSet<String>();
        for (final var element : parsed.asJsonArray()) {
            if (!element.isJsonString() || element.asJsonString().getValue().isBlank()) {
                throw PushDefinitions.invalid(item, NOT_FIELD_NAMES);
            }
            fields.add(element.asJsonString().getValue());
        }
        return List.copyOf(fields);
    }
}
