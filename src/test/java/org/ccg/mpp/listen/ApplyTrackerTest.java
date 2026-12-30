package org.ccg.mpp.listen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.Test;

public class ApplyTrackerTest {
    private static final List<String> KEYS = List.of("project|coll");
    private final ApplyTracker tracker = new ApplyTracker();

    @Test
    public void test_a_key_never_applied_snapshots_and_stays_unchanged() {
        final var snapshot = tracker.snapshot(KEYS);

        assertNotNull(snapshot);
        assertTrue(tracker.unchangedSince(snapshot));
        assertFalse(tracker.anyActive(KEYS));
    }

    @Test
    public void test_an_active_apply_refuses_a_snapshot() {
        tracker.begin(KEYS);

        assertNull(tracker.snapshot(KEYS));
        assertTrue(tracker.anyActive(KEYS));
    }

    @Test
    public void test_an_apply_that_begins_after_the_snapshot_changes_it() {
        final var snapshot = tracker.snapshot(KEYS);
        assertNotNull(snapshot);

        tracker.begin(KEYS);

        assertFalse(tracker.unchangedSince(snapshot));
    }

    @Test
    public void test_an_apply_that_begins_and_ends_during_the_read_changes_it() {
        final var snapshot = tracker.snapshot(KEYS);
        assertNotNull(snapshot);

        tracker.begin(KEYS);
        tracker.end(KEYS);

        assertFalse(tracker.unchangedSince(snapshot));
        assertFalse(tracker.anyActive(KEYS));
    }

    @Test
    public void test_a_snapshot_after_the_apply_ended_is_stable() {
        tracker.begin(KEYS);
        tracker.end(KEYS);

        final var snapshot = tracker.snapshot(KEYS);

        assertNotNull(snapshot);
        assertTrue(tracker.unchangedSince(snapshot));
    }

    @Test
    public void test_an_unrelated_key_does_not_block_a_snapshot() {
        tracker.begin(List.of("project|other"));

        assertNotNull(tracker.snapshot(KEYS));
    }

    @Test
    public void test_ending_an_unknown_key_is_harmless() {
        tracker.end(KEYS);
        tracker.clear();

        assertNotNull(tracker.snapshot(KEYS));
    }

    @Test
    public void test_forgetting_an_idle_key_changes_a_snapshot_taken_before_it() {
        final var snapshot = tracker.snapshot(KEYS);
        assertNotNull(snapshot);
        tracker.begin(KEYS);
        tracker.end(KEYS);

        tracker.forget("project|coll");

        assertFalse(tracker.unchangedSince(snapshot), "a forgotten epoch must not read back as the absent one");
        final var after = tracker.snapshot(KEYS);
        assertNotNull(after);
        assertTrue(tracker.unchangedSince(after));
    }

    @Test
    public void test_forgetting_an_active_key_keeps_its_apply_visible() {
        tracker.begin(KEYS);

        tracker.forget("project|coll");

        assertTrue(tracker.anyActive(KEYS));
        assertNull(tracker.snapshot(KEYS));
        tracker.end(KEYS);
        assertFalse(tracker.anyActive(KEYS));
    }

    @Test
    public void test_forgetting_an_absent_key_leaves_snapshots_valid() {
        final var snapshot = tracker.snapshot(KEYS);
        assertNotNull(snapshot);

        tracker.forget("project|coll");
        tracker.forgetPrefix("other|");

        assertTrue(tracker.unchangedSince(snapshot));
    }

    @Test
    public void test_forgetting_a_project_drops_only_its_idle_keys() {
        tracker.begin(List.of("project|a", "project|b", "dbx|a"));
        tracker.end(List.of("project|a", "dbx|a"));
        final var survivor = tracker.snapshot(List.of("dbx|a"));
        assertNotNull(survivor);

        tracker.forgetPrefix("project|");

        assertTrue(tracker.anyActive(List.of("project|b")));
        assertFalse(tracker.unchangedSince(survivor));
        final var after = tracker.snapshot(List.of("dbx|a", "project|a"));
        assertNotNull(after);
        assertEquals(0L, after.epochs().get("project|a"));
        assertTrue(after.epochs().get("dbx|a") > 0L);
    }

    @Test
    public void aDropDuringAnActiveApplyLeavesNoStateOnceItEnds() throws Exception {
        tracker.begin(KEYS);

        tracker.forget("project|coll");
        tracker.end(KEYS);

        final Map<?, ?> states = TestUtils.getPrivateField(tracker, "states", Map.class);
        assertFalse(states.containsKey("project|coll"), "a key dropped while applying must not outlive its apply");
        assertFalse(tracker.anyActive(KEYS));
    }
}
