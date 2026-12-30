package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.ccg.mpp.bckg_ops.BackgroundTaskManager;
import org.ccg.mpp.bckg_ops.PendingIndexWrites;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.admin.PageOccupancyReconciler;
import org.ccg.mpp.ops.index.IndexOperationHelper;
import org.ccg.mpp.ops.req.CreateIndexRequest;
import org.ccg.mpp.ops.req.ReindexRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.resp.PrimaryKeyReindexResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ReindexPrimaryKeyEvictionTest {
    private static final String TAG = "tag";

    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final FileSystem realFs = IocContainer.get(FileSystem.class);
    private final Cache cache = IocContainer.get(Cache.class);
    private final ResourceLocking locks = IocContainer.get(ResourceLocking.class);
    private final PendingIndexWrites pendingIndexWrites = IocContainer.get(PendingIndexWrites.class);
    private BackgroundTaskManager originalTaskManager;

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        originalTaskManager = TestUtils.getPrivateStaticField(PageOccupancyReconciler.class, "taskManager",
                BackgroundTaskManager.class);
        TestUtils.setPrivateStaticField(PageOccupancyReconciler.class, "taskManager", new BackgroundTaskManager());
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.setPrivateStaticField(IndexOperationHelper.class, "fs", realFs);
        TestUtils.setPrivateStaticField(PageOccupancyReconciler.class, "taskManager", originalTaskManager);
        pendingIndexWrites.clearCollection(TestGlobals.PROJECT, TestGlobals.COLL);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private void save(String id) {
        final var object = new JsonObject();
        object.addProperty("_id", id);
        object.addProperty(TAG, "tag-" + id);
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocument(object);
        assertEquals(OperationStatus.OK, processor.processMessage(request).getStatus());
    }

    private record AtPlan(boolean pkResident, boolean fieldIndexResident) {
    }

    @Test
    public void rebuildEvictsResidentFirst() throws Exception {
        save("a");
        save("b");
        assertEquals(OperationStatus.OK, processor
                .processMessage(new CreateIndexRequest(TestGlobals.PROJECT, TestGlobals.COLL, TAG)).getStatus());
        final var tagIndex = Cache.getIndexIdentifier(TAG, String.class);
        final List<?> pk;
        locks.lock(TestGlobals.PROJECT, TestGlobals.COLL);
        try {
            pk = cache.userCache().getPkIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL);
            cache.getFieldIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL, TAG, String.class);
        } finally {
            locks.release(TestGlobals.PROJECT, TestGlobals.COLL);
        }
        assertNotNull(cache.residentFieldIndex(TestGlobals.PROJECT, TestGlobals.COLL, tagIndex));
        assertTrue(cache.userCache().isResidentPkIndex(TestGlobals.PROJECT, TestGlobals.COLL, cast(pk)));
        final var spied = spy(realFs);
        TestUtils.setPrivateStaticField(IndexOperationHelper.class, "fs", spied);
        final var seen = new CopyOnWriteArrayList<AtPlan>();
        doAnswer(invocation -> {
            seen.add(new AtPlan(cache.userCache().isResidentPkIndex(TestGlobals.PROJECT, TestGlobals.COLL, cast(pk)),
                    cache.residentFieldIndex(TestGlobals.PROJECT, TestGlobals.COLL, tagIndex) != null));
            return invocation.callRealMethod();
        }).when(spied).planPkRebuild(eq(TestGlobals.PROJECT), eq(TestGlobals.COLL));

        final var response = processor
                .processMessage(new ReindexRequest(TestGlobals.PROJECT, TestGlobals.COLL, List.of(), true));

        assertInstanceOf(PrimaryKeyReindexResponse.class, response);
        assertEquals(List.of(new AtPlan(false, false)), seen,
                "the plan holds its own copy of every row, so the resident ones must not stay alive beside it");
    }

    @SuppressWarnings("unchecked")
    private static <T> T cast(Object value) {
        return (T) value;
    }
}
