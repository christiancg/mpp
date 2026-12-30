package org.ccg.mpp.unit.listen;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import org.ccg.mpp.listen.ListenManager;
import org.ccg.mpp.ops.req.AggregateRequest;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ListenManagerTest {

    private ListenManager manager;

    @BeforeEach
    void setUp() {
        manager = new ListenManager();
    }

    private AggregateRequest dirtyRequest(String db, String coll) {
        final var req = new AggregateRequest(db, coll);
        req.setPipeline(List.of());
        req.setDirtyRead(true);
        return req;
    }

    @SuppressWarnings("unchecked")
    private LinkedBlockingQueue<UUID> queue() throws NoSuchFieldException, IllegalAccessException {
        return (LinkedBlockingQueue<UUID>) TestUtils.getPrivateField(manager, "dirtyQueue", LinkedBlockingQueue.class);
    }

    private void registerProjectColl() {
        manager.register(UUID.randomUUID(), dirtyRequest("project", "coll"), "hash");
    }

    @Test
    public void register_returnsNonNullListenId() {
        final var listenId = manager.register(UUID.randomUUID(), dirtyRequest("project", "coll"), "hash");

        assertNotNull(listenId);
    }

    @Test
    public void register_registrationIsRetrievable() {
        final var clientId = UUID.randomUUID();
        final var listenId = manager.register(clientId, dirtyRequest("project", "coll"), "hash");

        final var reg = manager.getRegistration(listenId);

        assertNotNull(reg);
        assertEquals(listenId, reg.listenId());
        assertEquals(clientId, reg.clientId());
        assertEquals("hash", reg.lastHash().get());
    }

    @Test
    public void unregister_existingListen_returnsTrue() {
        final var listenId = manager.register(UUID.randomUUID(), dirtyRequest("project", "coll"), "hash");

        assertTrue(manager.unregister(listenId));
    }

    @Test
    public void unregister_nonExistentListen_returnsFalse() {
        assertFalse(manager.unregister(UUID.randomUUID()));
    }

    @Test
    public void unregister_registrationIsGone() {
        final var listenId = manager.register(UUID.randomUUID(), dirtyRequest("project", "coll"), "hash");
        manager.unregister(listenId);

        assertNull(manager.getRegistration(listenId));
    }

    @Test
    public void unregisterAllForClient_removesOnlyThatClientsRegistrations() {
        final var clientA = UUID.randomUUID();
        final var clientB = UUID.randomUUID();
        final var idA1 = manager.register(clientA, dirtyRequest("project", "coll"), "hash");
        final var idA2 = manager.register(clientA, dirtyRequest("project", "other"), "hash");
        final var idB = manager.register(clientB, dirtyRequest("project", "coll"), "hash");

        manager.unregisterAllForClient(clientA);

        assertNull(manager.getRegistration(idA1));
        assertNull(manager.getRegistration(idA2));
        assertNotNull(manager.getRegistration(idB));
    }

    @Test
    public void endAllForCollection_removesOnlyThatCollectionsRegistrations() {
        final var clientA = UUID.randomUUID();
        final var clientB = UUID.randomUUID();
        final var idA = manager.register(clientA, dirtyRequest("project", "coll"), "hash");
        final var idB = manager.register(clientB, dirtyRequest("project", "other"), "hash");

        manager.endAllForCollection("project", "coll", ListenManager.COLLECTION_DROPPED);

        assertNull(manager.getRegistration(idA));
        assertNotNull(manager.getRegistration(idB));
    }

    @Test
    public void endAllForCollection_emptyCollection_doesNotThrow() {
        assertDoesNotThrow(
                () -> manager.endAllForCollection("project", "nonexistent", ListenManager.COLLECTION_DROPPED));
    }

    @Test
    public void endAllForProject_removesAllCollectionsInProject() {
        final var client = UUID.randomUUID();
        final var idA = manager.register(client, dirtyRequest("myProject", "coll1"), "hash");
        final var idB = manager.register(client, dirtyRequest("myProject", "coll2"), "hash");
        final var idC = manager.register(client, dirtyRequest("other", "coll1"), "hash");

        manager.endAllForProject("myProject", ListenManager.PROJECT_DROPPED);

        assertNull(manager.getRegistration(idA));
        assertNull(manager.getRegistration(idB));
        assertNotNull(manager.getRegistration(idC));
    }

    @Test
    public void endAllForProject_emptyProject_doesNotThrow() {
        assertDoesNotThrow(() -> manager.endAllForProject("nonexistent", ListenManager.PROJECT_DROPPED));
    }

    @Test
    public void end_unknownListen_returnsFalse() {
        assertFalse(manager.end(UUID.randomUUID(), ListenManager.COLLECTION_DROPPED));
    }

    @Test
    public void end_twice_returnsFalseTheSecondTime() {
        final var listenId = manager.register(UUID.randomUUID(), dirtyRequest("project", "coll"), "hash");

        assertTrue(manager.end(listenId, ListenManager.COLLECTION_DROPPED));
        assertFalse(manager.end(listenId, ListenManager.PROJECT_DROPPED));
        assertNull(manager.getRegistration(listenId));
    }

    @Test
    public void markDirty_noListens_doesNotThrow() {
        assertDoesNotThrow(() -> manager.markDirty("project", "coll"));
    }

    @Test
    public void startAndStopWorkers_doesNotThrow() {
        assertDoesNotThrow(() -> {
            manager.startWorkers();
            manager.stopWorkers();
        });
    }

    @Test
    public void getRegistration_nullAfterStopWorkers() {
        final var listenId = manager.register(UUID.randomUUID(), dirtyRequest("project", "coll"), "hash");
        manager.stopWorkers();

        assertNull(manager.getRegistration(listenId));
    }

    @Test
    public void aRootBatchEnqueuesOnlyOnClose() throws Exception {
        registerProjectColl();
        final var batch = manager.openBatch(List.of());
        batch.markDirty("project", "coll");
        batch.markDirty("project", "coll");
        assertEquals(0, queue().size());

        batch.close();

        assertEquals(1, queue().size());
    }

    @Test
    public void test_closing_a_nested_batch_does_not_flush_its_root() throws Exception {
        registerProjectColl();
        try (var root = manager.openBatch(List.of())) {
            root.markDirty("project", "coll");
            final var nested = root.nest(List.of());
            nested.markDirty("project", "coll");

            nested.close();

            assertEquals(0, queue().size(), "the nested batch must not end the deferral its root owns");
        }

        assertEquals(1, queue().size());
    }

    @Test
    public void aNestedBatchMergesIntoItsRoot() throws Exception {
        registerProjectColl();
        manager.register(UUID.randomUUID(), dirtyRequest("other", "coll"), "hash");
        try (var root = manager.openBatch(List.of())) {
            root.markDirty("project", "coll");
            try (var nested = root.nest(List.of())) {
                nested.markDirty("other", "coll");
                try (var deeper = nested.nest(List.of())) {
                    deeper.markDirty("project", "coll");
                }
            }
            assertEquals(0, queue().size());
        }

        assertEquals(2, queue().size(), "the nested batch must hand its marks to the root rather than drop them");
    }

    @Test
    public void test_a_batch_opened_within_another_nests_into_it() throws Exception {
        registerProjectColl();
        try (var root = manager.openBatch(List.of())) {
            try (var within = manager.openBatch(root, List.of())) {
                within.markDirty("project", "coll");
            }
            assertEquals(0, queue().size(), "a batch opened within a batch must merge into it");
        }

        assertEquals(1, queue().size());
    }

    @Test
    public void test_a_batch_opened_within_the_manager_is_a_root() throws Exception {
        registerProjectColl();
        try (var batch = manager.openBatch(manager, List.of())) {
            batch.markDirty("project", "coll");
            assertEquals(0, queue().size());
        }

        assertEquals(1, queue().size());
    }

    @Test
    public void test_closing_a_batch_twice_enqueues_once() throws Exception {
        registerProjectColl();
        final var batch = manager.openBatch(List.of());
        batch.markDirty("project", "coll");
        batch.close();
        queue().clear();

        assertDoesNotThrow(batch::close);

        assertEquals(0, queue().size());
    }

    @Test
    public void test_a_closed_batch_marks_immediately() throws Exception {
        registerProjectColl();
        final var batch = manager.openBatch(List.of());
        final var nested = batch.nest(List.of());
        batch.close();

        nested.markDirty("project", "coll");

        assertEquals(1, queue().size(), "a mark landing after the root closed has no flush left to wait for");
    }

    @Test
    public void test_nesting_into_a_closed_batch_opens_a_fresh_root() throws Exception {
        registerProjectColl();
        final var batch = manager.openBatch(List.of());
        batch.close();

        try (var fresh = batch.nest(List.of())) {
            fresh.markDirty("project", "coll");
            assertEquals(0, queue().size());
        }

        assertEquals(1, queue().size(), "the fresh root flushes on its own close");
    }

    @Test
    public void anImmediateMarkDirtyEnqueuesAtOnce() throws Exception {
        registerProjectColl();
        try (var ignored = manager.openBatch(List.of())) {
            manager.markDirty("project", "coll");

            assertEquals(1, queue().size(), "a mark that does not go through a batch is not deferred by one");
        }
    }

    @Test
    public void test_a_burst_of_writes_enqueues_one_run() throws Exception {
        registerProjectColl();

        for (var i = 0; i < 100; i++) {
            manager.markDirty("project", "coll");
        }

        assertEquals(1, queue().size(), "a write burst must collapse to a single queued re-run");
    }

    @Test
    public void test_identical_registrations_share_one_queued_run() throws Exception {
        registerProjectColl();
        registerProjectColl();

        for (var i = 0; i < 50; i++) {
            manager.markDirty("project", "coll");
        }

        assertEquals(1, queue().size());
    }

    @Test
    public void test_a_write_after_the_marker_is_cleared_queues_again() throws Exception {
        final var listenId = manager.register(UUID.randomUUID(), dirtyRequest("project", "coll"), "hash");
        manager.markDirty("project", "coll");
        assertEquals(1, queue().size());

        final var taken = queue().take();
        assertEquals(manager.getRegistration(listenId).groupId(), taken);
        final var dequeued = ListenManager.class.getDeclaredMethod("dequeued", UUID.class);
        dequeued.setAccessible(true);
        dequeued.invoke(manager, taken);

        manager.markDirty("project", "coll");

        assertEquals(1, queue().size(), "a write landing after the marker is cleared must queue another run");
    }

    @Test
    public void test_a_write_while_still_queued_does_not_double_enqueue() throws Exception {
        registerProjectColl();

        manager.markDirty("project", "coll");
        manager.markDirty("project", "coll");

        assertEquals(1, queue().size());
    }

    @Test
    public void test_unrelated_collection_is_not_queued() throws Exception {
        registerProjectColl();

        manager.markDirty("project", "other");

        assertEquals(0, queue().size());
    }

    @Test
    public void test_a_transactional_commit_notifies_once_with_the_final_state() throws Exception {
        registerProjectColl();

        try (var batch = manager.openBatch(List.of())) {
            for (var i = 0; i < 5; i++) {
                batch.markDirty("project", "coll");
            }
            assertEquals(0, queue().size(), "a re-run queued mid-commit would hash a result holding some of the"
                    + " transaction's ops and not others");
        }

        assertEquals(1, queue().size(), "the commit notifies once, after every op has been applied");
    }

    @Test
    public void test_a_batch_does_not_hold_back_another_thread() throws Exception {
        registerProjectColl();
        try (var ignored = manager.openBatch(List.of())) {
            final var writer = new Thread(() -> manager.markDirty("project", "coll"));
            writer.start();
            writer.join(5_000L);

            assertEquals(1, queue().size(), "a standalone write on another thread must notify immediately");
        }
    }
}
