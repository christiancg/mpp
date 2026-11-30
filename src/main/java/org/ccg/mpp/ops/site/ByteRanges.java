package org.ccg.mpp.ops.site;

public final class ByteRanges {
    private static final String UNIT = "bytes=";
    private static final char DASH = '-';
    private static final int MAX_DIGITS = 18;

    private ByteRanges() {
    }

    public sealed interface Range {
    }

    public record Whole() implements Range {
    }

    public record Partial(long start, long end) implements Range {
        public long length() {
            return end - start + 1;
        }
    }

    public record Unsatisfiable() implements Range {
    }

    private static final Whole WHOLE = new Whole();
    private static final Unsatisfiable UNSATISFIABLE = new Unsatisfiable();

    public static Range parse(String header, String ifRange, String etag, long size) {
        if (header == null || ifRange != null && !ConditionalRequests.matchesAny(ifRange, etag)) {
            return WHOLE;
        }
        final var trimmed = header.trim();
        if (!trimmed.startsWith(UNIT) || trimmed.indexOf(',') >= 0) {
            return WHOLE;
        }
        final var spec = trimmed.substring(UNIT.length()).trim();
        final var dash = spec.indexOf(DASH);
        if (dash < 0) {
            return WHOLE;
        }
        final var firstText = spec.substring(0, dash).trim();
        final var lastText = spec.substring(dash + 1).trim();
        if (firstText.isEmpty()) {
            return isNumber(lastText) ? suffix(Long.parseLong(lastText), size) : WHOLE;
        }
        if (!isNumber(firstText) || !lastText.isEmpty() && !isNumber(lastText)) {
            return WHOLE;
        }
        final var start = Long.parseLong(firstText);
        if (!lastText.isEmpty() && Long.parseLong(lastText) < start) {
            return WHOLE;
        }
        if (start >= size) {
            return UNSATISFIABLE;
        }
        final var end = lastText.isEmpty() ? size - 1 : Math.min(Long.parseLong(lastText), size - 1);
        return new Partial(start, end);
    }

    private static Range suffix(long count, long size) {
        if (count == 0 || size == 0) {
            return UNSATISFIABLE;
        }
        return new Partial(Math.max(0, size - count), size - 1);
    }

    private static boolean isNumber(String text) {
        if (text.isEmpty() || text.length() > MAX_DIGITS) {
            return false;
        }
        for (var i = 0; i < text.length(); i++) {
            final var c = text.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }
}
