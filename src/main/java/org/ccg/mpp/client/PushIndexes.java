package org.ccg.mpp.client;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.internal.JsonParser;

final class PushIndexes {
    private static final String FIELD_NAME = "fieldName";
    private static final String UNIQUE = "unique";
    private static final String NOT_INDEXES = "must be a JSON array of field names or {\"fieldName\", \"unique\"} objects";

    private PushIndexes() {
    }

    static List<JsonObject> requests(String project, MirrorItem item, String text) {
        final var plain = new TreeSet<String>();
        final var unique = new TreeSet<String>();
        for (final var element : elementsOf(item, text)) {
            if (element.isJsonObject()) {
                final var index = element.asJsonObject();
                (isUnique(item, index) ? unique : plain).add(nameIn(item, index.get(FIELD_NAME)));
            } else {
                plain.add(nameIn(item, element));
            }
        }
        return Requests.createIndexes(project, item.collection(), plain, unique);
    }

    private static List<JsonBaseElement> elementsOf(MirrorItem item, String text) {
        final JsonBaseElement parsed;
        try {
            parsed = JsonParser.parse(text, Globals.CLIENT_MAX_REPLY_DEPTH, Integer.MAX_VALUE);
        } catch (RuntimeException | StackOverflowError e) {
            throw PushDefinitions.invalid(item, "is not valid JSON (" + e.getMessage() + ")");
        }
        if (!parsed.isJsonArray()) {
            throw PushDefinitions.invalid(item, NOT_INDEXES);
        }
        return parsed.asJsonArray().asList();
    }

    private static boolean isUnique(MirrorItem item, JsonObject index) {
        PushDefinitions.requireKnown(item, index, Set.of(FIELD_NAME, UNIQUE));
        final var unique = index.get(UNIQUE);
        if (unique != null && !unique.isJsonBoolean()) {
            throw PushDefinitions.invalid(item, NOT_INDEXES);
        }
        return unique != null && unique.asJsonBoolean().getValue();
    }

    private static String nameIn(MirrorItem item, JsonBaseElement name) {
        if (name == null || !name.isJsonString() || name.asJsonString().getValue().isBlank()) {
            throw PushDefinitions.invalid(item, NOT_INDEXES);
        }
        return name.asJsonString().getValue();
    }
}
