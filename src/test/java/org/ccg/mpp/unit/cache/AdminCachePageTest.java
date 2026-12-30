package org.ccg.mpp.unit.cache;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.cache.AdminCache;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.PkIndexEntry;
import org.ccg.mpp.data.admin.AdminPageEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.fs.VacuumedPage;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.req.DeleteRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.utils.ReflectionUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class AdminCachePageTest {
    @BeforeEach
    public void setUp() throws NoSuchFieldException, IllegalAccessException, IOException {
        TestUtils.standardInitialSetup();
    }

    @AfterEach
    public void tearDown() throws NoSuchFieldException, IllegalAccessException {
        TestUtils.standardTearDown();
    }

    @Test
    public void test_update_page_size_in_memory_takes_the_admin_pages_lock() throws Exception {
        final var cache = org.ccg.mpp.ioc.IocContainer.get(Cache.class);
        final var locks = org.ccg.mpp.ioc.IocContainer.get(org.ccg.mpp.concurrency.ResourceLocking.class);
        final var pagesColl = String.format(Globals.ADMIN_PAGES_PER_COLLECTION_NAME, "lockdb", "lockcoll");
        locks.lock(Globals.ADMIN_PAGES_PROJECT_NAME, pagesColl);
        final var finished = new java.util.concurrent.CountDownLatch(1);
        final var worker = new Thread(() -> {
            cache.updatePageSizeInMemory("lockdb", "lockcoll", 0L, 10L);
            finished.countDown();
        });
        worker.start();
        try {
            assertFalse(finished.await(300, java.util.concurrent.TimeUnit.MILLISECONDS),
                    "the in-memory page counter must serialise on the same lock the background page writer holds");
        } finally {
            locks.release(Globals.ADMIN_PAGES_PROJECT_NAME, pagesColl);
        }

        assertTrue(finished.await(5, java.util.concurrent.TimeUnit.SECONDS), "it must proceed once that lock is free");
        worker.join(5000);
    }

    @Test
    public void test_reposition_after_vacuum_for_collections_map() throws NoSuchFieldException, IllegalAccessException {
        AdminCache cache = new AdminCache();
        final var before = new PkIndexEntry(Globals.ADMIN_PROJECT_NAME, Globals.ADMIN_COLLECTIONS_COLLECTION_NAME, "c1",
                0, 10, 0);
        final var after = new PkIndexEntry(Globals.ADMIN_PROJECT_NAME, Globals.ADMIN_COLLECTIONS_COLLECTION_NAME, "c2",
                10, 10, 0);
        final var type = new ReflectionUtils.TypeToken<Map<String, PkIndexEntry>>() {
        };
        final var map = TestUtils.getPrivateField(cache, "collectionsPkIndex", type);
        map.put("c1", before);
        map.put("c2", after);

        cache.repositionAfterVacuum(new VacuumedPage(Globals.ADMIN_PROJECT_NAME,
                Globals.ADMIN_COLLECTIONS_COLLECTION_NAME, 0, Map.of("c2", new VacuumedPage.Move(10, 0))));

        assertEquals(0, before.getPosition());
        assertEquals(0, after.getPosition(), "a row the vacuum moved takes its new position");
    }

    @Test
    public void test_reposition_after_vacuum_for_pages_collection()
            throws NoSuchFieldException, IllegalAccessException {
        AdminCache cache = new AdminCache();
        final var pagesCollName = String.format(Globals.ADMIN_PAGES_PER_COLLECTION_NAME, "project", "coll");
        final var entry = new PkIndexEntry(Globals.ADMIN_PAGES_PROJECT_NAME, pagesCollName, "p1", 30, 10, 0);
        final var type = new ReflectionUtils.TypeToken<Map<String, List<PkIndexEntry>>>() {
        };
        TestUtils.getPrivateField(TestUtils.pageCacheOf(cache), "pagesPkIndexes", type).put(
                Cache.getCollectionIdentifier(Globals.ADMIN_PAGES_PROJECT_NAME, pagesCollName),
                new ArrayList<>(List.of(entry)));

        cache.repositionAfterVacuum(new VacuumedPage(Globals.ADMIN_PAGES_PROJECT_NAME, pagesCollName, 0,
                Map.of("p1", new VacuumedPage.Move(30, 20))));

        assertEquals(20, entry.getPosition());
    }

    @Test
    public void test_reposition_after_vacuum_for_unknown_pages_collection_is_noop() {
        AdminCache cache = new AdminCache();
        assertDoesNotThrow(() -> cache.repositionAfterVacuum(new VacuumedPage(Globals.ADMIN_PAGES_PROJECT_NAME,
                String.format(Globals.ADMIN_PAGES_PER_COLLECTION_NAME, "no", "coll"), 0, Map.of())));
    }

    @Test
    public void test_select_page_for_insert_returns_zero_when_empty() {
        AdminCache cache = new AdminCache();
        long target = cache.selectPageForInsert("myProject", "myColl", 100);
        assertEquals(0L, target);
    }

    @Test
    public void test_select_page_for_insert_first_fit_picks_first_page_with_room()
            throws NoSuchFieldException, IllegalAccessException {
        AdminCache cache = new AdminCache();
        final var p0 = new AdminPageEntry("myProject", "myColl", 0L);
        p0.setSizeBytes(Long.parseLong(System.getProperty("maxPageBytesOverride", "2097150")));
        p0.setDocumentCount(10);
        final var p1 = new AdminPageEntry("myProject", "myColl", 1L);
        p1.setSizeBytes(200L);
        p1.setDocumentCount(1);
        final var p2 = new AdminPageEntry("myProject", "myColl", 2L);
        p2.setSizeBytes(Long.parseLong(System.getProperty("maxPageBytesOverride", "2097100")));
        p2.setDocumentCount(5);

        final var list = new ArrayList<AdminPageEntry>();
        list.add(p0);
        list.add(p1);
        list.add(p2);
        final var type = new ReflectionUtils.TypeToken<Map<String, List<AdminPageEntry>>>() {
        };
        final var pagesMap = TestUtils.getPrivateField(TestUtils.pageCacheOf(cache), "pages", type);
        pagesMap.put(Cache.getCollectionIdentifier("myProject", "myColl"), list);

        long target = cache.selectPageForInsert("myProject", "myColl", 100);
        assertEquals(1L, target, "Should pick first page with room");
    }

    @Test
    public void test_select_page_for_insert_allocates_new_page_when_none_fit()
            throws NoSuchFieldException, IllegalAccessException {
        AdminCache cache = new AdminCache();
        final var p0 = new AdminPageEntry("myProject", "myColl", 0L);
        p0.setSizeBytes(2_097_150L);
        p0.setDocumentCount(10);
        final var p1 = new AdminPageEntry("myProject", "myColl", 1L);
        p1.setSizeBytes(2_097_150L);
        p1.setDocumentCount(10);

        final var list = new ArrayList<AdminPageEntry>();
        list.add(p0);
        list.add(p1);
        final var type = new ReflectionUtils.TypeToken<Map<String, List<AdminPageEntry>>>() {
        };
        final var pagesMap = TestUtils.getPrivateField(TestUtils.pageCacheOf(cache), "pages", type);
        pagesMap.put(Cache.getCollectionIdentifier("myProject", "myColl"), list);

        long target = cache.selectPageForInsert("myProject", "myColl", 100_000);
        assertEquals(2L, target, "Should allocate new page when no existing page has room");
    }

    @Test
    public void test_select_page_for_insert_with_pending_bytes() throws NoSuchFieldException, IllegalAccessException {
        AdminCache cache = new AdminCache();
        final var p0 = new AdminPageEntry("myProject", "myColl", 0L);
        p0.setSizeBytes(1_000_000L);
        p0.setDocumentCount(10);

        final var list = new ArrayList<AdminPageEntry>();
        list.add(p0);
        final var type = new ReflectionUtils.TypeToken<Map<String, List<AdminPageEntry>>>() {
        };
        final var pagesMap = TestUtils.getPrivateField(TestUtils.pageCacheOf(cache), "pages", type);
        pagesMap.put(Cache.getCollectionIdentifier("myProject", "myColl"), list);

        assertArrayEquals(new long[]{0L, 0L},
                cache.selectPagesForInsert("myProject", "myColl", new int[]{500_000, 100_000}),
                "Within-batch pending bytes still leave room on page 0");
        assertArrayEquals(new long[]{0L, 0L, 1L, 1L},
                cache.selectPagesForInsert("myProject", "myColl", new int[]{500_000, 500_000, 500_000, 100_000}),
                "Pending bytes can push selection to a new page");
    }

    @Test
    public void test_remove_admin_page_entries_clears_both_maps() {
        AdminCache cache = new AdminCache();
        cache.addAdminPageEntries("myProject", "myColl", new AdminPageEntry("myProject", "myColl", 0L));
        cache.getAdminPagePkIndexes("myProject", "myColl")
                .add(new PkIndexEntry("admin", "pages_myColl", "myProject|myColl|0", 0L, 10L, 0L));

        assertNotNull(cache.getAdminPageEntries("myProject", "myColl"));
        cache.removeAdminPageEntries("myProject", "myColl");
        assertNull(cache.getAdminPageEntries("myProject", "myColl"));
    }

    @Test
    public void test_get_admin_page_entry_returns_correct_entry() {
        AdminCache cache = new AdminCache();
        cache.updatePageSizeInMemory("project", "coll", 0L, 100L);
        var entry = cache.getAdminPageEntry("project", "coll", 0L);
        assertNotNull(entry);
        assertEquals(0L, entry.getPage());
    }

    @Test
    public void test_get_admin_page_entry_returns_null_for_missing_page() {
        AdminCache cache = new AdminCache();
        cache.updatePageSizeInMemory("project", "coll", 0L, 100L);
        var entry = cache.getAdminPageEntry("project", "coll", 99L);
        assertNull(entry);
    }

    @Test
    public void test_get_admin_page_entry_returns_null_when_no_pages() {
        AdminCache cache = new AdminCache();
        var entry = cache.getAdminPageEntry("project", "coll", 0L);
        assertNull(entry);
    }

    @Test
    public void test_select_page_for_insert_packs_into_pending_only_page() {
        AdminCache cache = new AdminCache();
        assertArrayEquals(new long[]{0L, 0L}, cache.selectPagesForInsert("myProject", "myColl", new int[]{100, 100}),
                "Second insert reuses the pending (not-yet-committed) page 0");
    }

    @Test
    public void test_select_page_for_insert_allocates_new_when_pending_only_page_full() {
        AdminCache cache = new AdminCache();
        assertArrayEquals(new long[]{0L, 1L},
                cache.selectPagesForInsert("myProject", "myColl", new int[]{2_097_100, 100_000}),
                "Full pending-only page forces a new page allocation");
    }

    @Test
    public void test_select_page_for_insert_prefers_lowest_pending_only_page() {
        AdminCache cache = new AdminCache();
        assertArrayEquals(new long[]{0L, 1L, 1L},
                cache.selectPagesForInsert("myProject", "myColl", new int[]{2_097_150, 100, 100}),
                "First pending page with room is chosen in ascending order");
    }

    @Test
    public void test_a_user_collection_named_trigger_runs_does_not_move_admin_rows()
            throws NoSuchFieldException, IllegalAccessException {
        final var cache = new AdminCache();
        final var adminRow = new PkIndexEntry(Globals.ADMIN_PROJECT_NAME, Globals.ADMIN_TRIGGER_RUNS_COLLECTION_NAME,
                "run1", 30, 10, 0);
        final var type = new ReflectionUtils.TypeToken<Map<String, PkIndexEntry>>() {
        };
        TestUtils.getPrivateField(cache, "triggerRunPkIndexes", type).put("run1", adminRow);

        cache.repositionAfterVacuum(new VacuumedPage(Globals.ADMIN_PAGES_PROJECT_NAME,
                String.format(Globals.ADMIN_PAGES_PER_COLLECTION_NAME, "trigger", "runs"), 0,
                Map.of("run1", new VacuumedPage.Move(30, 0))));

        assertEquals(30, adminRow.getPosition(),
                "names allow underscores, so db 'trigger' + collection 'runs' collides with admin/trigger_runs;"
                        + " a vacuum of the page metadata must not move the real admin index");
    }

    private static OperationStatus save(OperationProcessor processor, String id, int payload) {
        final var object = new JsonObject();
        object.addProperty("_id", id);
        object.addProperty("payload", "x".repeat(payload));
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocument(object);
        request.set_id(id);
        return processor.processMessage(request).getStatus();
    }

    @Test
    public void test_a_delete_applies_its_page_delta_on_the_write_path() throws Exception {
        TestUtils.createTestProjectAndCollection();
        final var processor = IocContainer.get(OperationProcessor.class);
        final var cache = IocContainer.get(Cache.class);
        for (final var id : List.of("a", "b", "c")) {
            assertEquals(OperationStatus.OK, save(processor, id, 40));
        }
        final var row = cache.getPkIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL).get(1);
        final var page = cache.getAdminPageEntry(TestGlobals.PROJECT, TestGlobals.COLL, row.getPage());
        final var sizeBefore = page.getSizeBytes();
        final var countBefore = page.getDocumentCount();
        final var request = new DeleteRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.set_id("b");

        assertEquals(OperationStatus.OK, processor.processMessage(request).getStatus());

        assertEquals(sizeBefore - row.getLength(), page.getSizeBytes(),
                "the live bytes drop before the background worker runs, so the next placement sees them");
        assertEquals(countBefore - 1, page.getDocumentCount());
    }

    @Test
    public void test_a_relocation_applies_the_source_page_delta_on_the_write_path() throws Exception {
        final var configuration = Configuration.getInstance();
        final var shipped = configuration.getMaxPageBytes();
        TestUtils.setPrivateField(configuration, "maxPageBytes", 1024L);
        try {
            TestUtils.createTestProjectAndCollection();
            final var processor = IocContainer.get(OperationProcessor.class);
            final var cache = IocContainer.get(Cache.class);
            for (final var id : List.of("a", "b", "c")) {
                assertEquals(OperationStatus.OK, save(processor, id, 250));
            }
            final var row = cache.getPkIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL).getFirst();
            final var source = cache.getAdminPageEntry(TestGlobals.PROJECT, TestGlobals.COLL, row.getPage());
            final var sizeBefore = source.getSizeBytes();
            final var countBefore = source.getDocumentCount();

            assertEquals(OperationStatus.OK, save(processor, "a", 700));

            final var moved = cache.getPkIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL).getFirst();
            assertNotEquals(row.getPage(), moved.getPage(), "the grown document must have been relocated");
            assertEquals(sizeBefore - row.getLength(), source.getSizeBytes());
            assertEquals(countBefore - 1, source.getDocumentCount());
        } finally {
            TestUtils.setPrivateField(configuration, "maxPageBytes", shipped);
        }
    }

    @Test
    public void test_a_negative_delta_for_an_untracked_page_creates_no_row() {
        AdminCache cache = new AdminCache();

        cache.updatePageSizeInMemory("project", "coll", 3L, -100L, -1);

        assertNull(cache.getAdminPageEntry("project", "coll", 3L));
    }
}
