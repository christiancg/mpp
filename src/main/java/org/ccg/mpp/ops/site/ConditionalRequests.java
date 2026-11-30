package org.ccg.mpp.ops.site;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import org.ccg.mpp.http.HttpRequestHead;

public final class ConditionalRequests {
    private static final String ANY = "*";
    private static final String WEAK_PREFIX = "W/";
    private static final long MILLIS_PER_SECOND = 1000L;
    private static final DateTimeFormatter IMF_FIXDATE = DateTimeFormatter.ofPattern("EEE, dd MMM yyyy HH:mm:ss 'GMT'",
            Locale.ROOT);

    private ConditionalRequests() {
    }

    public static boolean notModified(HttpRequestHead head, String etag, long lastModifiedMillis) {
        final var ifNoneMatch = head.header("If-None-Match");
        if (ifNoneMatch != null) {
            return matchesAny(ifNoneMatch, etag);
        }
        final var ifModifiedSince = head.header("If-Modified-Since");
        if (ifModifiedSince == null) {
            return false;
        }
        try {
            final var since = ZonedDateTime.parse(ifModifiedSince.trim(), DateTimeFormatter.RFC_1123_DATE_TIME);
            return lastModifiedMillis / MILLIS_PER_SECOND <= since.toEpochSecond();
        } catch (DateTimeParseException unparseable) {
            return false;
        }
    }

    public static boolean matchesAny(String candidates, String etag) {
        final var wanted = opaque(etag);
        for (final var candidate : candidates.split(",")) {
            final var trimmed = candidate.trim();
            if (ANY.equals(trimmed) || opaque(trimmed).equals(wanted)) {
                return true;
            }
        }
        return false;
    }

    private static String opaque(String tag) {
        return tag.startsWith(WEAK_PREFIX) ? tag.substring(WEAK_PREFIX.length()) : tag;
    }

    public static String httpDate(long millis) {
        return IMF_FIXDATE.format(ZonedDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneOffset.UTC));
    }
}
