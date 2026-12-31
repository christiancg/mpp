package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import org.ccg.mpp.bckg_ops.events.DocumentRef;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.admin.AdminCollectionEntry;
import org.ccg.mpp.data.admin.AdminProjectEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.admin.PageRowWriteBack;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.utils.ReflectionUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class AdminOperationHelperTest {
    @Test
    public void test_a_failed_owner_write_does_not_change_the_cached_owners() throws Exception {
        final var cache = IocContainer.get(Cache.class);
        final var dbEntry = cache.getAdminProjectEntry(TestGlobals.PROJECT);
        org.junit.jupiter.api.Assumptions.assumeTrue(dbEntry != null);
        final var before = new ArrayList<>(dbEntry.getOwners());
        final var fs = IocContainer.get(org.ccg.mpp.fs.FileSystem.class);
        final var originalPath = TestUtils.getDataPath(fs);
        TestUtils.setDataPath(fs, originalPath + "/does-not-exist");
        try {
            org.junit.jupiter.api.Assertions.assertThrows(Exception.class,
                    () -> AdminOperationHelper.updateProjectOwners(TestGlobals.PROJECT, List.of("mallory")));
        } finally {
            TestUtils.setDataPath(fs, originalPath);
        }

        assertEquals(before, cache.getAdminProjectEntry(TestGlobals.PROJECT).getOwners(),
                "authorization reads the cached owners, so they may not change until the write is durable");
    }

    @Test
    public void test_an_owner_update_for_a_dropped_project_inserts_nothing() throws Exception {
        final var cache = IocContainer.get(Cache.class);
        AdminOperationHelper.deleteProjectEntry(TestGlobals.PROJECT);

        assertFalse(AdminOperationHelper.updateProjectOwners(TestGlobals.PROJECT, List.of("mallory")));
        assertNull(cache.getAdminProjectEntry(TestGlobals.PROJECT));
        assertNull(cache.getPkIndexAdminProjectEntry(TestGlobals.PROJECT));
    }

    @Test
    public void test_a_failed_index_registration_does_not_change_the_cached_index_set() throws Exception {
        final var cache = IocContainer.get(Cache.class);
        final var before = Set.copyOf(cache.getIndexesForCollection(TestGlobals.PROJECT, TestGlobals.COLL));
        final var fs = IocContainer.get(org.ccg.mpp.fs.FileSystem.class);
        final var originalPath = TestUtils.getDataPath(fs);
        TestUtils.setDataPath(fs, originalPath + "/does-not-exist");
        try {
            assertThrows(Exception.class,
                    () -> AdminOperationHelper.saveNewIndex(TestGlobals.PROJECT, TestGlobals.COLL, "unregistered"));
        } finally {
            TestUtils.setDataPath(fs, originalPath);
        }

        assertEquals(before, Set.copyOf(cache.getIndexesForCollection(TestGlobals.PROJECT, TestGlobals.COLL)));
    }

    @BeforeEach
    public void setUp() throws IOException, NoSuchFieldException, IllegalAccessException, InterruptedException {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
    }

    @AfterEach
    public void tearDown() throws NoSuchFieldException, IllegalAccessException {
        TestUtils.standardTearDown();
    }

    @Test
    public void test_bulk_update_entry_count_created_inserts_admin_page_entry() throws Exception {
        Cache cache = IocContainer.get(Cache.class);

        org.ccg.mpp.ejson.elements.JsonObject d = new org.ccg.mpp.ejson.elements.JsonObject();
        d.addProperty("foo", "bar");
        org.ccg.mpp.data.DbEntry entry = org.ccg.mpp.data.DbEntry.fromJsonObject(org.ccg.mpp.test.TestGlobals.PROJECT,
                org.ccg.mpp.test.TestGlobals.COLL, d);
        entry.set_id("entryA");
        entry.setPage(0L);

        AdminOperationHelper.bulkUpdateEntryCount(org.ccg.mpp.test.TestGlobals.PROJECT,
                org.ccg.mpp.test.TestGlobals.COLL, org.ccg.mpp.bckg_ops.events.EventType.CREATED,
                java.util.List.of(DocumentRef.of(entry)), 0L);

        final var pageEntries = cache.getAdminPageEntries(org.ccg.mpp.test.TestGlobals.PROJECT,
                org.ccg.mpp.test.TestGlobals.COLL);
        assertNotNull(pageEntries);
        final var pageZero = pageEntries.stream().filter(p -> p.getPage() == 0L).findFirst();
        assertTrue(pageZero.isPresent());
        assertEquals(1, pageZero.get().getDocumentCount());
        assertTrue(pageZero.get().getSizeBytes() > 0);
    }

    @Test
    public void test_page_metadata_written_under_admin_pages_folder() throws Exception {
        final var d = new JsonObject();
        d.addProperty("foo", "bar");
        final var entry = DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, d);
        entry.set_id("entryLayout");
        entry.setPage(0L);
        AdminOperationHelper.bulkUpdateEntryCount(TestGlobals.PROJECT, TestGlobals.COLL, EventType.CREATED,
                java.util.List.of(DocumentRef.of(entry)), 0L);
        PageRowWriteBack.flushAll();

        final var pagesCollName = String.format(Globals.ADMIN_PAGES_PER_COLLECTION_NAME, TestGlobals.PROJECT,
                TestGlobals.COLL);
        final var dataPath = Configuration.getInstance().getDataPath();
        final var nestedDir = new File(dataPath + File.separator + Globals.ADMIN_PROJECT_NAME + File.separator
                + Globals.ADMIN_PAGES_FOLDER + File.separator + pagesCollName);
        assertTrue(nestedDir.isDirectory(), "page metadata must live under admin/pages/<db>_<coll>");
        assertTrue(new File(nestedDir, pagesCollName + "-0" + Globals.PAGE_FILE_EXTENSION).exists(),
                "page metadata data file must exist inside the nested directory");

        final var flatPagesDir = new File(dataPath + File.separator + Globals.ADMIN_PROJECT_NAME + File.separator
                + "pages_" + TestGlobals.PROJECT + "_" + TestGlobals.COLL);
        assertFalse(flatPagesDir.exists(), "legacy flat admin/pages_<db>_<coll> directory must not be created");
        final var flatDir = new File(
                dataPath + File.separator + Globals.ADMIN_PROJECT_NAME + File.separator + pagesCollName);
        assertFalse(flatDir.exists(), "no flat admin/<db>_<coll> directory should be created");
    }

    @Test
    public void test_save_project_entry_creates_and_updates_with_locking() throws Exception {
        AdminProjectEntry dbEntry = new AdminProjectEntry(Globals.ADMIN_PROJECT_NAME);
        ResourceLocking locks = IocContainer.get(ResourceLocking.class);
        Cache cache = IocContainer.get(Cache.class);

        AdminOperationHelper.saveProjectEntry(dbEntry);

        final var typeToken = new ReflectionUtils.TypeToken<Map<String, ReentrantReadWriteLock>>() {
        };
        final var actualLocks = TestUtils.getPrivateField(locks, "locks", typeToken);
        assertNotNull(actualLocks.get(
                Cache.getCollectionIdentifier(Globals.ADMIN_PROJECT_NAME, Globals.ADMIN_PROJECTS_COLLECTION_NAME)));
        final var inserted = cache.getAdminProjectEntry(Globals.ADMIN_PROJECT_NAME);
        assertNotNull(inserted);
    }

    @Test
    public void test_save_project_entry_updates_existing() {
        AdminProjectEntry dbEntry = new AdminProjectEntry(TestGlobals.PROJECT);
        assertDoesNotThrow(() -> AdminOperationHelper.saveProjectEntry(dbEntry));
        Cache cache = IocContainer.get(Cache.class);
        assertNotNull(cache.getAdminProjectEntry(TestGlobals.PROJECT));
    }

    @Test
    public void test_save_collection_entry_updates_existing() {
        AdminCollectionEntry collEntry = new AdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL);
        assertDoesNotThrow(() -> AdminOperationHelper.saveCollectionEntry(collEntry));
        Cache cache = IocContainer.get(Cache.class);
        assertNotNull(cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL));
    }

    @Test
    public void test_delete_project_entry_with_collections() throws Exception {
        AdminProjectEntry dbEntry = new AdminProjectEntry("toDeleteWithColl");
        AdminOperationHelper.saveProjectEntry(dbEntry);
        AdminCollectionEntry collEntry = new AdminCollectionEntry("toDeleteWithColl", "aColl");
        AdminOperationHelper.saveCollectionEntry(collEntry);

        assertDoesNotThrow(() -> AdminOperationHelper.deleteProjectEntry("toDeleteWithColl"));

        Cache cache = IocContainer.get(Cache.class);
        assertNull(cache.getAdminProjectEntry("toDeleteWithColl"));
    }

    @Test
    public void test_delete_collection_entry_existing() throws Exception {
        AdminCollectionEntry collEntry = new AdminCollectionEntry(TestGlobals.PROJECT, "tempColl");
        AdminOperationHelper.saveCollectionEntry(collEntry);

        assertDoesNotThrow(() -> AdminOperationHelper.deleteCollectionEntry(TestGlobals.PROJECT, "tempColl"));

        Cache cache = IocContainer.get(Cache.class);
        assertNull(cache.getAdminCollectionEntry(TestGlobals.PROJECT, "tempColl"));
    }

    // saveCollectionEntry also mutates the parent AdminProjectEntry in admin/projects, so it now holds the
    // projects lock too; both that lock and the admin/collections lock must be released when it returns.
    @Test
    public void test_save_collection_entry_releases_projects_and_collections_locks() throws Exception {
        final var locks = IocContainer.get(ResourceLocking.class);
        AdminOperationHelper.saveCollectionEntry(new AdminCollectionEntry(TestGlobals.PROJECT, "lockProbeColl"));

        assertTrue(locks.tryLockWrite(Globals.ADMIN_PROJECT_NAME, Globals.ADMIN_PROJECTS_COLLECTION_NAME),
                "admin/projects lock must be released after saveCollectionEntry");
        locks.releaseWrite(Globals.ADMIN_PROJECT_NAME, Globals.ADMIN_PROJECTS_COLLECTION_NAME);
        assertTrue(locks.tryLockWrite(Globals.ADMIN_PROJECT_NAME, Globals.ADMIN_COLLECTIONS_COLLECTION_NAME),
                "admin/collections lock must be released after saveCollectionEntry");
        locks.releaseWrite(Globals.ADMIN_PROJECT_NAME, Globals.ADMIN_COLLECTIONS_COLLECTION_NAME);
    }

    // deleteCollectionEntry likewise touches admin/projects under both locks and must release both.
    @Test
    public void test_delete_collection_entry_releases_projects_and_collections_locks() throws Exception {
        final var locks = IocContainer.get(ResourceLocking.class);
        AdminOperationHelper.saveCollectionEntry(new AdminCollectionEntry(TestGlobals.PROJECT, "lockProbeColl2"));
        AdminOperationHelper.deleteCollectionEntry(TestGlobals.PROJECT, "lockProbeColl2");

        assertTrue(locks.tryLockWrite(Globals.ADMIN_PROJECT_NAME, Globals.ADMIN_PROJECTS_COLLECTION_NAME),
                "admin/projects lock must be released after deleteCollectionEntry");
        locks.releaseWrite(Globals.ADMIN_PROJECT_NAME, Globals.ADMIN_PROJECTS_COLLECTION_NAME);
        assertTrue(locks.tryLockWrite(Globals.ADMIN_PROJECT_NAME, Globals.ADMIN_COLLECTIONS_COLLECTION_NAME),
                "admin/collections lock must be released after deleteCollectionEntry");
        locks.releaseWrite(Globals.ADMIN_PROJECT_NAME, Globals.ADMIN_COLLECTIONS_COLLECTION_NAME);
    }

    @Test
    public void test_upsert_collection_usage_creates_then_updates() throws Exception {
        final var mm = IocContainer.get(org.ccg.mpp.cache.MemoryManagement.class);
        mm.recordAccess(org.ccg.mpp.cache.AccessKind.COLLECTION, TestGlobals.PROJECT, TestGlobals.COLL, null);
        final var event = java.util.List.of(new org.ccg.mpp.cache.UsageCounter(org.ccg.mpp.cache.AccessKind.COLLECTION,
                TestGlobals.PROJECT, TestGlobals.COLL, null, 1L, System.currentTimeMillis()));
        AdminOperationHelper.flushCollectionUsage(event);
        final var id = org.ccg.mpp.data.admin.AdminCollectionUsageEntry.buildId(TestGlobals.PROJECT, TestGlobals.COLL,
                "");
        Cache cache = IocContainer.get(Cache.class);
        assertNotNull(cache.getPkIndexCollectionUsage(id));
        mm.recordAccess(org.ccg.mpp.cache.AccessKind.COLLECTION, TestGlobals.PROJECT, TestGlobals.COLL, null);
        assertDoesNotThrow(() -> AdminOperationHelper.flushCollectionUsage(event));
    }

    @Test
    public void test_upsert_collection_usage_ignores_admin_project() throws Exception {
        final var event = java.util.List.of(new org.ccg.mpp.cache.UsageCounter(org.ccg.mpp.cache.AccessKind.COLLECTION,
                Globals.ADMIN_PROJECT_NAME, "projects", null, 1L, System.currentTimeMillis()));
        AdminOperationHelper.flushCollectionUsage(event);
        final var id = org.ccg.mpp.data.admin.AdminCollectionUsageEntry.buildId(Globals.ADMIN_PROJECT_NAME, "projects",
                "");
        Cache cache = IocContainer.get(Cache.class);
        assertNull(cache.getPkIndexCollectionUsage(id));
    }

    @Test
    public void test_upsert_collection_usage_skips_when_collection_dropped() throws Exception {
        final var droppedProject = "droppedUsageProject";
        final var droppedColl = "droppedUsageColl";
        // Do not register the collection — getCollectionEntry returns null, simulating a dropped state.
        final var mm = IocContainer.get(org.ccg.mpp.cache.MemoryManagement.class);
        mm.recordAccess(org.ccg.mpp.cache.AccessKind.COLLECTION, droppedProject, droppedColl, null);
        final var event = java.util.List.of(new org.ccg.mpp.cache.UsageCounter(org.ccg.mpp.cache.AccessKind.COLLECTION,
                droppedProject, droppedColl, null, 1L, System.currentTimeMillis()));
        AdminOperationHelper.flushCollectionUsage(event);
        final var id = org.ccg.mpp.data.admin.AdminCollectionUsageEntry.buildId(droppedProject, droppedColl, "");
        Cache cache = IocContainer.get(Cache.class);
        assertNull(cache.getPkIndexCollectionUsage(id), "no usage row must be written for a dropped collection");
    }

    @Test
    public void test_cleanup_collection_usage_removes_stale_only() throws Exception {
        final var mm = IocContainer.get(org.ccg.mpp.cache.MemoryManagement.class);
        mm.recordAccess(org.ccg.mpp.cache.AccessKind.COLLECTION, TestGlobals.PROJECT, TestGlobals.COLL, null);
        final var event = java.util.List.of(new org.ccg.mpp.cache.UsageCounter(org.ccg.mpp.cache.AccessKind.COLLECTION,
                TestGlobals.PROJECT, TestGlobals.COLL, null, 1L, System.currentTimeMillis()));
        AdminOperationHelper.flushCollectionUsage(event);
        AdminOperationHelper.cleanupCollectionUsage(Long.MAX_VALUE);
        final var id = org.ccg.mpp.data.admin.AdminCollectionUsageEntry.buildId(TestGlobals.PROJECT, TestGlobals.COLL,
                "");
        Cache cache = IocContainer.get(Cache.class);
        assertNotNull(cache.getPkIndexCollectionUsage(id));
        // Make sure the threshold strictly exceeds the recorded lastAccessAt (avoid same-millisecond race).
        Thread.sleep(5);
        AdminOperationHelper.cleanupCollectionUsage(0L);
        assertNull(cache.getPkIndexCollectionUsage(id));
    }

    @Test
    public void test_delete_project_entry_clears_page_collections() throws Exception {
        final var projectName = "pageLeakProject";
        final var collName = "pageLeakColl";
        AdminOperationHelper.saveProjectEntry(new AdminProjectEntry(projectName));
        AdminOperationHelper.saveCollectionEntry(new AdminCollectionEntry(projectName, collName));
        AdminOperationHelper.createPageCollections(projectName, collName);

        final var cache = IocContainer.get(Cache.class);
        cache.updatePageSizeInMemory(projectName, collName, 0L, 64L);
        assertNotNull(cache.getAdminPageEntries(projectName, collName), "page entries must exist before drop");

        AdminOperationHelper.deleteProjectEntry(projectName);

        assertNull(cache.getAdminPageEntries(projectName, collName),
                "in-memory page entries must be evicted after drop");

        final var pagesCollName = String.format(Globals.ADMIN_PAGES_PER_COLLECTION_NAME, projectName, collName);
        final var pagesDir = new File(
                Configuration.getInstance().getDataPath() + File.separator + Globals.ADMIN_PROJECT_NAME + File.separator
                        + Globals.ADMIN_PAGES_FOLDER + File.separator + pagesCollName);
        assertFalse(pagesDir.exists(), "admin/pages/<db>_<coll> directory must be removed after drop");
    }

    @Test
    public void test_base_update_entry_count_created_does_not_double_count() throws Exception {
        final var cache = IocContainer.get(Cache.class);

        final long bytes = 64L;
        cache.updatePageSizeInMemory(TestGlobals.PROJECT, TestGlobals.COLL, 0L, bytes);

        final var data = new JsonObject();
        data.addProperty("foo", "bar");
        final var entry = DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, data);
        entry.set_id("doubleCountId");
        entry.setPage(0L);

        AdminOperationHelper.bulkUpdateEntryCount(TestGlobals.PROJECT, TestGlobals.COLL, EventType.CREATED,
                java.util.List.of(DocumentRef.of(entry)), 0L);

        final var pageEntries = cache.getAdminPageEntries(TestGlobals.PROJECT, TestGlobals.COLL);
        assertNotNull(pageEntries);
        final var page0 = pageEntries.stream().filter(p -> p.getPage() == 0L).findFirst();
        assertTrue(page0.isPresent());
        assertEquals(1, page0.get().getDocumentCount(), "entryCount must be 1, not 2");
        assertEquals(bytes, page0.get().getSizeBytes(), "pageSize must equal the single insert, not double");
    }

    @Test
    public void test_base_update_entry_count_created_admin_coll_applies_delta() throws Exception {
        AdminOperationHelper.saveProjectEntry(new AdminProjectEntry("adminDeltaProject1"));
        AdminOperationHelper.saveProjectEntry(new AdminProjectEntry("adminDeltaProject2"));

        final var cache = IocContainer.get(Cache.class);
        final var pageEntries = cache.getAdminPageEntries(Globals.ADMIN_PROJECT_NAME,
                Globals.ADMIN_PROJECTS_COLLECTION_NAME);
        assertNotNull(pageEntries);
        final var page0 = pageEntries.stream().filter(p -> p.getPage() == 0L).findFirst();
        assertTrue(page0.isPresent());
        // There are already admin-created projects (admin itself and the two above), so entryCount >= 2.
        assertTrue(page0.get().getDocumentCount() >= 2, "both admin db entries must be counted");
        assertTrue(page0.get().getSizeBytes() > 0, "pageSize must reflect both entries");
    }

    @Test
    public void test_two_concurrent_creates_do_not_duplicate_the_collection_name() throws Exception {
        final var cache = IocContainer.get(Cache.class);
        AdminOperationHelper.saveProjectEntry(new AdminProjectEntry("m17db"));

        AdminOperationHelper.saveCollectionEntry(new AdminCollectionEntry("m17db", "twice"));
        AdminOperationHelper.saveCollectionEntry(new AdminCollectionEntry("m17db", "twice"));

        final var collections = cache.getAdminProjectEntry("m17db").getCollections();
        assertEquals(1, collections.stream().filter("twice"::equals).count(),
                "a repeated registration must not duplicate the name, or one DROP strips only one copy");
    }

    private static Thread adminCollectionsLockHolder(ResourceLocking locks, CountDownLatch held,
            CountDownLatch release) {
        return new Thread(() -> {
            try {
                locks.lock(Globals.ADMIN_PROJECT_NAME, Globals.ADMIN_COLLECTIONS_COLLECTION_NAME);
                held.countDown();
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                locks.release(Globals.ADMIN_PROJECT_NAME, Globals.ADMIN_COLLECTIONS_COLLECTION_NAME);
            }
        });
    }

    @SuppressWarnings("BusyWait")
    private static void awaitSecondLockWait(ResourceLocking locks) throws InterruptedException {
        final var deadline = System.currentTimeMillis() + 5_000L;
        while (locks.tryLockWrite(Globals.ADMIN_PROJECT_NAME, Globals.ADMIN_PROJECTS_COLLECTION_NAME)) {
            locks.release(Globals.ADMIN_PROJECT_NAME, Globals.ADMIN_PROJECTS_COLLECTION_NAME);
            assertTrue(System.currentTimeMillis() < deadline, "the write never reached the second admin lock");
            Thread.sleep(5);
        }
    }

    @Test
    public void test_an_interrupt_between_the_two_admin_locks_releases_the_first() throws Exception {
        final var locks = IocContainer.get(ResourceLocking.class);
        final var held = new CountDownLatch(1);
        final var release = new CountDownLatch(1);
        final var blocker = adminCollectionsLockHolder(locks, held, release);
        blocker.start();
        assertTrue(held.await(5, TimeUnit.SECONDS));

        final var victim = new Thread(() -> {
            try {
                AdminOperationHelper.saveCollectionEntry(new AdminCollectionEntry(TestGlobals.PROJECT, "m18coll"));
            } catch (Exception ignored) {
                Thread.currentThread().interrupt();
            }
        });
        victim.start();
        awaitSecondLockWait(locks);
        victim.interrupt();
        victim.join(5_000L);
        release.countDown();
        blocker.join(5_000L);

        assertTrue(locks.tryLockWrite(Globals.ADMIN_PROJECT_NAME, Globals.ADMIN_PROJECTS_COLLECTION_NAME),
                "an interrupt while taking the second admin lock must not strand the first for the process lifetime");
        locks.release(Globals.ADMIN_PROJECT_NAME, Globals.ADMIN_PROJECTS_COLLECTION_NAME);
    }

    private static long storedCopiesOf(String opId) throws Exception {
        final var fs = IocContainer.get(org.ccg.mpp.fs.FileSystem.class);
        final var folder = new File(TestUtils.getDataPath(fs),
                Globals.ADMIN_PROJECT_NAME + File.separator + Globals.ADMIN_TRANSACTIONS_COLLECTION_NAME);
        final var pages = folder.listFiles((_, name) -> name.endsWith(".dat"));
        if (pages == null) {
            return 0;
        }
        var copies = 0L;
        for (final var page : pages) {
            copies += java.nio.file.Files.readAllLines(page.toPath()).stream()
                    .filter(line -> line.contains("\"_id\":\"" + opId + "\"")).count();
        }
        return copies;
    }

    @Test
    public void test_re_recording_a_transaction_marker_updates_in_place() throws Exception {
        final var payload = new JsonObject();
        payload.addProperty("outcome", "COMMITTED");
        final var marker = org.ccg.mpp.data.admin.AdminTransactionEntry.marker("dtx-l19", "outcome",
                "TRANSACTION_OUTCOME", payload);

        AdminOperationHelper.saveTransactionOp(marker);
        AdminOperationHelper.saveTransactionOp(marker);

        assertEquals(1L, storedCopiesOf(marker.get_id()),
                "an insert-only write orphans the first copy forever: nothing deletes it and admin/pages keeps"
                        + " counting it");
        assertEquals(1, AdminOperationHelper.readTransactionOps(List.of(marker.get_id())).size());
    }

    @Test
    public void test_an_admin_row_that_grows_updates_its_page_size() throws Exception {
        final var cache = IocContainer.get(Cache.class);
        final var dbEntry = new AdminProjectEntry(TestGlobals.PROJECT);
        AdminOperationHelper.saveProjectEntry(dbEntry);
        final var afterInsert = cache.getAdminPageEntry(Globals.ADMIN_PROJECT_NAME,
                Globals.ADMIN_PROJECTS_COLLECTION_NAME, 0);
        assertNotNull(afterInsert);
        final var sizeAfterInsert = afterInsert.getSizeBytes();

        final var collections = new ArrayList<String>();
        for (var i = 0; i < 40; i++) {
            collections.add("collection-with-a-long-name-" + i);
        }
        dbEntry.setCollections(collections);
        AdminOperationHelper.saveProjectEntry(dbEntry);

        final var afterUpdate = cache.getAdminPageEntry(Globals.ADMIN_PROJECT_NAME,
                Globals.ADMIN_PROJECTS_COLLECTION_NAME, 0);
        assertTrue(afterUpdate.getSizeBytes() > sizeAfterInsert,
                "an admin row that grows on update must move its recorded page size, or first-fit keeps packing"
                        + " into a page it believes has room and the page file outgrows maxPageBytes");
    }
}
