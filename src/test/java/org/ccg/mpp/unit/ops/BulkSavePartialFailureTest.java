package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.Set;
import org.ccg.mpp.bckg_ops.BackgroundTaskManager;
import org.ccg.mpp.bckg_ops.PendingIndexWrites;
import org.ccg.mpp.bckg_ops.events.BulkDocumentEvent;
import org.ccg.mpp.bckg_ops.events.DocumentRef;
import org.ccg.mpp.bckg_ops.events.Event;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.PkIndexEntry;
import org.ccg.mpp.data.admin.AdminPageEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ex.PartialBulkSaveException;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.SaveOperationHelper;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The update half of a bulk save is durable before the insert half runs. When the insert half fails,
 * whatever committed must still reach the cache, the pending-write overlay and the background index
 * event, or the collection answers reads with a document the page no longer holds and the field index
 * keeps mapping the superseded value with nothing to warn the operator.
 */
public class BulkSavePartialFailureTest {
    private static final String UPDATED_ID = "u1";
    private static final String INSERTED_ID = "i1";
    private static final String KEPT_ID = "kept";
    private static final String FAILING_ID = "failing";
    private static final String VALUE_FIELD = "v";

    private Cache cache;
    private ResourceLocking locks;
    private PendingIndexWrites pending;
    private FileSystem fileSystem;
    private BackgroundTaskManager stubTaskManager;
    private BackgroundTaskManager originalTaskManager;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        cache = IocContainer.get(Cache.class);
        locks = IocContainer.get(ResourceLocking.class);
        pending = IocContainer.get(PendingIndexWrites.class);
        fileSystem = IocContainer.get(FileSystem.class);
        originalTaskManager = TestUtils.getPrivateStaticField(SaveOperationHelper.class, "taskManager",
                BackgroundTaskManager.class);
        stubTaskManager = new BackgroundTaskManager();
        TestUtils.setPrivateStaticField(SaveOperationHelper.class, "taskManager", stubTaskManager);
        locks.lock(TestGlobals.PROJECT, TestGlobals.COLL);
    }

    @AfterEach
    public void tearDown() throws Exception {
        locks.release(TestGlobals.PROJECT, TestGlobals.COLL);
        TestUtils.setPrivateStaticField(SaveOperationHelper.class, "taskManager", originalTaskManager);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static JsonObject document(String id, String value) {
        final var object = new JsonObject();
        object.addProperty(Globals.PK_FIELD, id);
        object.addProperty(VALUE_FIELD, value);
        return object;
    }

    private static File pageFile(long page) {
        return new File(TestGlobals.PATH + File.separator + TestGlobals.PROJECT + File.separator + TestGlobals.COLL,
                TestGlobals.COLL + Globals.FILE_PAGE_SEPARATOR + page + Globals.PAGE_FILE_EXTENSION);
    }

    private static BulkSaveRequest bulk(JsonObject... objects) {
        final var bulk = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        bulk.setDocuments(List.of(objects));
        return bulk;
    }

    private void saveTheDocumentTheBulkWillUpdate() throws Exception {
        final var save = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        save.setDocument(document(UPDATED_ID, "old"));
        save.set_id(UPDATED_ID);
        assertNotNull(SaveOperationHelper.executeSave(save));
        pending.clear(TestGlobals.PROJECT, TestGlobals.COLL, UPDATED_ID, 0L);
        TestUtils.discardQueuedBackgroundEvents(stubTaskManager);
    }

    private void blockThePageTheInsertHalfWillTarget() {
        final var firstPage = cache.getAdminPageEntry(TestGlobals.PROJECT, TestGlobals.COLL, 0);
        assertNotNull(firstPage, "the first save must have recorded page metadata");
        firstPage.setSizeBytes(Configuration.getInstance().getMaxPageBytes());
        assertTrue(pageFile(1).mkdirs(), "the test needs the page the insert half selects to be unwritable");
    }

    private void seedTheDocumentsTheBulkWillUpdate() throws Exception {
        final var kept = DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, document(KEPT_ID, "old"));
        kept.setPage(0);
        fileSystem.insertIntoCollection(kept);
        final var failing = DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, document(FAILING_ID, "old"));
        failing.setPage(1);
        fileSystem.insertIntoCollection(failing);
    }

    private void blockThePageTheSecondUpdateWillTarget() {
        assertTrue(pageFile(1).delete(), "the seeded page must exist before it is replaced");
        assertTrue(pageFile(1).mkdir(), "the second entry's page must be unwritable for this test to inject a failure");
    }

    private List<Event> taskQueue() throws Exception {
        return TestUtils.queuedBackgroundEvents(stubTaskManager);
    }

    private List<BulkDocumentEvent> queuedBulkEvents() throws Exception {
        return taskQueue().stream().filter(BulkDocumentEvent.class::isInstance).map(BulkDocumentEvent.class::cast)
                .toList();
    }

    private static List<String> idsOf(List<DocumentRef> entries) {
        return entries.stream().map(DocumentRef::id).toList();
    }

    private String cachedValueOf(String id) throws Exception {
        final var entries = cache.getEntriesByIds(TestGlobals.PROJECT, TestGlobals.COLL, Set.of(id));
        assertEquals(1, entries.size(), "the collection must still hold " + id);
        return entries.getFirst().getData().get(VALUE_FIELD).asJsonString().getValue();
    }

    private String storedValueOfUpdated() throws Exception {
        final var onDisk = fileSystem.readWholeCollectionPage(TestGlobals.PROJECT, TestGlobals.COLL, 0).get(UPDATED_ID);
        assertNotNull(onDisk, "the page must still hold " + UPDATED_ID);
        return onDisk.getData().get(VALUE_FIELD).asJsonString().getValue();
    }

    @Test
    public void test_a_failed_insert_half_still_publishes_the_committed_update() throws Exception {
        saveTheDocumentTheBulkWillUpdate();
        blockThePageTheInsertHalfWillTarget();

        final var failure = assertThrows(PartialBulkSaveException.class,
                () -> SaveOperationHelper
                        .executeBulkSave(bulk(document(UPDATED_ID, "new"), document(INSERTED_ID, "x"))),
                "a bulk save whose insert half cannot write its page must surface the failure");

        final var events = queuedBulkEvents();
        assertAll(
                () -> assertEquals("new", storedValueOfUpdated(),
                        "the update half commits before the insert half runs, so it is durable either way"),
                () -> assertEquals("new", cachedValueOf(UPDATED_ID),
                        "a committed update left out of the cache is answered from the pre-update copy until eviction"),
                () -> assertTrue(pending.idsFor(TestGlobals.PROJECT, TestGlobals.COLL).contains(UPDATED_ID),
                        "without the pending mark an index-backed read trusts the entry under the superseded value"),
                () -> assertEquals(1, events.size(), "the committed update must reach background index maintenance"),
                () -> assertEquals(List.of(UPDATED_ID), idsOf(events.getFirst().getUpdated())),
                () -> assertEquals(List.of(), idsOf(events.getFirst().getInserted()),
                        "the insert half rolled its appends back, so nothing was inserted"),
                () -> assertEquals(List.of(UPDATED_ID),
                        cache.getPkIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL).stream()
                                .map(PkIndexEntry::getValue).toList(),
                        "the id the insert half could not write must not appear in the primary-key index"),
                () -> assertEquals(List.of(UPDATED_ID), failure.committed().getUpdatedIds(),
                        "the update half landed, so the caller must fire its triggers and replicate it"),
                () -> assertEquals(List.of(), failure.committed().getInsertedIds(),
                        "the insert half was truncated back, so nothing inserted may be reported as committed"));
    }

    @Test
    public void test_a_successful_bulk_save_publishes_exactly_once() throws Exception {
        saveTheDocumentTheBulkWillUpdate();

        assertNotNull(
                SaveOperationHelper.executeBulkSave(bulk(document(UPDATED_ID, "new"), document(INSERTED_ID, "x"))));

        final var events = queuedBulkEvents();
        assertEquals(1, events.size(), "the happy path must submit exactly one bulk event");
        assertEquals(List.of(UPDATED_ID), idsOf(events.getFirst().getUpdated()));
        assertEquals(List.of(INSERTED_ID), idsOf(events.getFirst().getInserted()));
        assertEquals("new", cachedValueOf(UPDATED_ID));
        assertTrue(pending.idsFor(TestGlobals.PROJECT, TestGlobals.COLL).containsAll(Set.of(UPDATED_ID, INSERTED_ID)));
    }

    @Test
    public void test_an_update_half_that_cannot_write_one_page_commits_none_of_it() throws Exception {
        seedTheDocumentsTheBulkWillUpdate();
        blockThePageTheSecondUpdateWillTarget();
        final var pageBefore = Files.readAllBytes(pageFile(0).toPath());

        final var failure = assertThrows(Exception.class,
                () -> SaveOperationHelper.executeBulkSave(bulk(document(KEPT_ID, "new"), document(FAILING_ID, "new"))),
                "a bulk save whose second update cannot write its page must surface the failure");

        assertAll(
                () -> assertFalse(failure instanceof PartialBulkSaveException,
                        "the update half commits with one pk.idx append, so nothing landed to fire triggers for"),
                () -> assertEquals("old", cachedValueOf(KEPT_ID), "the entry before the failing one never committed"),
                () -> assertArrayEquals(pageBefore, Files.readAllBytes(pageFile(0).toPath()),
                        "its appended copy is cut back"),
                () -> assertFalse(pending.idsFor(TestGlobals.PROJECT, TestGlobals.COLL).contains(KEPT_ID)),
                () -> assertFalse(pending.idsFor(TestGlobals.PROJECT, TestGlobals.COLL).contains(FAILING_ID)),
                () -> assertTrue(queuedBulkEvents().stream().allMatch(event -> event.getUpdated().isEmpty())));
    }

    @Test
    public void test_a_failure_before_anything_landed_throws_the_original_exception() throws Exception {
        final var failing = DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, document(FAILING_ID, "old"));
        failing.setPage(1);
        fileSystem.insertIntoCollection(failing);
        blockThePageTheSecondUpdateWillTarget();

        final var failure = assertThrows(Exception.class,
                () -> SaveOperationHelper.executeBulkSave(bulk(document(FAILING_ID, "new"))));

        assertFalse(failure instanceof PartialBulkSaveException,
                "a bulk save that committed nothing has nothing to fire triggers for or replicate");
    }

    @Test
    public void test_a_failed_update_half_leaves_the_in_memory_size_alone() throws Exception {
        seedTheDocumentsTheBulkWillUpdate();
        cache.updatePageSizeInMemory(TestGlobals.PROJECT, TestGlobals.COLL, 0, pageFile(0).length());
        blockThePageTheSecondUpdateWillTarget();

        assertThrows(Exception.class, () -> SaveOperationHelper.executeBulkSave(
                bulk(document(KEPT_ID, "a value long enough to grow the page"), document(FAILING_ID, "new"))));

        final var inMemorySize = cache.getAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL).stream()
                .filter(p -> p.getPage() == 0).mapToLong(AdminPageEntry::getSizeBytes).sum();
        assertEquals(pageFile(0).length(), inMemorySize, "nothing committed, so no page size moved");
    }
}
