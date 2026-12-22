package org.ccg.mpp.unit.ops.quota;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashSet;
import org.ccg.mpp.ops.quota.ProjectQuota;
import org.junit.jupiter.api.Test;

public class ProjectQuotaTest {
    @Test
    public void test_wire_names_are_unique_and_resolve_back() {
        final var names = new HashSet<String>();
        for (final var quota : ProjectQuota.values()) {
            assertTrue(names.add(quota.wireName()), quota.wireName());
            assertSame(quota, ProjectQuota.byWireName(quota.wireName()));
            assertNotNull(quota.defaultKey());
        }
        assertEquals(15, names.size());
        assertNull(ProjectQuota.byWireName("bogus"));
    }

    @Test
    public void test_zero_is_unlimited_only_where_the_default_key_says_so() {
        final var unlimited = Arrays.stream(ProjectQuota.values()).filter(quota -> quota.isUnlimited(0L)).toList();
        assertEquals(java.util.List.of(ProjectQuota.CONCURRENT_SCRIPTS, ProjectQuota.LIVE_STREAMS,
                ProjectQuota.DATA_BYTES, ProjectQuota.FILE_BYTES), unlimited);
        for (final var quota : unlimited) {
            assertFalse(quota.isUnlimited(1L));
            assertNull(quota.invalidValue(0L), quota.wireName());
        }
    }

    @Test
    public void test_a_finite_default_caps_an_owner_and_refuses_unlimited() {
        assertTrue(ProjectQuota.DATA_BYTES.withinDefault(10L, 10L));
        assertTrue(ProjectQuota.DATA_BYTES.withinDefault(1L, 10L));
        assertFalse(ProjectQuota.DATA_BYTES.withinDefault(11L, 10L));
        assertFalse(ProjectQuota.DATA_BYTES.withinDefault(0L, 10L));
        assertTrue(ProjectQuota.COLLECTIONS.withinDefault(0L, 10L));
    }

    @Test
    public void test_an_unlimited_default_admits_any_value() {
        assertTrue(ProjectQuota.DATA_BYTES.withinDefault(0L, 0L));
        assertTrue(ProjectQuota.DATA_BYTES.withinDefault(Long.MAX_VALUE, 0L));
    }

    @Test
    public void test_values_are_checked_against_the_default_key_rule() {
        assertNotNull(ProjectQuota.COLLECTIONS.invalidValue(0L));
        assertNull(ProjectQuota.COLLECTIONS.invalidValue(1L));
        assertNull(ProjectQuota.SERVICE_MEMORY_BYTES.invalidValue(1_048_576L));
    }
}
