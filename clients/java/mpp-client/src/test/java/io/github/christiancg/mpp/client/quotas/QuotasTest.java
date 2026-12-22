package io.github.christiancg.mpp.client.quotas;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

public class QuotasTest {
    @Test
    public void test_every_call_returns_new_quotas_and_branches_stay_independent() {
        final var base = Quotas.create().set(Quota.SERVICES, 4);
        final var more = base.set(Quota.DATA_BYTES, 1024);
        final var reset = base.reset(Quota.FILE_BYTES);
        assertTrue(Quotas.create().isEmpty());
        assertFalse(base.isEmpty());
        assertEquals(1, base.changes().size());
        assertEquals(List.of(Quota.SERVICES, Quota.DATA_BYTES), List.copyOf(more.changes().keySet()));
        assertEquals(OptionalLong.empty(), reset.changes().get(Quota.FILE_BYTES));
        assertThrows(UnsupportedOperationException.class, () -> base.changes().clear());
    }

    @Test
    public void test_the_last_change_of_a_quota_wins_and_moves_to_the_end() {
        final var quotas = Quotas.create().set(Quota.SERVICES, 4).set(Quota.COLLECTIONS, 5).reset(Quota.SERVICES)
                .set(Quota.COLLECTIONS, 6);
        assertEquals(List.of(Quota.SERVICES, Quota.COLLECTIONS), List.copyOf(quotas.changes().keySet()));
        assertEquals(OptionalLong.empty(), quotas.changes().get(Quota.SERVICES));
        assertEquals(OptionalLong.of(6), quotas.changes().get(Quota.COLLECTIONS));
    }

    @Test
    public void test_zero_is_a_valid_limit() {
        assertEquals(OptionalLong.of(0), Quotas.create().set(Quota.LIVE_STREAMS, 0).changes().get(Quota.LIVE_STREAMS));
    }

    @Test
    public void test_every_quota_round_trips_its_wire_name() {
        assertEquals(15, Quota.values().length);
        Arrays.stream(Quota.values())
                .forEach(quota -> assertEquals(quota, Quota.fromWireName(quota.wireName()).orElseThrow()));
        assertEquals("serviceInstructionsPerSecond", Quota.SERVICE_INSTRUCTIONS_PER_SECOND.wireName());
        assertTrue(Quota.fromWireName("unknown").isEmpty());
        assertTrue(Quota.fromWireName(null).isEmpty());
    }
}
