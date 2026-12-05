package org.ccg.mpp.utils;

import java.util.Locale;
import java.util.regex.Pattern;

public record HostPortPattern(String host, int port) {
    public static final String ANY = "*";
    public static final int ANY_PORT = -1;
    private static final int MAX_PORT = 65_535;
    private static final Pattern HOST = Pattern.compile("(\\*|(\\*\\.)?[a-z0-9_-]+(\\.[a-z0-9_-]+)*)");
    private static final Pattern IPV6 = Pattern.compile("[0-9a-f:.]+(%[a-z0-9_.-]+)?");

    public static HostPortPattern parse(String entry) {
        if (entry == null) {
            return null;
        }
        final var trimmed = entry.trim().toLowerCase(Locale.ROOT);
        if (ANY.equals(trimmed)) {
            return new HostPortPattern(ANY, ANY_PORT);
        }
        final var colon = trimmed.lastIndexOf(':');
        if (colon <= 0) {
            return null;
        }
        final var host = hostOf(trimmed.substring(0, colon));
        final var port = portOf(trimmed.substring(colon + 1));
        return host == null || port == null ? null : new HostPortPattern(host, port);
    }

    public boolean anyHost() {
        return ANY.equals(host);
    }

    public boolean matchesPort(int candidate) {
        return port == ANY_PORT || port == candidate;
    }

    private static String hostOf(String text) {
        if (text.startsWith("[") && text.endsWith("]")) {
            final var literal = text.substring(1, text.length() - 1);
            return literal.indexOf(':') >= 0 && IPV6.matcher(literal).matches() ? literal : null;
        }
        return HOST.matcher(text).matches() ? text : null;
    }

    private static Integer portOf(String text) {
        if (ANY.equals(text)) {
            return ANY_PORT;
        }
        if (text.isEmpty() || text.length() > 5 || !text.chars().allMatch(Character::isDigit)) {
            return null;
        }
        final var port = Integer.parseInt(text);
        return port >= 1 && port <= MAX_PORT ? port : null;
    }
}
