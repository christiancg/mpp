package org.ccg.mpp.unit.data;

import static org.junit.jupiter.api.Assertions.*;

import java.util.LinkedHashSet;
import java.util.Set;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.data.TriggerDefinition;
import org.junit.jupiter.api.Test;

public class TriggerDefinitionTimeoutTest {

    private static TriggerDefinition definition(long timeoutMs) {
        return new TriggerDefinition("notify", new LinkedHashSet<>(Set.of(EventType.CREATED)), "sendReceipt",
                TriggerDefinition.MODE_DOCUMENT, TriggerDefinition.TIMING_AFTER, false, timeoutMs, true, "alice", 1L,
                1L, 1L, "alice");
    }

    @Test
    public void test_timeout_round_trips_through_json() {
        final var json = definition(15_000).toJsonObject();
        assertEquals(15_000L, json.get("timeoutMs").asJsonNumber().getValue().longValue());
        final var parsed = TriggerDefinition.fromJsonObject(json);
        assertEquals(15_000L, parsed.getTimeoutMs());
        assertEquals(definition(15_000), parsed);
    }

    @Test
    public void test_definition_without_timeout_serialises_without_the_key() {
        final var json = definition(0).toJsonObject();
        assertFalse(json.has("timeoutMs"));
        assertEquals(0L, TriggerDefinition.fromJsonObject(json).getTimeoutMs());
    }

    @Test
    public void test_older_constructors_carry_no_timeout() {
        final var twelve = new TriggerDefinition("notify", new LinkedHashSet<>(Set.of(EventType.CREATED)),
                "sendReceipt", TriggerDefinition.MODE_DOCUMENT, TriggerDefinition.TIMING_AFTER, false, true, "alice",
                1L, 1L, 1L, "alice");
        assertEquals(0L, twelve.getTimeoutMs());
        assertEquals(definition(0), twelve);
        assertEquals(0L, new TriggerDefinition().getTimeoutMs());
    }

    @Test
    public void test_equals_and_hash_code_differ_on_timeout() {
        assertNotEquals(definition(1000), definition(2000));
        assertNotEquals(definition(1000).hashCode(), definition(2000).hashCode());
        assertEquals(definition(1000).hashCode(), definition(1000).hashCode());
        assertTrue(definition(1000).toString().contains("timeoutMs=1000"));
    }

    @Test
    public void test_disabled_copy_keeps_the_timeout() {
        assertEquals(15_000L, definition(15_000).disabledCopy("revoked", 5L).getTimeoutMs());
    }
}
