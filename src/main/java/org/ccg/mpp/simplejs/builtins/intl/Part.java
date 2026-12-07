package org.ccg.mpp.simplejs.builtins.intl;

import java.util.List;

record Part(String type, String value, String source) {
    Part(String type, String value) {
        this(type, value, null);
    }

    Part withSource(String newSource) {
        return new Part(type, value, newSource);
    }

    static String join(List<Part> parts) {
        final var text = new StringBuilder();
        parts.forEach(part -> text.append(part.value()));
        return text.toString();
    }
}
