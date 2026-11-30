package org.ccg.mpp.unit.ops.site;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.ccg.mpp.ops.site.MountPathPrefix;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

public class MountPathPrefixTest {
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"/|/", "/docs|/docs", "/docs/|/docs", "/a/b-c/d_e.f|/a/b-c/d_e.f"})
    public void test_normalized(String raw, String expected) {
        assertEquals(expected, MountPathPrefix.normalized(raw));
    }

    @ParameterizedTest
    @ValueSource(strings = {"docs", "//docs", "/a//b", "/{id}", "/a b", "/%2F", "/.", "/..", "/a?b", "/a#b", "/a\\b",
            "/café"})
    public void test_refused(String raw) {
        assertThrows(IllegalArgumentException.class, () -> MountPathPrefix.normalized(raw));
    }

    @Test
    public void test_null_too_long_and_too_deep() {
        assertThrows(IllegalArgumentException.class, () -> MountPathPrefix.normalized(null));
        assertThrows(IllegalArgumentException.class, () -> MountPathPrefix.normalized("/" + "a".repeat(300)));
        assertThrows(IllegalArgumentException.class, () -> MountPathPrefix.normalized("/a".repeat(17)));
    }

    @Test
    public void test_segments() {
        assertEquals(List.of(), MountPathPrefix.segmentsOf("/"));
        assertEquals(List.of("docs", "v2"), MountPathPrefix.segmentsOf("/docs/v2"));
    }
}
