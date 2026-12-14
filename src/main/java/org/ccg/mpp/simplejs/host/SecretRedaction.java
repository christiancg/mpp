package org.ccg.mpp.simplejs.host;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.ccg.mpp.ejson.elements.JsonBaseElement;

public final class SecretRedaction {
    public static final int MIN_LENGTH = 4;
    private static final Comparator<Masked> LONGEST_FIRST = Comparator
            .comparingInt((Masked masked) -> masked.value().length()).reversed();

    private volatile List<Masked> masked;

    private record Masked(String value, String replacement) {
    }

    public void record(String name, JsonBaseElement value) {
        final var found = new ArrayList<String>();
        collectStrings(value, found);
        for (final var text : found) {
            record(name, text);
        }
    }

    public synchronized void record(String name, String value) {
        if (value == null || value.length() < MIN_LENGTH) {
            return;
        }
        final var current = masked;
        if (current != null && current.stream().anyMatch(entry -> entry.value().equals(value))) {
            return;
        }
        final var next = current == null ? new ArrayList<Masked>() : new ArrayList<>(current);
        next.add(new Masked(value, "[secret:" + name + "]"));
        next.sort(LONGEST_FIRST);
        masked = List.copyOf(next);
    }

    public boolean isEmpty() {
        return masked == null;
    }

    public String apply(String text) {
        final var current = masked;
        if (current == null || text == null) {
            return text;
        }
        var result = text;
        for (final var entry : current) {
            if (result.contains(entry.value())) {
                result = result.replace(entry.value(), entry.replacement());
            }
        }
        return result;
    }

    public List<String> apply(List<String> lines) {
        if (masked == null || lines == null) {
            return lines;
        }
        return lines.stream().map(this::apply).toList();
    }

    private static void collectStrings(JsonBaseElement value, List<String> found) {
        if (value == null) {
            return;
        }
        if (value.isJsonString()) {
            found.add(value.asJsonString().getValue());
        } else if (value.isJsonArray()) {
            value.asJsonArray().forEach(element -> collectStrings(element, found));
        } else if (value.isJsonObject()) {
            value.asJsonObject().entrySet().forEach(entry -> collectStrings(entry.getValue(), found));
        }
    }
}
