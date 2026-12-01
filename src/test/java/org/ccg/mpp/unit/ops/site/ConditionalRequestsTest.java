package org.ccg.mpp.unit.ops.site;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.ccg.mpp.http.HttpRequestHead;
import org.ccg.mpp.ops.site.ConditionalRequests;
import org.junit.jupiter.api.Test;

public class ConditionalRequestsTest {
    private static final String ETAG = "\"42\"";
    private static final long MODIFIED = 1_700_000_000_500L;

    private static HttpRequestHead head(String headers) throws IOException {
        final var text = "GET /p/x HTTP/1.1\r\n" + headers + "\r\n";
        return HttpRequestHead.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.ISO_8859_1)), 4096);
    }

    @Test
    public void test_if_none_match_exact_list_star_and_weak() throws IOException {
        assertTrue(ConditionalRequests.notModified(head("If-None-Match: \"42\"\r\n"), ETAG, MODIFIED));
        assertTrue(ConditionalRequests.notModified(head("If-None-Match: \"1\", \"42\"\r\n"), ETAG, MODIFIED));
        assertTrue(ConditionalRequests.notModified(head("If-None-Match: *\r\n"), ETAG, MODIFIED));
        assertTrue(ConditionalRequests.notModified(head("If-None-Match: W/\"42\"\r\n"), ETAG, MODIFIED));
        assertFalse(ConditionalRequests.notModified(head("If-None-Match: \"41\"\r\n"), ETAG, MODIFIED));
    }

    @Test
    public void test_if_none_match_wins_over_if_modified_since() throws IOException {
        final var future = ConditionalRequests.httpDate(MODIFIED + 86_400_000L);
        assertFalse(ConditionalRequests
                .notModified(head("If-None-Match: \"1\"\r\nIf-Modified-Since: " + future + "\r\n"), ETAG, MODIFIED));
    }

    @Test
    public void test_if_modified_since_compares_seconds() throws IOException {
        final var same = ConditionalRequests.httpDate(MODIFIED);
        assertTrue(ConditionalRequests.notModified(head("If-Modified-Since: " + same + "\r\n"), ETAG, MODIFIED));
        final var earlier = ConditionalRequests.httpDate(MODIFIED - 2000L);
        assertFalse(ConditionalRequests.notModified(head("If-Modified-Since: " + earlier + "\r\n"), ETAG, MODIFIED));
        assertFalse(ConditionalRequests.notModified(head("If-Modified-Since: yesterday\r\n"), ETAG, MODIFIED));
        assertFalse(ConditionalRequests.notModified(head(""), ETAG, MODIFIED));
    }

    @Test
    public void test_http_dates_are_rfc_1123_in_gmt() {
        assertEquals("Tue, 14 Nov 2023 22:13:20 GMT", ConditionalRequests.httpDate(MODIFIED));
        assertEquals("Wed, 01 Dec 2027 00:00:00 GMT", ConditionalRequests.httpDate(1_827_619_200_000L));
    }
}
