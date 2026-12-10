package org.ccg.mpp.unit.simplejs.host;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.simplejs.host.ScriptResult;

public final class TestReports {
    private TestReports() {
    }

    public static JsonObject report(ScriptResult result) {
        assertFalse(result.isError(), () -> result.getErrorName() + ": " + result.getErrorMessage());
        return result.getValue().asJsonObject();
    }

    public static List<JsonObject> entries(ScriptResult result) {
        final var entries = new ArrayList<JsonObject>();
        for (final JsonBaseElement entry : report(result).get("tests").asJsonArray()) {
            entries.add(entry.asJsonObject());
        }
        return entries;
    }

    public static JsonObject entry(ScriptResult result, String name) {
        for (final var entry : entries(result)) {
            if (name.equals(text(entry, "name"))) {
                return entry;
            }
        }
        return fail("no test named " + name + " in " + entries(result).size() + " entries");
    }

    public static String status(ScriptResult result, String name) {
        return text(entry(result, name), "status");
    }

    public static String errorMessage(ScriptResult result, String name) {
        return text(entry(result, name).get("error").asJsonObject(), "message");
    }

    public static double number(JsonObject object, String key) {
        return object.get(key).asJsonNumber().getValue().doubleValue();
    }

    public static String requiredText(JsonObject object, String key) {
        final var value = text(object, key);
        assertNotNull(value, key);
        return value;
    }

    public static String text(JsonObject object, String key) {
        final var value = object.get(key);
        return value == null ? null : value.asJsonString().getValue();
    }

    public static void assertAllPassed(ScriptResult result) {
        final var failures = new StringBuilder();
        for (final var entry : entries(result)) {
            if (!"passed".equals(text(entry, "status"))) {
                final var error = entry.get("error");
                failures.append(text(entry, "name")).append(": ").append(text(entry, "status")).append(' ')
                        .append(error == null ? "" : text(error.asJsonObject(), "message")).append('\n');
            }
        }
        if (!failures.isEmpty()) {
            fail(failures.toString());
        }
    }
}
