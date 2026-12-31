package org.ccg.mpp.unit.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.config.HeapShares;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class HeapSharesTest {
    private final Configuration config = Configuration.getInstance();
    private String savedMaxMemory;
    private String savedMaxResultBytes;

    @BeforeEach
    public void setUp() {
        savedMaxMemory = config.stringValue(ConfigKey.CACHE_MAX_BYTES);
        savedMaxResultBytes = config.stringValue(ConfigKey.AGGREGATE_MAX_RESULT_BYTES);
    }

    @AfterEach
    public void tearDown() {
        config.override(ConfigKey.CACHE_MAX_BYTES, savedMaxMemory);
        config.override(ConfigKey.AGGREGATE_MAX_RESULT_BYTES, savedMaxResultBytes);
    }

    private static long heap() {
        return Runtime.getRuntime().maxMemory();
    }

    @Test
    public void autoMaxMemoryIsFortyPercentOfTheHeap() {
        for (final var spelling : new String[]{"auto", "AUTO", " Auto "}) {
            config.override(ConfigKey.CACHE_MAX_BYTES, spelling);
            assertEquals((long) (heap() * Globals.AUTO_CACHE_HEAP_FRACTION), config.getCacheMaxBytes());
            assertFalse(config.isCachingDisabled());
            assertFalse(config.isCacheUnlimited());
        }
    }

    @Test
    public void explicitMaxMemoryAboveSixtyPercentIsClampedAndRemembered() {
        final var ceiling = (long) (heap() * Globals.CACHE_HEAP_CEILING);
        final var configured = String.valueOf(ceiling + 1);
        config.override(ConfigKey.CACHE_MAX_BYTES, configured);

        assertEquals(ceiling, config.getCacheMaxBytes());
        assertEquals(ceiling, HeapShares.cacheMaxBytesCeiling());
        assertTrue(HeapShares.clampsCacheMaxBytes(config.stringValue(ConfigKey.CACHE_MAX_BYTES)));
        assertEquals(configured, config.stringValue(ConfigKey.CACHE_MAX_BYTES));
    }

    @Test
    public void explicitMaxMemoryAtTheCeilingIsKept() {
        final var ceiling = HeapShares.cacheMaxBytesCeiling();
        config.override(ConfigKey.CACHE_MAX_BYTES, String.valueOf(ceiling));

        assertEquals(ceiling, config.getCacheMaxBytes());
        assertFalse(HeapShares.clampsCacheMaxBytes(String.valueOf(ceiling)));
    }

    @Test
    public void zeroAndMinusOneKeepTheirMeaning() {
        config.override(ConfigKey.CACHE_MAX_BYTES, "0");
        assertTrue(config.isCacheUnlimited());
        assertFalse(HeapShares.clampsCacheMaxBytes("0"));
        config.override(ConfigKey.CACHE_MAX_BYTES, "-1");
        assertTrue(config.isCachingDisabled());
        assertFalse(HeapShares.clampsCacheMaxBytes("-1"));
    }

    @Test
    public void autoAggregateMaxResultBytesIsAQuarterOfTheHeap() {
        config.override(ConfigKey.AGGREGATE_MAX_RESULT_BYTES, "auto");
        assertEquals((long) (heap() * Globals.AUTO_AGGREGATE_RESULT_HEAP_FRACTION),
                config.sizeValue(ConfigKey.AGGREGATE_MAX_RESULT_BYTES));
        config.override(ConfigKey.AGGREGATE_MAX_RESULT_BYTES, "2Mb");
        assertEquals(2L * 1024 * 1024, config.sizeValue(ConfigKey.AGGREGATE_MAX_RESULT_BYTES));
    }

    @Test
    public void autoIsAcceptedOnlyWhereAKeyHasAnAutoValue() {
        assertNull(ConfigKey.CACHE_MAX_BYTES.validate("auto"));
        assertNull(ConfigKey.AGGREGATE_MAX_RESULT_BYTES.validate("Auto"));
        assertNull(ConfigKey.CACHE_MAX_BYTES.validate("-1"));
        assertTrue(ConfigKey.CACHE_MAX_BYTES.validate("nonsense").contains("valid size"));
        assertTrue(ConfigKey.MAX_PAGE_BYTES.validate("auto").contains("valid size"));
    }

    @Test
    public void aKeyWithoutAnAutoValueRefusesAuto() throws Exception {
        final var savedPageSize = config.stringValue(ConfigKey.MAX_PAGE_BYTES);
        TestUtils.setPrivateField(config, "maxPageBytes", "auto");
        try {
            final var thrown = assertThrows(IllegalArgumentException.class, config::getMaxPageBytes);
            assertTrue(thrown.getMessage().contains("maxPageBytes has no auto value"));
        } finally {
            TestUtils.setPrivateField(config, "maxPageBytes", savedPageSize);
        }
    }
}
