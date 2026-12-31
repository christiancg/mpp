package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.IntConsumer;
import org.ccg.mpp.bckg_ops.BackgroundTaskManager;
import org.ccg.mpp.bckg_ops.PendingIndexWrites;
import org.ccg.mpp.bckg_ops.events.DocumentEvent;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.PkIndexEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.fault.FaultAction;
import org.ccg.mpp.fault.FaultInjector;
import org.ccg.mpp.fault.FaultPoint;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.fs.RecordingForcer;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.listen.DirtySink;
import org.ccg.mpp.ops.DeleteOperationHelper;
import org.ccg.mpp.ops.SaveOperationHelper;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class DeleteOperationHelperBulkTest {
    private static final String PROJECT = TestGlobals.PROJECT;
    private static final String COLL = TestGlobals.COLL;

    private final Cache cache = IocContainer.get(Cache.class);
    private final FileSystem fs = IocContainer.get(FileSystem.class);
    private final ResourceLocking locks = IocContainer.get(ResourceLocking.class);
    private final PendingIndexWrites pendingIndexWrites = IocContainer.get(PendingIndexWrites.class);
    private final FaultInjector faultInjector = IocContainer.get(FaultInjector.class);
    private final List<String> dirtied = new CopyOnWriteArrayList<>();
    private final DirtySink sink = (projectName, collName) -> dirtied.add(projectName + "|" + collName);
    private final BackgroundTaskManager taskManager = new BackgroundTaskManager();
    private BackgroundTaskManager originalTaskManager;
    private IntConsumer originalHalt;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        originalTaskManager = TestUtils.getPrivateStaticField(DeleteOperationHelper.class, "taskManager",
                BackgroundTaskManager.class);
        TestUtils.setPrivateStaticField(DeleteOperationHelper.class, "taskManager", taskManager);
        originalHalt = TestUtils.getPrivateField(faultInjector, "halt", IntConsumer.class);
        locks.lock(PROJECT, COLL);
    }

    @AfterEach
    public void tearDown() throws Exception {
        faultInjector.releaseAll();
        TestUtils.setPrivateField(faultInjector, "enabled", false);
        TestUtils.setPrivateField(faultInjector, "halt", originalHalt);
        TestUtils.setPrivateStaticField(DeleteOperationHelper.class, "taskManager", originalTaskManager);
        pendingIndexWrites.clearCollection(PROJECT, COLL);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private void save(String... ids) throws Exception {
        for (final var id : ids) {
            final var object = new JsonObject();
            object.addProperty(Globals.PK_FIELD, id);
            object.addProperty("payload", "value-" + id);
            final var request = new SaveRequest(PROJECT, COLL);
            request.setDocument(object);
            request.set_id(id);
            assertNotNull(SaveOperationHelper.executeSave(request));
        }
    }

    private List<String> residentIds() throws Exception {
        return cache.getPkIndexAndLoadIfNecessary(PROJECT, COLL).stream().map(PkIndexEntry::getValue).toList();
    }

    private List<String> persistedIds() throws Exception {
        return fs.readWholePkIndexFile(PROJECT, COLL).stream().map(PkIndexEntry::getValue).sorted().toList();
    }

    private List<DocumentEvent> queuedDeletes() throws Exception {
        return TestUtils.queuedBackgroundEvents(taskManager).stream().filter(DocumentEvent.class::isInstance)
                .map(DocumentEvent.class::cast).filter(event -> event.getType() == EventType.DELETED).toList();
    }

    @Test
    public void test_absent_and_repeated_ids_are_skipped_and_the_rest_deleted_in_one_record() throws Exception {
        save("a", "b", "c", "d");
        try (var recorder = RecordingForcer.install(true)) {
            final var deleted = DeleteOperationHelper.executeBulkDelete(PROJECT, COLL,
                    List.of("b", "missing", "d", "b"), sink, true);

            assertEquals(List.of("b", "d"), deleted);
            assertEquals(1, recorder.forcedNames().stream().filter(name -> name.equals(COLL + ".wal")).count(),
                    "one write-ahead log record for the whole batch: " + recorder.forcedNames());
        }
        assertEquals(List.of("a", "c"), residentIds());
        assertEquals(List.of("a", "c"), persistedIds());
        assertEquals(List.of(PROJECT + "|" + COLL), dirtied);
    }

    @Test
    public void test_each_deleted_id_gets_one_pending_mark_and_one_deleted_event() throws Exception {
        save("a", "b", "c");
        final var rows = new ArrayList<PkIndexEntry>();
        for (final var row : cache.getPkIndexAndLoadIfNecessary(PROJECT, COLL)) {
            rows.add(row.detachedCopy());
        }
        pendingIndexWrites.clearCollection(PROJECT, COLL);

        DeleteOperationHelper.executeBulkDelete(PROJECT, COLL, List.of("a", "c"), sink, false);

        final var events = queuedDeletes();
        assertEquals(List.of("a", "c"), events.stream().map(DocumentEvent::getId).toList());
        final var generation = events.getFirst().getPendingGeneration();
        assertTrue(events.stream().allMatch(event -> event.getPendingGeneration() == generation));
        assertEquals(rows.getFirst().getPage(), events.getFirst().getEntity().page());
        assertEquals(rows.getFirst().getLength(), events.getFirst().getEntity().byteSize());
        assertTrue(pendingIndexWrites.idsFor(PROJECT, COLL).containsAll(List.of("a", "c")));
        assertFalse(pendingIndexWrites.idsFor(PROJECT, COLL).contains("b"));
    }

    @Test
    public void test_page_occupancy_drops_by_the_deleted_rows() throws Exception {
        save("a", "b", "c");
        final var rows = cache.getPkIndexAndLoadIfNecessary(PROJECT, COLL);
        final var page = rows.getFirst().getPage();
        final var before = cache.getAdminPageEntry(PROJECT, COLL, page);
        final var sizeBefore = before.getSizeBytes();
        final var countBefore = before.getDocumentCount();
        final var freed = rows.get(0).getLength() + rows.get(1).getLength();

        DeleteOperationHelper.executeBulkDelete(PROJECT, COLL, List.of("a", "b"), sink, true);

        final var after = cache.getAdminPageEntry(PROJECT, COLL, page);
        assertEquals(sizeBefore - freed, after.getSizeBytes());
        assertEquals(countBefore - 2, after.getDocumentCount());
    }

    @Test
    public void test_a_page_the_batch_empties_is_truncated_and_its_row_kept() throws Exception {
        save("a", "b", "c");
        final var page = cache.getPkIndexAndLoadIfNecessary(PROJECT, COLL).getFirst().getPage();

        DeleteOperationHelper.executeBulkDelete(PROJECT, COLL, List.of("a", "b", "c"), sink, true);

        assertEquals(0L, fs.pageFileLength(PROJECT, COLL, page));
        final var row = cache.getAdminPageEntry(PROJECT, COLL, page);
        assertNotNull(row, "the page row is kept so first-fit reuses the page");
        assertEquals(0L, row.getSizeBytes());
        assertEquals(0, row.getDocumentCount());
        assertEquals(List.of(), residentIds());
    }

    @Test
    public void test_deleted_documents_leave_the_document_cache() throws Exception {
        save("a", "b");
        for (final var row : cache.getPkIndexAndLoadIfNecessary(PROJECT, COLL)) {
            cache.getById(PROJECT, COLL, row);
        }
        final var resident = cache.userCache().getCachedCollection(PROJECT, COLL);
        assertTrue(resident.containsKey("a"));

        DeleteOperationHelper.executeBulkDelete(PROJECT, COLL, List.of("a"), sink, true);

        assertFalse(resident.containsKey("a"));
        assertTrue(resident.containsKey("b"));
    }

    @Test
    public void test_a_batch_that_names_no_stored_id_writes_nothing() throws Exception {
        save("a");

        final var deleted = DeleteOperationHelper.executeBulkDelete(PROJECT, COLL, List.of("x", "y"), sink, true);

        assertEquals(List.of(), deleted);
        assertEquals(List.of("a"), residentIds());
        assertEquals(List.of(), queuedDeletes());
        assertEquals(List.of(), dirtied);
    }

    @Test
    public void test_a_throw_at_the_commit_point_leaves_the_pk_list_intact() throws Exception {
        save("a", "b", "c");
        pendingIndexWrites.clearCollection(PROJECT, COLL);
        TestUtils.setPrivateField(faultInjector, "enabled", true);
        TestUtils.setPrivateField(faultInjector, "halt", (IntConsumer) _ -> {
            throw new IllegalStateException("halted at the commit point");
        });
        faultInjector.arm(FaultPoint.PK_ROW_COMMITTED, FaultAction.HALT, Cache.getCollectionIdentifier(PROJECT, COLL));

        assertThrows(IllegalStateException.class,
                () -> DeleteOperationHelper.executeBulkDelete(PROJECT, COLL, List.of("a", "b"), sink, true));

        assertEquals(List.of("a", "b", "c"), residentIds());
        assertFalse(pendingIndexWrites.idsFor(PROJECT, COLL).contains("a"));
        assertEquals(List.of(), queuedDeletes());
        assertEquals(List.of(), dirtied);
    }
}
