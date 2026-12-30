package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.*;

import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ops.CompiledProcedureCache;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class CompiledProcedureCacheTest {
    private static final Configuration configuration = Configuration.getInstance();

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
    }

    @AfterAll
    static void tearDown() throws Exception {
        TestUtils.setPrivateField(configuration, "procedureCacheMaxEntries", 128);
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void resetSize() throws Exception {
        TestUtils.setPrivateField(configuration, "procedureCacheMaxEntries", 128);
    }

    @Test
    public void test_second_get_with_same_version_returns_identical_instance() {
        final var cache = new CompiledProcedureCache();
        final var first = cache.get("project", "p", 1L, "return 1;");
        final var second = cache.get("project", "p", 1L, "return 1;");
        assertSame(first, second);
        assertEquals(1, cache.size());
    }

    @Test
    public void test_version_bump_misses_the_cache() {
        final var cache = new CompiledProcedureCache();
        final var first = cache.get("project", "p", 1L, "return 1;");
        final var second = cache.get("project", "p", 2L, "return 2;");
        assertNotSame(first, second);
        assertEquals("return 2;", second.source());
        assertEquals(2, cache.size());
    }

    @Test
    public void test_evicts_least_recently_used_past_configured_size() throws Exception {
        TestUtils.setPrivateField(configuration, "procedureCacheMaxEntries", 2);
        final var cache = new CompiledProcedureCache();
        final var first = cache.get("project", "a", 1L, "return 1;");
        cache.get("project", "b", 1L, "return 2;");
        // Touch "a" so "b" becomes the least recently used.
        assertSame(first, cache.get("project", "a", 1L, "return 1;"));
        cache.get("project", "c", 1L, "return 3;");
        assertEquals(2, cache.size());
        assertSame(first, cache.get("project", "a", 1L, "return 1;"));
        assertNotSame(first, cache.get("project", "b", 1L, "return 2;"));
    }

    @Test
    public void test_size_zero_compiles_every_time() throws Exception {
        TestUtils.setPrivateField(configuration, "procedureCacheMaxEntries", 0);
        final var cache = new CompiledProcedureCache();
        assertNotSame(cache.get("project", "p", 1L, "return 1;"), cache.get("project", "p", 1L, "return 1;"));
        assertEquals(0, cache.size());
    }

    @Test
    public void test_a_reused_version_with_different_source_recompiles() {
        final var cache = new CompiledProcedureCache();
        final var first = cache.get("project", "p", 2L, "return 1;");

        final var second = cache.get("project", "p", 2L, "return 2;");

        assertNotSame(first, second, "a version can be re-stamped onto a different source, so it is not the identity");
        assertEquals("return 2;", second.source());
        assertEquals(1, cache.size());
    }

    @Test
    public void test_an_equal_source_in_a_new_string_still_hits() {
        final var cache = new CompiledProcedureCache();
        final var first = cache.get("project", "p", 3L, "return 7;");
        final var copy = String.valueOf("return 7;".toCharArray());

        assertSame(first, cache.get("project", "p", 3L, copy));
        assertEquals(1, cache.size());
    }

    @Test
    public void test_a_source_differing_only_at_the_end_recompiles() {
        final var cache = new CompiledProcedureCache();
        final var first = cache.get("project", "p", 4L, "return 70;");

        assertNotSame(first, cache.get("project", "p", 4L, "return 71;"));
    }

    @Test
    public void test_the_recompiled_entry_replaces_the_stale_one() {
        final var cache = new CompiledProcedureCache();
        cache.get("project", "p", 2L, "return 1;");
        final var recompiled = cache.get("project", "p", 2L, "return 2;");

        assertSame(recompiled, cache.get("project", "p", 2L, "return 2;"));
    }

    @Test
    public void test_invalidate_project_drops_only_that_project() {
        final var cache = new CompiledProcedureCache();
        final var kept = cache.get("otherProject", "p", 1L, "return 1;");
        final var dropped = cache.get("project", "p", 1L, "return 1;");
        cache.invalidateProject("project");
        assertEquals(1, cache.size());
        assertSame(kept, cache.get("otherProject", "p", 1L, "return 1;"));
        assertNotSame(dropped, cache.get("project", "p", 1L, "return 1;"));
    }

    @Test
    public void test_invalidate_procedure_drops_only_that_procedure() {
        final var cache = new CompiledProcedureCache();
        final var kept = cache.get("project", "keep", 1L, "return 1;");
        final var dropped = cache.get("project", "drop", 1L, "return 1;");
        cache.invalidateProcedure("project", "drop");
        assertSame(kept, cache.get("project", "keep", 1L, "return 1;"));
        assertNotSame(dropped, cache.get("project", "drop", 1L, "return 1;"));
    }

    @Test
    public void test_the_procedure_cache_is_bounded_by_bytes() throws Exception {
        TestUtils.setPrivateField(configuration, "procedureCacheMaxBytes", String.valueOf(25 * 40 * 2));
        try {
            final var cache = new CompiledProcedureCache();
            final var source = "return 1;" + " ".repeat(31);
            final var first = cache.get("project", "a", 1L, source);
            cache.get("project", "b", 1L, source);
            cache.get("project", "c", 1L, source);
            assertEquals(2, cache.size());
            assertEquals(25 * 40 * 2, cache.weightedBytes());
            assertNotSame(first, cache.get("project", "a", 1L, source));
            cache.invalidateProject("project");
            assertEquals(0, cache.weightedBytes());
        } finally {
            TestUtils.setPrivateField(configuration, "procedureCacheMaxBytes",
                    ConfigKey.PROCEDURE_CACHE_MAX_BYTES.defaultValue());
        }
    }
}
