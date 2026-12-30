package org.ccg.mpp.unit.bckg_ops;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.ccg.mpp.bckg_ops.PendingIndexWrites;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class PendingIndexWritesTest {
    private PendingIndexWrites pending;

    @BeforeEach
    public void setUp() {
        pending = new PendingIndexWrites();
    }

    @Test
    public void test_a_recovered_mark_sets_the_dirty_marker_and_the_drain_clears_it() throws Exception {
        org.ccg.mpp.test.TestUtils.standardInitialSetup();
        org.ccg.mpp.test.TestUtils.createTestProjectAndCollection();
        try {
            pending.markRecovered(org.ccg.mpp.test.TestGlobals.PROJECT, org.ccg.mpp.test.TestGlobals.COLL,
                    List.of("1"));
            assertEquals(List.of(org.ccg.mpp.test.TestGlobals.PROJECT + "|" + org.ccg.mpp.test.TestGlobals.COLL),
                    TestUtils.dirtyIndexCollections(),
                    "queued index work must leave an on-disk marker an unclean stop can be seen by");

            pending.clear(org.ccg.mpp.test.TestGlobals.PROJECT, org.ccg.mpp.test.TestGlobals.COLL, "1", 0L);

            assertTrue(TestUtils.dirtyIndexCollections().isEmpty(), "draining the collection clears its marker");
        } finally {
            org.ccg.mpp.test.TestUtils.standardTearDown();
        }
    }

    @Test
    public void test_mark_then_clear_lifecycle() {
        pending.mark("project", "coll", "1");
        assertEquals(Set.of("1"), pending.idsFor("project", "coll"));
        pending.clear("project", "coll", "1", 0L);
        assertTrue(pending.idsFor("project", "coll").isEmpty());
    }

    @Test
    public void test_double_mark_needs_double_clear() {
        pending.mark("project", "coll", "1");
        pending.mark("project", "coll", "1");
        pending.clear("project", "coll", "1", 0L);
        assertEquals(Set.of("1"), pending.idsFor("project", "coll"));
        pending.clear("project", "coll", "1", 0L);
        assertTrue(pending.idsFor("project", "coll").isEmpty());
    }

    @Test
    public void test_clear_unmarked_is_no_op() {
        pending.clear("project", "coll", "ghost", 0L);
        assertTrue(pending.idsFor("project", "coll").isEmpty());
        pending.mark("project", "coll", "ghost");
        assertEquals(Set.of("ghost"), pending.idsFor("project", "coll"));
        pending.clear("project", "coll", "ghost", 0L);
        assertTrue(pending.idsFor("project", "coll").isEmpty());
    }

    @Test
    public void test_ids_for_returns_detached_snapshot() {
        pending.mark("project", "coll", "1");
        final var snapshot = pending.idsFor("project", "coll");
        snapshot.add("2");
        assertEquals(Set.of("1"), pending.idsFor("project", "coll"));
    }

    @Test
    public void test_bulk_mark_and_clear() {
        pending.mark("project", "coll", List.of("1", "2", "3"));
        assertEquals(Set.of("1", "2", "3"), pending.idsFor("project", "coll"));
        pending.clear("project", "coll", List.of("1", "2"), 0L);
        assertEquals(Set.of("3"), pending.idsFor("project", "coll"));
    }

    @Test
    public void test_pending_is_per_collection() {
        pending.mark("project", "collA", "1");
        assertTrue(pending.idsFor("project", "collB").isEmpty());
        assertEquals(Set.of("1"), pending.idsFor("project", "collA"));
    }

    @Test
    public void test_ids_for_unknown_collection_is_empty() {
        assertTrue(pending.idsFor("project", "unknown").isEmpty());
    }

    @Test
    public void test_mark_returns_the_current_generation() {
        assertEquals(0L, pending.mark("project", "coll", "1"));
        pending.clearCollection("project", "coll");
        assertEquals(1L, pending.mark("project", "coll", "2"));
        assertEquals(1L, pending.mark("project", "coll", List.of("3", "4")));
        assertEquals(1L, pending.mark("project", "other", "1"),
                "a pin is the epoch its collection was first marked in");
        pending.clearCollection("project", "coll");
        assertEquals(1L, pending.mark("project", "other", "2"), "another collection's clear leaves the pin alone");
    }

    @Test
    public void test_a_clear_from_an_older_generation_is_ignored() {
        final var before = pending.mark("project", "coll", "x");
        pending.clearCollection("project", "coll");
        pending.mark("project", "coll", "x");

        pending.clear("project", "coll", "x", before);

        assertEquals(Set.of("x"), pending.idsFor("project", "coll"),
                "an event queued before the clear must not consume a mark a later write added");
    }

    @Test
    public void test_a_clear_from_the_current_generation_decrements() {
        pending.clearCollection("project", "coll");
        final var generation = pending.mark("project", "coll", "x");

        pending.clear("project", "coll", "x", generation);

        assertTrue(pending.idsFor("project", "coll").isEmpty());
    }

    @Test
    public void test_clear_collection_without_any_mark_still_advances_the_generation() {
        pending.clearCollection("project", "fresh");
        assertEquals(1L, pending.mark("project", "fresh", "x"));
    }

    @Test
    public void test_mark_of_no_ids_returns_the_current_generation() {
        pending.clearCollection("project", "coll");
        assertEquals(1L, pending.mark("project", "coll", List.of()));
    }

    @Test
    public void test_a_recreated_collection_writes_its_marker_after_a_drop_clears_the_old_life() throws Exception {
        org.ccg.mpp.test.TestUtils.standardInitialSetup();
        org.ccg.mpp.test.TestUtils.createTestProjectAndCollection();
        final var fs = org.ccg.mpp.ioc.IocContainer.get(org.ccg.mpp.fs.FileSystem.class);
        final var db = org.ccg.mpp.test.TestGlobals.PROJECT;
        final var coll = org.ccg.mpp.test.TestGlobals.COLL;
        try {
            pending.mark(db, coll, "old");
            fs.indexMarkers().clearDirty(db, coll);
            pending.clearCollection(db, coll);

            pending.markRecovered(db, coll, List.of("new"));

            assertEquals(List.of(db + "|" + coll), TestUtils.dirtyIndexCollections(),
                    "the first unlogged mark of the new life must write the marker the old life's drop deleted");
        } finally {
            org.ccg.mpp.test.TestUtils.standardTearDown();
        }
    }

    @Test
    public void test_clear_project_clears_only_that_project() {
        pending.mark("project", "a", "1");
        pending.mark("project", "b", "2");
        pending.mark("projectx", "a", "3");

        pending.clearProject("project");

        assertTrue(pending.idsFor("project", "a").isEmpty());
        assertTrue(pending.idsFor("project", "b").isEmpty());
        assertEquals(Set.of("3"), pending.idsFor("projectx", "a"));
    }

    @Test
    public void test_a_clear_from_before_the_drop_is_ignored() {
        final var oldGeneration = pending.mark("project", "coll", "1");
        pending.clearProject("project");
        final var newGeneration = pending.mark("project", "coll", "1");

        pending.clear("project", "coll", "1", oldGeneration);

        assertEquals(Set.of("1"), pending.idsFor("project", "coll"));
        pending.clear("project", "coll", "1", newGeneration);
        assertTrue(pending.idsFor("project", "coll").isEmpty());
    }

    @Test
    public void test_clear_collection_forgets_the_collection() throws Exception {
        pending.mark("project", "coll", List.of("1", "2"));
        pending.mark("project", "kept", "3");

        pending.clearCollection("project", "coll");

        assertFalse(TestUtils.getPrivateField(pending, "pending", Map.class).containsKey("project|coll"));
        assertFalse(TestUtils.getPrivateField(pending, "pins", Map.class).containsKey("project|coll"));
        assertTrue(TestUtils.getPrivateField(pending, "pins", Map.class).containsKey("project|kept"));
        assertFalse(pending.holdsIndexWork("project", "coll"));
        pending.clearProject("project");
        assertTrue(TestUtils.getPrivateField(pending, "pending", Map.class).isEmpty());
        assertTrue(TestUtils.getPrivateField(pending, "pins", Map.class).isEmpty());
    }

    @Test
    public void test_a_pre_drop_clear_is_ignored_after_a_recreate() {
        final var beforeDrop = pending.mark("project", "coll", "x");
        pending.clearCollection("project", "coll");
        final var recreated = pending.mark("project", "coll", "x");

        pending.clear("project", "coll", "x", beforeDrop);

        assertTrue(recreated > beforeDrop);
        assertEquals(Set.of("x"), pending.idsFor("project", "coll"));
        pending.clear("project", "coll", "x", recreated);
        assertTrue(pending.idsFor("project", "coll").isEmpty());
    }

    @Test
    public void test_a_pre_drop_clear_is_ignored_before_any_mark() {
        final var beforeDrop = pending.mark("project", "coll", "x");
        pending.clearCollection("project", "coll");

        pending.clear("project", "coll", "x", beforeDrop);
        pending.mark("project", "coll", "x");
        pending.clear("project", "coll", List.of("x"), beforeDrop);

        assertEquals(Set.of("x"), pending.idsFor("project", "coll"),
                "a clear from the dropped life must not consume the first mark of the new one");
    }

    @Test
    public void test_dropping_one_collection_keeps_anothers_pin() {
        final var other = pending.mark("project", "other", "y");
        pending.mark("project", "coll", "x");

        pending.clearCollection("project", "coll");
        pending.clear("project", "other", "y", other);

        assertTrue(pending.idsFor("project", "other").isEmpty(), "the other collection's clear still applies");
        assertEquals(other, pending.mark("project", "other", "z"));
    }
}
