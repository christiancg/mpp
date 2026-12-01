package org.ccg.mpp.unit.ops.site;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import org.ccg.mpp.ops.site.ByteRanges;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

public class ByteRangesTest {
    private static final String ETAG = "\"9\"";

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"bytes=0-9|0|9", "bytes=10-|10|99", "bytes=-5|95|99", "bytes=90-500|90|99",
            "bytes= 3 - 4 |3|4", "bytes=-500|0|99"})
    public void test_one_satisfiable_range_is_partial(String header, long start, long end) {
        final var partial = assertInstanceOf(ByteRanges.Partial.class, ByteRanges.parse(header, null, ETAG, 100));
        assertEquals(start, partial.start());
        assertEquals(end, partial.end());
        assertEquals(end - start + 1, partial.length());
    }

    @ParameterizedTest
    @ValueSource(strings = {"bytes=100-", "bytes=200-300", "bytes=-0"})
    public void test_an_unsatisfiable_range(String header) {
        assertInstanceOf(ByteRanges.Unsatisfiable.class, ByteRanges.parse(header, null, ETAG, 100));
    }

    @ParameterizedTest
    @ValueSource(strings = {"bytes=0-1,4-5", "items=0-1", "bytes=5-2", "bytes=a-b", "bytes=1", "bytes=-", "bytes=1-x",
            "bytes=12345678901234567890-"})
    public void test_several_or_malformed_ranges_serve_the_whole_file(String header) {
        assertInstanceOf(ByteRanges.Whole.class, ByteRanges.parse(header, null, ETAG, 100));
    }

    @Test
    public void test_no_header_and_an_empty_file() {
        assertInstanceOf(ByteRanges.Whole.class, ByteRanges.parse(null, null, ETAG, 100));
        assertInstanceOf(ByteRanges.Unsatisfiable.class, ByteRanges.parse("bytes=0-", null, ETAG, 0));
        assertInstanceOf(ByteRanges.Unsatisfiable.class, ByteRanges.parse("bytes=-3", null, ETAG, 0));
    }

    @Test
    public void test_if_range_must_match_the_etag() {
        assertInstanceOf(ByteRanges.Partial.class, ByteRanges.parse("bytes=0-1", ETAG, ETAG, 10));
        assertInstanceOf(ByteRanges.Partial.class, ByteRanges.parse("bytes=0-1", "W/\"9\"", ETAG, 10));
        assertInstanceOf(ByteRanges.Whole.class, ByteRanges.parse("bytes=0-1", "\"8\"", ETAG, 10));
        assertInstanceOf(ByteRanges.Whole.class,
                ByteRanges.parse("bytes=0-1", "Wed, 21 Oct 2015 07:28:00 GMT", ETAG, 10));
    }
}
