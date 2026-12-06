package org.ccg.mpp.simplejs.builtins.web;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;

public final class HeadersState {
    private static final Pattern TOKEN = Pattern.compile("[!#$%&'*+\\-.^_`|~0-9A-Za-z]+");
    private static final String SET_COOKIE = "set-cookie";

    private final List<String[]> entries = new ArrayList<>();
    private boolean immutable;

    static String name(String raw) {
        if (!TOKEN.matcher(raw).matches()) {
            throw new TypeErrorException("Invalid header name: '" + raw + "'");
        }
        return raw.toLowerCase(Locale.ROOT);
    }

    static String value(String raw) {
        final var trimmed = raw.replaceAll("^[\\t\\n\\r ]+|[\\t\\n\\r ]+$", "");
        if (trimmed.indexOf('\0') >= 0 || trimmed.indexOf('\r') >= 0 || trimmed.indexOf('\n') >= 0) {
            throw new TypeErrorException("Invalid header value: it contains a NUL, CR or LF character");
        }
        return trimmed;
    }

    boolean isImmutable() {
        return immutable;
    }

    void markImmutable() {
        immutable = true;
    }

    void appendTrusted(String lowercaseName, String value) {
        entries.add(new String[]{lowercaseName, value});
    }

    private void writable() {
        if (immutable) {
            throw new TypeErrorException("These headers are immutable");
        }
    }

    void append(String rawName, String rawValue) {
        writable();
        entries.add(new String[]{name(rawName), value(rawValue)});
    }

    void delete(String rawName) {
        writable();
        final var name = name(rawName);
        entries.removeIf(entry -> entry[0].equals(name));
    }

    public String get(String rawName) {
        final var name = name(rawName);
        final var values = entries.stream().filter(entry -> entry[0].equals(name)).map(entry -> entry[1]).toList();
        return values.isEmpty() ? null : String.join(", ", values);
    }

    List<String> getSetCookie() {
        return entries.stream().filter(entry -> entry[0].equals(SET_COOKIE)).map(entry -> entry[1]).toList();
    }

    boolean has(String rawName) {
        final var name = name(rawName);
        return entries.stream().anyMatch(entry -> entry[0].equals(name));
    }

    public void set(String rawName, String rawValue) {
        writable();
        final var name = name(rawName);
        final var value = value(rawValue);
        var replaced = false;
        final var iterator = entries.iterator();
        while (iterator.hasNext()) {
            final var entry = iterator.next();
            if (!entry[0].equals(name)) {
                continue;
            }
            if (replaced) {
                iterator.remove();
            } else {
                entry[1] = value;
                replaced = true;
            }
        }
        if (!replaced) {
            entries.add(new String[]{name, value});
        }
    }

    List<String[]> sortedAndCombined() {
        final var combined = new TreeMap<String, List<String>>();
        for (final var entry : entries) {
            combined.computeIfAbsent(entry[0], _ -> new ArrayList<>()).add(entry[1]);
        }
        final var out = new ArrayList<String[]>();
        combined.forEach((name, values) -> {
            if (SET_COOKIE.equals(name)) {
                values.forEach(value -> out.add(new String[]{name, value}));
            } else {
                out.add(new String[]{name, String.join(", ", values)});
            }
        });
        return out;
    }

    public Map<String, String> toMap() {
        final var map = new LinkedHashMap<String, String>();
        sortedAndCombined().forEach(entry -> map.merge(entry[0], entry[1], (a, b) -> a + ", " + b));
        return map;
    }

    HeadersState copy() {
        final var copy = new HeadersState();
        entries.forEach(entry -> copy.appendTrusted(entry[0], entry[1]));
        return copy;
    }
}
