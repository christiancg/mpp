package org.ccg.mpp.test;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.ccg.mpp.bckg_ops.BackgroundTaskManager;
import org.ccg.mpp.bckg_ops.EventProcessorHelper;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.CreateIndexRequest;
import org.ccg.mpp.ops.req.DeleteRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.resp.OperationResponse;

public final class UniqueIndexFixture {
    private final EJson eJson = new EJson();
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final BackgroundTaskManager backgroundTasks = IocContainer.get(BackgroundTaskManager.class);
    private final Cache cache = IocContainer.get(Cache.class);

    public JsonObject document(String json) {
        return eJson.fromJson(json, JsonObject.class);
    }

    public SaveRequest saveRequest(String json) {
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocument(document(json));
        return request;
    }

    public OperationResponse save(String json) {
        return processor.processMessage(saveRequest(json));
    }

    public BulkSaveRequest bulkRequest(String... documents) {
        final var request = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocuments(Stream.of(documents).map(this::document).collect(Collectors.toList()));
        return request;
    }

    public OperationResponse bulkSave(String... documents) {
        return processor.processMessage(bulkRequest(documents));
    }

    public OperationResponse delete(String id) {
        final var request = new DeleteRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.set_id(id);
        return processor.processMessage(request);
    }

    public OperationResponse createIndex(String indexName, boolean unique) {
        final var request = new CreateIndexRequest(TestGlobals.PROJECT, TestGlobals.COLL, indexName);
        request.setUnique(unique);
        return processor.processMessage(request);
    }

    public void unique(String indexName) {
        assertAccepted(createIndex(indexName, true));
    }

    public void runBackgroundMaintenance() throws Exception {
        final var queued = TestUtils.queuedBackgroundEvents(backgroundTasks);
        TestUtils.discardQueuedBackgroundEvents(backgroundTasks);
        for (final var event : queued) {
            EventProcessorHelper.processEvent(event);
        }
    }

    public Set<String> storedIds() throws Exception {
        try (var documents = cache.streamCollection(TestGlobals.PROJECT, TestGlobals.COLL)) {
            return documents.map(entry -> entry.getData().get(Globals.PK_FIELD).asJsonString().getValue())
                    .collect(Collectors.toCollection(TreeSet::new));
        }
    }

    public static void assertAccepted(OperationResponse response) {
        assertEquals(OperationStatus.OK, response.getStatus(), response.getMessage());
    }

    public static void assertDuplicate(OperationResponse response) {
        assertEquals(ErrorCode.DUPLICATE_KEY.getCode(), response.getErrorCode(), response.getMessage());
    }

    public static void assertCollision(String refused, String holder, OperationResponse response) {
        assertDuplicate(response);
        assertEquals(ErrorCode.DUPLICATE_KEY.getDefaultMessage() + ": email (document " + refused
                + " has the same value as " + holder + ")", response.getMessage());
    }
}
