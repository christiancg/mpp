package org.ccg.mpp.fs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.bckg_ops.BackgroundTaskManager;
import org.ccg.mpp.bckg_ops.PendingIndexWrites;
import org.ccg.mpp.bckg_ops.events.BulkDocumentEvent;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.DeleteOperationHelper;
import org.ccg.mpp.ops.SaveOperationHelper;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.DeleteRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class PendingMarkBeforeWriteTest {
    private static final String ID = "marked";
    private static final String OTHER = "other";
    private static final String DIRTY_KEY = TestGlobals.PROJECT + Globals.COLL_IDENTIFIER_SEPARATOR + TestGlobals.COLL;

    private final PendingIndexWrites pending = IocContainer.get(PendingIndexWrites.class);
    private final FileSystem fs = IocContainer.get(FileSystem.class);
    private final Cache cache = IocContainer.get(Cache.class);
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private BackgroundTaskManager originalSaveTaskManager;
    private BackgroundTaskManager stubTaskManager;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        originalSaveTaskManager = TestUtils.getPrivateStaticField(SaveOperationHelper.class, "taskManager",
                BackgroundTaskManager.class);
        stubTaskManager = new BackgroundTaskManager();
        TestUtils.setPrivateStaticField(SaveOperationHelper.class, "taskManager", stubTaskManager);
    }

    @AfterEach
    public void tearDown() throws Exception {
        writer.shutdownNow();
        TestUtils.setPrivateStaticField(SaveOperationHelper.class, "taskManager", originalSaveTaskManager);
        pending.clearCollection(TestGlobals.PROJECT, TestGlobals.COLL);
        fs.indexMarkers().clearDirty(TestGlobals.PROJECT, TestGlobals.COLL);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static JsonObject document(String id, String value) {
        final var object = new JsonObject();
        object.addProperty(Globals.PK_FIELD, id);
        object.addProperty("v", value);
        return object;
    }

    private static SaveRequest saveOf(String id, String value) {
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocument(document(id, value));
        request.set_id(id);
        return request;
    }

    private static DeleteRequest deleteOfTheMarkedId() {
        final var request = new DeleteRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.set_id(ID);
        return request;
    }

    private static File pageZero() {
        return new File(TestGlobals.PATH + File.separator + TestGlobals.PROJECT + File.separator + TestGlobals.COLL,
                TestGlobals.COLL + Globals.FILE_PAGE_SEPARATOR + 0L + Globals.PAGE_FILE_EXTENSION);
    }

    private void assertMarkedWhileThePageWriteIsBlocked(Callable<?> write) throws Exception {
        final var pageLock = FileLocks.lockFor(pageZero()).writeLock();
        pageLock.lock();
        final Future<?> running;
        try {
            running = writer.submit(write);
            waitUntilPending();
            assertTrue(pending.idsFor(TestGlobals.PROJECT, TestGlobals.COLL).contains(ID),
                    "the id must be pending before its page write can land");
            assertFalse(TestUtils.dirtyIndexCollections().contains(DIRTY_KEY),
                    "a logged write writes no index-dirty marker: its log record is what startup replays");
            assertFalse(running.isDone(), "the write must still be blocked on the page");
        } finally {
            pageLock.unlock();
        }
        running.get(10, TimeUnit.SECONDS);
    }

    @SuppressWarnings("BusyWait")
    private void waitUntilPending() throws InterruptedException {
        final var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!pending.idsFor(TestGlobals.PROJECT, TestGlobals.COLL).contains(ID) && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
    }

    private void replacePageZeroWithADirectory() {
        assertTrue(pageZero().delete(), "page 0 must exist before it is replaced");
        assertTrue(pageZero().mkdir(), "page 0 must become unwritable for this test to inject a failure");
    }

    @Test
    public void test_a_save_marks_the_id_before_the_page_write() throws Exception {
        assertMarkedWhileThePageWriteIsBlocked(() -> SaveOperationHelper.executeSave(saveOf(ID, "new")));
    }

    @Test
    public void test_an_update_marks_before_the_page_write() throws Exception {
        SaveOperationHelper.executeSave(saveOf(ID, "old"));
        pending.clearCollection(TestGlobals.PROJECT, TestGlobals.COLL);

        assertMarkedWhileThePageWriteIsBlocked(() -> SaveOperationHelper.executeSave(saveOf(ID, "new")));
    }

    @Test
    public void test_a_delete_marks_before_the_page_write() throws Exception {
        SaveOperationHelper.executeSave(saveOf(ID, "old"));
        pending.clearCollection(TestGlobals.PROJECT, TestGlobals.COLL);

        assertMarkedWhileThePageWriteIsBlocked(() -> DeleteOperationHelper.executeDelete(deleteOfTheMarkedId()));
    }

    @Test
    public void test_a_failed_save_leaves_nothing_pending() {
        replacePageZeroWithADirectory();

        assertThrows(Exception.class, () -> SaveOperationHelper.executeSave(saveOf(ID, "new")));

        assertFalse(pending.idsFor(TestGlobals.PROJECT, TestGlobals.COLL).contains(ID));
        assertFalse(TestUtils.dirtyIndexCollections().contains(DIRTY_KEY),
                "a write that never landed must not leave a REINDEX warning behind");
    }

    @Test
    public void test_a_failed_delete_leaves_nothing_pending() throws Exception {
        SaveOperationHelper.executeSave(saveOf(ID, "old"));
        pending.clearCollection(TestGlobals.PROJECT, TestGlobals.COLL);
        fs.indexMarkers().clearDirty(TestGlobals.PROJECT, TestGlobals.COLL);
        cache.evictCollection(TestGlobals.PROJECT, TestGlobals.COLL);
        replacePageZeroWithADirectory();

        assertThrows(Exception.class, () -> DeleteOperationHelper.executeDelete(deleteOfTheMarkedId()));

        assertFalse(pending.idsFor(TestGlobals.PROJECT, TestGlobals.COLL).contains(ID));
    }

    @Test
    public void test_a_bulk_save_marks_every_id_once() throws Exception {
        SaveOperationHelper.executeSave(saveOf(OTHER, "old"));
        pending.clearCollection(TestGlobals.PROJECT, TestGlobals.COLL);
        final var bulk = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        bulk.setDocuments(List.of(document(ID, "new"), document(OTHER, "new")));

        SaveOperationHelper.executeBulkSave(bulk);

        final var queue = TestUtils.queuedBackgroundEvents(stubTaskManager);
        final var events = queue.stream().filter(BulkDocumentEvent.class::isInstance).map(BulkDocumentEvent.class::cast)
                .toList();
        assertEquals(1, events.size());
        final var event = events.getFirst();
        pending.clear(TestGlobals.PROJECT, TestGlobals.COLL, List.of(ID, OTHER), event.getPendingGeneration());
        assertTrue(pending.idsFor(TestGlobals.PROJECT, TestGlobals.COLL).isEmpty(),
                "an id marked twice stays pending after its one index event, keeping reads on the slow path");
    }

    @Test
    public void test_a_bulk_save_that_lands_nothing_leaves_nothing_pending() {
        replacePageZeroWithADirectory();
        final var bulk = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        bulk.setDocuments(List.of(document(ID, "new"), document(OTHER, "new")));

        assertThrows(Exception.class, () -> SaveOperationHelper.executeBulkSave(bulk));

        assertTrue(pending.idsFor(TestGlobals.PROJECT, TestGlobals.COLL).isEmpty());
    }
}
