package io.github.christiancg.mpp.spring.data.repository.query;

final class RegexPatterns {
    private static final String SYNTAX = "^$\\.*+?()[]{}|/";

    private RegexPatterns() {
    }

    static String escape(String literal) {
        final var escaped = new StringBuilder(literal.length() + 8);
        literal.codePoints().forEach(codePoint -> appendEscaped(escaped, codePoint));
        return escaped.toString();
    }

    static String startingWith(String literal) {
        return "^" + escape(literal);
    }

    static String endingWith(String literal) {
        return escape(literal) + "$";
    }

    static String like(String pattern) {
        final var regex = new StringBuilder(pattern.length() + 8).append('^');
        final var codePoints = pattern.codePoints().toArray();
        for (var i = 0; i < codePoints.length; i++) {
            final var codePoint = codePoints[i];
            if (codePoint == '\\' && i + 1 < codePoints.length) {
                appendEscaped(regex, codePoints[++i]);
            } else if (codePoint == '%') {
                regex.append(".*");
            } else if (codePoint == '_') {
                regex.append('.');
            } else {
                appendEscaped(regex, codePoint);
            }
        }
        return regex.append('$').toString();
    }

    private static void appendEscaped(StringBuilder target, int codePoint) {
        if (SYNTAX.indexOf(codePoint) >= 0) {
            target.append('\\');
        }
        target.appendCodePoint(codePoint);
    }
}
