package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.ccg.mpp.bckg_ops.BackgroundTaskManager;
import org.ccg.mpp.bckg_ops.PendingIndexWrites;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.PkIndexEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.IndexHelper;
import org.ccg.mpp.ops.SaveOperationHelper;
import org.ccg.mpp.ops.admin.PageOccupancyReconciler;
import org.ccg.mpp.ops.index.IndexRepairPass;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class RecoveredDeleteIndexCleanupTest {
    private static final String FIELD = "tag";
    private static final String KEPT = "kept";
    private static final String GONE = "gone";

    private final Cache cache = IocContainer.get(Cache.class);
    private final FileSystem fs = IocContainer.get(FileSystem.class);
    private final PendingIndexWrites pendingIndexWrites = IocContainer.get(PendingIndexWrites.class);
    private BackgroundTaskManager originalTaskManager;
    private BackgroundTaskManager stubTaskManager;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        originalTaskManager = TestUtils.getPrivateStaticField(PageOccupancyReconciler.class, "taskManager",
                BackgroundTaskManager.class);
        stubTaskManager = new BackgroundTaskManager();
        TestUtils.setPrivateStaticField(PageOccupancyReconciler.class, "taskManager", stubTaskManager);
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.setPrivateStaticField(PageOccupancyReconciler.class, "taskManager", originalTaskManager);
        pendingIndexWrites.clearCollection(TestGlobals.PROJECT, TestGlobals.COLL);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private void save(String id) throws Exception {
        final var object = new JsonObject();
        object.addProperty(Globals.PK_FIELD, id);
        object.addProperty(FIELD, "value-" + id);
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocument(object);
        request.set_id(id);
        assertNotNull(SaveOperationHelper.executeSave(request));
    }

    private PkIndexEntry deleteBehindTheIndexesBack(String id) throws Exception {
        final var row = fs.readWholePkIndexFile(TestGlobals.PROJECT, TestGlobals.COLL).stream()
                .filter(entry -> entry.getValue().equals(id)).findFirst().orElseThrow();
        fs.deleteFromCollection(row.detachedCopy());
        cache.evictCollection(TestGlobals.PROJECT, TestGlobals.COLL);
        return row;
    }

    private void indexTheField() throws Exception {
        IndexHelper.createIndex(TestGlobals.PROJECT, TestGlobals.COLL, FIELD);
        cache.getAdminCollectionEntry(TestGlobals.PROJECT, TestGlobals.COLL).setIndexes(Set.of(FIELD));
    }

    private Set<String> indexedIds() throws Exception {
        return fs.readWholeFieldIndexFiles(TestGlobals.PROJECT, TestGlobals.COLL, FIELD, String.class).stream()
                .flatMap(entry -> entry.getIds().stream()).collect(Collectors.toSet());
    }

    @Test
    public void test_a_recovered_delete_is_marked_pending_and_queued() throws Exception {
        save(KEPT);
        save(GONE);
        final var row = deleteBehindTheIndexesBack(GONE);

        PageOccupancyReconciler.scheduleIndexCleanupFor(List.of(row));

        assertTrue(pendingIndexWrites.idsFor(TestGlobals.PROJECT, TestGlobals.COLL).contains(GONE),
                "an index-backed read must stop answering the deleted id before the worker removes it");
        final var repairs = QueuedRepairs.of(stubTaskManager);
        assertEquals(1, repairs.size());
        assertEquals(List.of(GONE), repairs.getFirst().getIds(),
                "the page rows were rebuilt from the page files, so only index work is queued");
    }

    @Test
    public void test_after_the_event_runs_the_id_is_in_no_index() throws Exception {
        save(KEPT);
        save(GONE);
        indexTheField();
        assertTrue(indexedIds().contains(GONE));
        final var row = deleteBehindTheIndexesBack(GONE);
        PageOccupancyReconciler.scheduleIndexCleanupFor(List.of(row));

        IndexRepairPass.run(QueuedRepairs.of(stubTaskManager).getFirst());

        assertEquals(Set.of(KEPT), indexedIds());
    }

    @Test
    public void test_an_admin_collection_delete_is_skipped() throws Exception {
        final var adminRow = new PkIndexEntry(Globals.ADMIN_PROJECT_NAME, "users", "someone", 0, 10, 0);
        final var pageRow = new PkIndexEntry(Globals.ADMIN_PAGES_PROJECT_NAME, "admin_users", "row", 0, 10, 0);

        PageOccupancyReconciler.scheduleIndexCleanupFor(List.of(adminRow, pageRow));

        assertTrue(QueuedRepairs.of(stubTaskManager).isEmpty());
    }

    @Test
    public void test_a_delete_in_an_unregistered_collection_is_skipped() throws Exception {
        final var row = new PkIndexEntry(TestGlobals.PROJECT, "droppedcoll", GONE, 0, 10, 0);

        PageOccupancyReconciler.scheduleIndexCleanupFor(List.of(row));

        assertTrue(QueuedRepairs.of(stubTaskManager).isEmpty());
        assertFalse(pendingIndexWrites.idsFor(TestGlobals.PROJECT, "droppedcoll").contains(GONE));
    }

    @Test
    public void test_two_deletes_in_one_collection_queue_one_repair_pass() throws Exception {
        save(KEPT);
        save(GONE);
        final var first = deleteBehindTheIndexesBack(GONE);
        final var second = deleteBehindTheIndexesBack(KEPT);

        PageOccupancyReconciler.scheduleIndexCleanupFor(List.of(first, second));

        assertEquals(1, QueuedRepairs.of(stubTaskManager).size());
        assertEquals(Set.of(GONE, KEPT), Set.copyOf(QueuedRepairs.idsOf(stubTaskManager)));
    }
}
