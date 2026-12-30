package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.ccg.mpp.bckg_ops.BackgroundTaskManager;
import org.ccg.mpp.bckg_ops.PendingIndexWrites;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.PkIndexEntry;
import org.ccg.mpp.data.admin.AdminPageEntry;
import org.ccg.mpp.data.admin.AdminTransactionEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.SaveOperationHelper;
import org.ccg.mpp.ops.admin.PageOccupancyReconciler;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class PageOccupancyReconcilerTest {
    private static final String KEPT = "a";
    private static final String ORPHAN = "orphan";
    private static final String ORPHAN_RECORD = "{\"_id\":\"orphan\",\"payload\":\"left by a crash\"}\n";
    private final Cache cache = IocContainer.get(Cache.class);
    private final FileSystem fs = IocContainer.get(FileSystem.class);
    private final PendingIndexWrites pendingIndexWrites = IocContainer.get(PendingIndexWrites.class);
    private BackgroundTaskManager originalTaskManager;
    private BackgroundTaskManager stubTaskManager;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
    }

    @AfterEach
    public void tearDown() throws Exception {
        if (originalTaskManager != null) {
            TestUtils.setPrivateStaticField(PageOccupancyReconciler.class, "taskManager", originalTaskManager);
            pendingIndexWrites.clearCollection(TestGlobals.PROJECT, TestGlobals.COLL);
        }
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private void save(String id) throws Exception {
        final var object = new JsonObject();
        object.addProperty(Globals.PK_FIELD, id);
        object.addProperty("payload", "value-" + id);
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocument(object);
        request.set_id(id);
        assertNotNull(SaveOperationHelper.executeSave(request));
    }

    private AdminPageEntry row(long page) {
        final var rows = cache.getAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL);
        return rows == null ? null : rows.stream().filter(r -> r.getPage() == page).findFirst().orElse(null);
    }

    private AdminPageEntry existingRow(long page) {
        final var found = row(page);
        assertNotNull(found, "page " + page + " has no row");
        return found;
    }

    private long firstPageFileLength() throws Exception {
        return fs.pageFileLengths(TestGlobals.PROJECT, TestGlobals.COLL).get(0L);
    }

    private File persistedRowsFolder() {
        final var pagesCollName = String.format(Globals.ADMIN_PAGES_PER_COLLECTION_NAME, TestGlobals.PROJECT,
                TestGlobals.COLL);
        return new File(TestGlobals.PATH + Globals.FILE_SEPARATOR + Globals.ADMIN_PROJECT_NAME + Globals.FILE_SEPARATOR
                + Globals.ADMIN_PAGES_FOLDER + Globals.FILE_SEPARATOR + pagesCollName);
    }

    @Test
    public void test_missing_row_for_a_page_file_is_rebuilt() throws Exception {
        save("a");
        save("b");
        cache.removeAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL);

        assertTrue(PageOccupancyReconciler.reconcile(TestGlobals.PROJECT, TestGlobals.COLL));

        final var rebuilt = row(0);
        assertNotNull(rebuilt);
        assertEquals(2, rebuilt.getDocumentCount());
        assertEquals(firstPageFileLength(), rebuilt.getSizeBytes());
        final var files = persistedRowsFolder().listFiles((_, name) -> name.endsWith(Globals.PAGE_FILE_EXTENSION));
        assertNotNull(files);
        assertTrue(files.length > 0, "the rebuilt row must reach disk, not only the cache");
    }

    @Test
    public void test_row_with_wrong_size_is_corrected() throws Exception {
        save("a");
        existingRow(0).setSizeBytes(1L);

        assertTrue(PageOccupancyReconciler.reconcile(TestGlobals.PROJECT, TestGlobals.COLL));

        assertEquals(firstPageFileLength(), existingRow(0).getSizeBytes());
        assertEquals(1, existingRow(0).getDocumentCount());
    }

    @Test
    public void test_row_for_a_page_file_that_no_longer_exists_is_emptied() throws Exception {
        save("a");
        final var phantom = new AdminPageEntry(TestGlobals.PROJECT, TestGlobals.COLL, 9L);
        phantom.setDocumentCount(3);
        phantom.setSizeBytes(500L);
        cache.addAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL, phantom);

        assertTrue(PageOccupancyReconciler.reconcile(TestGlobals.PROJECT, TestGlobals.COLL));

        assertEquals(0, existingRow(9).getDocumentCount());
        assertEquals(0L, existingRow(9).getSizeBytes());
    }

    @Test
    public void test_consistent_collection_is_not_rewritten() throws Exception {
        save("a");
        cache.removeAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL);
        assertTrue(PageOccupancyReconciler.reconcile(TestGlobals.PROJECT, TestGlobals.COLL));

        assertFalse(PageOccupancyReconciler.reconcile(TestGlobals.PROJECT, TestGlobals.COLL));
    }

    @Test
    public void test_rows_record_live_bytes_not_the_file_length() throws Exception {
        save("a");
        save("b");
        save("c");
        final var removed = fs.readWholePkIndexFile(TestGlobals.PROJECT, TestGlobals.COLL).stream()
                .filter(pk -> pk.getValue().equals("b")).findFirst().orElseThrow();
        fs.deleteFromCollection(removed);
        cache.removeAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL);

        assertTrue(PageOccupancyReconciler.reconcile(TestGlobals.PROJECT, TestGlobals.COLL));

        assertEquals(firstPageFileLength() - removed.getLength(), existingRow(0).getSizeBytes(),
                "a hole is dead space: the row counts only the records the primary-key index names");
        assertEquals(2, existingRow(0).getDocumentCount());
    }

    @Test
    public void test_an_empty_page_file_with_no_row_gets_an_empty_row() throws Exception {
        save("a");
        final var page = new File(persistedRowsFolder().getParentFile().getParentFile().getParentFile(),
                TestGlobals.PROJECT + Globals.FILE_SEPARATOR + TestGlobals.COLL + Globals.FILE_SEPARATOR
                        + TestGlobals.COLL + "-1" + Globals.PAGE_FILE_EXTENSION);
        Files.createFile(page.toPath());

        assertTrue(PageOccupancyReconciler.reconcile(TestGlobals.PROJECT, TestGlobals.COLL));

        assertEquals(0, existingRow(1).getDocumentCount());
        assertEquals(0L, existingRow(1).getSizeBytes());
        assertFalse(PageOccupancyReconciler.reconcile(TestGlobals.PROJECT, TestGlobals.COLL));
    }

    @Test
    public void test_an_empty_collection_needs_nothing() throws Exception {
        assertFalse(PageOccupancyReconciler.reconcile(TestGlobals.PROJECT, TestGlobals.COLL));
    }

    @Test
    public void test_reconcile_all_covers_every_registered_collection() throws Exception {
        save("a");
        cache.removeAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL);

        PageOccupancyReconciler.reconcileAll();

        assertNotNull(row(0));
        assertEquals(firstPageFileLength(), existingRow(0).getSizeBytes());
    }

    private static Map<Long, Long> liveBytesByPage(List<PkIndexEntry> rows) {
        final var byPage = new TreeMap<Long, Long>();
        rows.forEach(pk -> byPage.merge(pk.getPage(), pk.getLength(), Long::sum));
        return byPage;
    }

    private Map<Long, Long> adminTransactionRowSizes() {
        final var byPage = new TreeMap<Long, Long>();
        cache.getAdminPageEntries(Globals.ADMIN_PROJECT_NAME, Globals.ADMIN_TRANSACTIONS_COLLECTION_NAME)
                .forEach(row -> byPage.put(row.getPage(), row.getSizeBytes()));
        return byPage;
    }

    private static void saveOutcomeMarker(String outcome) throws Exception {
        final var payload = new JsonObject();
        payload.addProperty("outcome", outcome);
        AdminOperationHelper.saveTransactionOp(AdminTransactionEntry.marker(UUID.randomUUID().toString(),
                AdminTransactionEntry.MARKER_OUTCOME, AdminTransactionEntry.OP_TYPE_TRANSACTION_OUTCOME, payload));
    }

    @Test
    public void test_admin_rows_are_rebuilt_at_startup() throws Exception {
        final var collName = Globals.ADMIN_TRANSACTIONS_COLLECTION_NAME;
        saveOutcomeMarker("committed");
        cache.getAdminPageEntries(Globals.ADMIN_PROJECT_NAME, collName).forEach(stale -> {
            stale.setSizeBytes(0L);
            stale.setDocumentCount(0);
        });

        PageOccupancyReconciler.reconcileAll();

        final var live = fs.readWholePkIndexFile(Globals.ADMIN_PROJECT_NAME, collName);
        assertEquals(liveBytesByPage(live), adminTransactionRowSizes());
        assertEquals(live.size(), cache.getAdminPageEntries(Globals.ADMIN_PROJECT_NAME, collName).stream()
                .mapToInt(AdminPageEntry::getDocumentCount).sum());
        assertFalse(PageOccupancyReconciler.reconcileAdminRows(collName), "the rebuilt rows agree");
    }

    @Test
    public void test_admin_rows_whose_sizes_agree_but_counts_do_not_are_rebuilt() throws Exception {
        final var collName = Globals.ADMIN_TRANSACTIONS_COLLECTION_NAME;
        saveOutcomeMarker("aborted");
        final var row = cache.getAdminPageEntries(Globals.ADMIN_PROJECT_NAME, collName).getFirst();
        row.setDocumentCount(row.getDocumentCount() + 1);

        assertTrue(PageOccupancyReconciler.reconcileAdminRows(collName));

        assertEquals(fs.readWholePkIndexFile(Globals.ADMIN_PROJECT_NAME, collName).size(), row.getDocumentCount());
    }

    @Test
    public void test_user_rows_whose_sizes_agree_but_counts_do_not_are_rebuilt() throws Exception {
        save("counted");
        final var row = cache.getAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL).getFirst();
        row.setDocumentCount(row.getDocumentCount() + 1);

        assertTrue(PageOccupancyReconciler.reconcile(TestGlobals.PROJECT, TestGlobals.COLL));

        assertEquals(fs.readWholePkIndexFile(TestGlobals.PROJECT, TestGlobals.COLL).size(),
                cache.getAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL).getFirst().getDocumentCount());
    }

    private File firstUserPage() {
        return new File(TestGlobals.PATH + Globals.FILE_SEPARATOR + TestGlobals.PROJECT + Globals.FILE_SEPARATOR
                + TestGlobals.COLL + Globals.FILE_SEPARATOR + TestGlobals.COLL + "-0.dat");
    }

    @Test
    public void test_a_torn_page_tail_is_healed_so_the_next_insert_is_visible_to_a_scan() throws Exception {
        save("before");
        Files.writeString(firstUserPage().toPath(), "{\"_id\":\"torn\",\"pay", StandardOpenOption.APPEND);

        PageOccupancyReconciler.reconcile(TestGlobals.PROJECT, TestGlobals.COLL);
        cache.evictCollection(TestGlobals.PROJECT, TestGlobals.COLL);
        save("after");
        cache.evictCollection(TestGlobals.PROJECT, TestGlobals.COLL);

        final var scanned = cache.getWholeCollection(TestGlobals.PROJECT, TestGlobals.COLL);
        assertTrue(scanned.containsKey("before"));
        assertTrue(scanned.containsKey("after"), "an insert after the heal must not share a line with torn bytes");
        assertFalse(scanned.containsKey("torn"));
        assertEquals(firstUserPage().length(), existingRow(0).getSizeBytes());
    }

    private void stubTheTaskManager() throws Exception {
        originalTaskManager = TestUtils.getPrivateStaticField(PageOccupancyReconciler.class, "taskManager",
                BackgroundTaskManager.class);
        stubTaskManager = new BackgroundTaskManager();
        TestUtils.setPrivateStaticField(PageOccupancyReconciler.class, "taskManager", stubTaskManager);
    }

    private void leaveAnUnindexedRecord() throws Exception {
        Files.writeString(firstUserPage().toPath(), ORPHAN_RECORD, StandardCharsets.UTF_8, StandardOpenOption.APPEND);
    }

    private AdminPageEntry firstPageRow() {
        return cache.getAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL).stream().filter(r -> r.getPage() == 0)
                .findFirst().orElseThrow();
    }

    @Test
    public void test_an_unindexed_record_is_adopted_and_answered_by_find_by_id() throws Exception {
        stubTheTaskManager();
        save(KEPT);
        leaveAnUnindexedRecord();

        assertTrue(PageOccupancyReconciler.reconcile(TestGlobals.PROJECT, TestGlobals.COLL));
        cache.evictCollection(TestGlobals.PROJECT, TestGlobals.COLL);

        final var pkIds = fs.readWholePkIndexFile(TestGlobals.PROJECT, TestGlobals.COLL).stream()
                .map(PkIndexEntry::getValue).sorted().toList();
        assertEquals(List.of(KEPT, ORPHAN), pkIds);
        final var whole = cache.getWholeCollection(TestGlobals.PROJECT, TestGlobals.COLL);
        assertEquals(2, whole.size());
        assertEquals("left by a crash", whole.get(ORPHAN).getData().get("payload").asJsonString().getValue());
    }

    @Test
    public void test_an_adopted_record_is_pending_and_queued_for_its_indexes_with_no_page_delta() throws Exception {
        stubTheTaskManager();
        save(KEPT);
        leaveAnUnindexedRecord();

        PageOccupancyReconciler.reconcile(TestGlobals.PROJECT, TestGlobals.COLL);

        assertTrue(pendingIndexWrites.idsFor(TestGlobals.PROJECT, TestGlobals.COLL).contains(ORPHAN),
                "an index-backed read must re-derive the adopted record before the worker indexes it");
        final var repairs = QueuedRepairs.of(stubTaskManager);
        assertEquals(1, repairs.size());
        assertEquals(List.of(ORPHAN), repairs.getFirst().getIds(),
                "the reconcile already counts the record, so only its index work is queued, never a page delta");
    }

    @Test
    public void test_rows_are_rebuilt_after_an_adoption_even_when_their_sizes_already_agree() throws Exception {
        stubTheTaskManager();
        save(KEPT);
        leaveAnUnindexedRecord();
        firstPageRow().setSizeBytes(firstUserPage().length());

        assertTrue(PageOccupancyReconciler.reconcile(TestGlobals.PROJECT, TestGlobals.COLL));

        assertEquals(2, firstPageRow().getDocumentCount());
        assertEquals(firstUserPage().length(), firstPageRow().getSizeBytes());
    }

    @Test
    public void test_nothing_is_queued_when_nothing_was_adopted() throws Exception {
        stubTheTaskManager();
        save(KEPT);

        PageOccupancyReconciler.reconcile(TestGlobals.PROJECT, TestGlobals.COLL);

        assertTrue(QueuedRepairs.of(stubTaskManager).isEmpty());
    }
}
