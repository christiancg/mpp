package io.github.christiancg.mpp.client.quotas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

public class ProjectQuotaChangesTest {
    @Test
    public void test_every_call_returns_new_quotas_and_branches_stay_independent() {
        final var base = ProjectQuotaChanges.create().set(ProjectQuota.SERVICES, 4);
        final var more = base.set(ProjectQuota.DATA_BYTES, 1024);
        final var reset = base.reset(ProjectQuota.FILE_BYTES);
        assertTrue(ProjectQuotaChanges.create().isEmpty());
        assertFalse(base.isEmpty());
        assertEquals(1, base.changes().size());
        assertEquals(List.of(ProjectQuota.SERVICES, ProjectQuota.DATA_BYTES), List.copyOf(more.changes().keySet()));
        assertEquals(OptionalLong.empty(), reset.changes().get(ProjectQuota.FILE_BYTES));
        assertThrows(UnsupportedOperationException.class, () -> base.changes().clear());
    }

    @Test
    public void test_the_last_change_of_a_quota_wins_and_moves_to_the_end() {
        final var quotas = ProjectQuotaChanges.create().set(ProjectQuota.SERVICES, 4).set(ProjectQuota.COLLECTIONS, 5)
                .reset(ProjectQuota.SERVICES).set(ProjectQuota.COLLECTIONS, 6);
        assertEquals(List.of(ProjectQuota.SERVICES, ProjectQuota.COLLECTIONS), List.copyOf(quotas.changes().keySet()));
        assertEquals(OptionalLong.empty(), quotas.changes().get(ProjectQuota.SERVICES));
        assertEquals(OptionalLong.of(6), quotas.changes().get(ProjectQuota.COLLECTIONS));
    }

    @Test
    public void test_zero_is_a_valid_limit() {
        assertEquals(OptionalLong.of(0), ProjectQuotaChanges.create().set(ProjectQuota.LIVE_STREAMS, 0).changes()
                .get(ProjectQuota.LIVE_STREAMS));
    }

    @Test
    public void test_every_quota_round_trips_its_wire_name() {
        assertEquals(15, ProjectQuota.values().length);
        Arrays.stream(ProjectQuota.values())
                .forEach(quota -> assertEquals(quota, ProjectQuota.fromWireName(quota.wireName()).orElseThrow()));
        assertEquals("serviceInstructionsPerSecond", ProjectQuota.SERVICE_INSTRUCTIONS_PER_SECOND.wireName());
        assertTrue(ProjectQuota.fromWireName("unknown").isEmpty());
        assertTrue(ProjectQuota.fromWireName(null).isEmpty());
    }
}
