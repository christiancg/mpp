package org.ccg.mpp.unit.ops.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mockStatic;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.bckg_ops.EventProcessorHelper;
import org.ccg.mpp.bckg_ops.events.CollectionUsageFlushEvent;
import org.ccg.mpp.cache.AccessKind;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cache.MemoryManagement;
import org.ccg.mpp.cache.UsageCounter;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.admin.AdminCollectionUsageEntry;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.fs.RecordingForcer;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.admin.PageRowWriteBack;
import org.ccg.mpp.ops.req.CreateCollectionRequest;
import org.ccg.mpp.ops.req.DropCollectionRequest;
import org.ccg.mpp.ops.req.DropProjectRequest;
import org.ccg.mpp.test.PlatformSupport;
import org.ccg.mpp.test.RequiresDirectorySync;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

public class AdminUsageBatchTest {
    private static final String USAGE_LOG = Globals.ADMIN_COLLECTION_USAGE_COLLECTION_NAME + Globals.WAL_FILE_EXTENSION;

    private final Cache cache = IocContainer.get(Cache.class);
    private final FileSystem fs = IocContainer.get(FileSystem.class);
    private final MemoryManagement memoryManagement = IocContainer.get(MemoryManagement.class);
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private RecordingForcer recorder;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        TestUtils.resetUsageCounters(TestUtils.usageTrackerOf(memoryManagement));
        memoryManagement.takeDirtyUsage();
        recorder = RecordingForcer.install(PlatformSupport.directorySync());
    }

    @AfterEach
    public void tearDown() throws Exception {
        PageRowWriteBack.flushAll();
        recorder.close();
        memoryManagement.takeDirtyUsage();
        TestUtils.resetUsageCounters(TestUtils.usageTrackerOf(memoryManagement));
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private UsageCounter touched(AccessKind kind, String indexKey) {
        memoryManagement.recordAccess(kind, TestGlobals.PROJECT, TestGlobals.COLL, indexKey);
        return memoryManagement.getCounter(kind, TestGlobals.PROJECT, TestGlobals.COLL, indexKey);
    }

    private long usageLogForces() {
        return recorder.forcedNames().stream().filter(USAGE_LOG::equals).count();
    }

    private long rowsOnDisk(String id) throws IOException {
        return fs.readWholePkIndexFile(Globals.ADMIN_PROJECT_NAME, Globals.ADMIN_COLLECTION_USAGE_COLLECTION_NAME)
                .stream().filter(pk -> pk.getValue().equals(id)).count();
    }

    private AdminCollectionUsageEntry storedRow(String indexKey) throws Exception {
        final var pk = cache.getPkIndexCollectionUsage(
                AdminCollectionUsageEntry.buildId(TestGlobals.PROJECT, TestGlobals.COLL, indexKey));
        final var entry = fs.getById(pk);
        final var data = entry.getData();
        data.addProperty(Globals.PK_FIELD, entry.get_id());
        return AdminCollectionUsageEntry.fromJsonObject(data);
    }

    @Test
    @RequiresDirectorySync
    public void test_three_hundred_counters_are_one_write_ahead_log_record() throws Exception {
        AdminOperationHelper.flushCollectionUsage(List.of(touched(AccessKind.COLLECTION, null)));
        final var counters = new ArrayList<UsageCounter>();
        for (var i = 0; i < 300; i++) {
            counters.add(touched(AccessKind.FIELD_INDEX, "field" + i));
        }
        final var before = usageLogForces();

        AdminOperationHelper.flushCollectionUsage(counters);

        assertEquals(1, usageLogForces() - before);
        for (var i = 0; i < 300; i += 37) {
            assertEquals(1,
                    rowsOnDisk(AdminCollectionUsageEntry.buildId(TestGlobals.PROJECT, TestGlobals.COLL, "field" + i)));
        }
    }

    @Test
    public void test_a_second_flush_replaces_existing_rows_and_inserts_new_ones() throws Exception {
        final var first = touched(AccessKind.FIELD_INDEX, "kept");
        AdminOperationHelper.flushCollectionUsage(List.of(first));
        touched(AccessKind.FIELD_INDEX, "kept");
        final var fresh = touched(AccessKind.FIELD_INDEX, "fresh");

        AdminOperationHelper.flushCollectionUsage(List.of(first, fresh));

        assertEquals(1, rowsOnDisk(AdminCollectionUsageEntry.buildId(TestGlobals.PROJECT, TestGlobals.COLL, "kept")));
        assertEquals(2L, storedRow("kept").getAccessCount());
        assertEquals(1L, storedRow("fresh").getAccessCount());
    }

    @Test
    public void test_counters_sharing_a_row_id_write_the_last_one() throws Exception {
        final var collection = touched(AccessKind.COLLECTION, null);
        final var pkIndex = touched(AccessKind.PK_INDEX, null);
        touched(AccessKind.PK_INDEX, null);

        AdminOperationHelper.flushCollectionUsage(List.of(collection, pkIndex));

        assertEquals(1, rowsOnDisk(AdminCollectionUsageEntry.buildId(TestGlobals.PROJECT, TestGlobals.COLL, "")));
        assertEquals(AccessKind.PK_INDEX, storedRow("").getKind());
        assertEquals(2L, storedRow("").getAccessCount());
    }

    @Test
    public void test_a_dropped_collection_or_a_forgotten_counter_writes_no_row() throws Exception {
        memoryManagement.recordAccess(AccessKind.COLLECTION, "noSuchProject", "noSuchColl", null);
        final var unregistered = memoryManagement.getCounter(AccessKind.COLLECTION, "noSuchProject", "noSuchColl",
                null);
        final var forgotten = touched(AccessKind.FIELD_INDEX, "forgotten");
        memoryManagement.clearCounter(AccessKind.FIELD_INDEX, TestGlobals.PROJECT, TestGlobals.COLL, "forgotten");
        final var admin = new UsageCounter(AccessKind.COLLECTION, Globals.ADMIN_PROJECT_NAME, "projects", null, 1L, 1L);

        AdminOperationHelper.flushCollectionUsage(List.of(unregistered, forgotten, admin));

        assertNull(
                cache.getPkIndexCollectionUsage(AdminCollectionUsageEntry.buildId("noSuchProject", "noSuchColl", "")));
        assertNull(cache.getPkIndexCollectionUsage(
                AdminCollectionUsageEntry.buildId(TestGlobals.PROJECT, TestGlobals.COLL, "forgotten")));
        assertNull(cache.getPkIndexCollectionUsage(
                AdminCollectionUsageEntry.buildId(Globals.ADMIN_PROJECT_NAME, "projects", "")));
    }

    @Test
    public void test_a_failed_flush_puts_its_counters_back() throws Exception {
        final var counter = touched(AccessKind.FIELD_INDEX, "requeued");
        try (var helper = mockStatic(AdminOperationHelper.class, Mockito.CALLS_REAL_METHODS)) {
            helper.when(() -> AdminOperationHelper.flushCollectionUsage(anyList()))
                    .thenThrow(new IOException("disk full"));

            assertThrows(IOException.class,
                    () -> EventProcessorHelper.processMaintenance(new CollectionUsageFlushEvent()));
        }

        final var dirty = memoryManagement.takeDirtyUsage();
        assertEquals(List.of(counter), dirty, "a counter whose flush failed is never lost");
        AdminOperationHelper.flushCollectionUsage(dirty);
        assertNotNull(storedRow("requeued"));
    }

    private List<UsageCounter> touchedFields(int count) {
        final var counters = new ArrayList<UsageCounter>();
        for (var i = 0; i < count; i++) {
            counters.add(touched(AccessKind.FIELD_INDEX, "field" + i));
        }
        return counters;
    }

    private String fieldRow(int index) {
        return AdminCollectionUsageEntry.buildId(TestGlobals.PROJECT, TestGlobals.COLL, "field" + index);
    }

    @Test
    @RequiresDirectorySync
    public void dropDeletesUsageRowsInOneWrite() throws Exception {
        AdminOperationHelper.flushCollectionUsage(touchedFields(300));
        assertEquals(OperationStatus.OK,
                processor.processMessage(new CreateCollectionRequest(TestGlobals.PROJECT, "otherColl")).getStatus());
        memoryManagement.recordAccess(AccessKind.COLLECTION, TestGlobals.PROJECT, "otherColl", null);
        AdminOperationHelper.flushCollectionUsage(
                List.of(memoryManagement.getCounter(AccessKind.COLLECTION, TestGlobals.PROJECT, "otherColl", null)));
        final var otherRow = AdminCollectionUsageEntry.buildId(TestGlobals.PROJECT, "otherColl", "");
        final var before = usageLogForces();

        assertEquals(OperationStatus.OK,
                processor.processMessage(new DropCollectionRequest(TestGlobals.PROJECT, TestGlobals.COLL)).getStatus());

        assertEquals(1, usageLogForces() - before, "300 usage rows go in one forced record");
        for (var i = 0; i < 300; i += 37) {
            assertNull(cache.getPkIndexCollectionUsage(fieldRow(i)));
            assertEquals(0, rowsOnDisk(fieldRow(i)));
        }
        assertNotNull(cache.getPkIndexCollectionUsage(otherRow), "another collection's row is kept");
    }

    @Test
    public void dropProjectDeletesEveryUsageRowOfIt() throws Exception {
        AdminOperationHelper.flushCollectionUsage(touchedFields(5));

        assertEquals(OperationStatus.OK,
                processor.processMessage(new DropProjectRequest(TestGlobals.PROJECT)).getStatus());

        for (var i = 0; i < 5; i++) {
            assertNull(cache.getPkIndexCollectionUsage(fieldRow(i)));
            assertEquals(0, rowsOnDisk(fieldRow(i)));
        }
    }

    @Test
    @RequiresDirectorySync
    public void cleanupDeletesExpiredInOneWrite() throws Exception {
        AdminOperationHelper.flushCollectionUsage(touchedFields(300));
        final var before = usageLogForces();

        AdminOperationHelper.cleanupCollectionUsage(TimeUnit.DAYS.toMillis(1));

        assertEquals(0, usageLogForces() - before, "nothing expired, nothing written");
        assertNotNull(cache.getPkIndexCollectionUsage(fieldRow(0)));

        AdminOperationHelper.cleanupCollectionUsage(-TimeUnit.MINUTES.toMillis(1));

        assertEquals(1, usageLogForces() - before, "300 expired rows go in one forced record");
        for (var i = 0; i < 300; i += 37) {
            assertNull(cache.getPkIndexCollectionUsage(fieldRow(i)));
            assertEquals(0, rowsOnDisk(fieldRow(i)));
            assertNull(memoryManagement.getCounter(AccessKind.FIELD_INDEX, TestGlobals.PROJECT, TestGlobals.COLL,
                    "field" + i));
        }
    }
}
