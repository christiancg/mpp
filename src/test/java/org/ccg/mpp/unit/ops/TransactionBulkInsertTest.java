package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.UUID;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.CommitTransactionRequest;
import org.ccg.mpp.ops.req.DeleteRequest;
import org.ccg.mpp.ops.req.FindByIdRequest;
import org.ccg.mpp.ops.req.StartTransactionRequest;
import org.ccg.mpp.ops.resp.FindByIdResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class TransactionBulkInsertTest {
    private static final String EXISTS = ErrorCode.DOCUMENT_ALREADY_EXISTS.getCode();
    private static final long COLD_TRIGGER_TIMEOUT_MS = 30_000L;
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final Configuration configuration = Configuration.getInstance();

    @BeforeAll
    static void setUp() throws Exception {
        BeforeTriggerTestSupport.setUpAll();
    }

    @AfterAll
    static void tearDown() throws Exception {
        BeforeTriggerTestSupport.tearDownAll();
    }

    @BeforeEach
    void reset() throws Exception {
        BeforeTriggerTestSupport.reset();
        TestUtils.setPrivateField(configuration, "beforeTriggerTimeoutMs", COLD_TRIGGER_TIMEOUT_MS);
    }

    private static BulkSaveRequest batch(boolean failOnUpdate, String name, String... ids) {
        final var documents = new ArrayList<JsonObject>();
        for (final var id : ids) {
            final var document = new JsonObject();
            document.addProperty("_id", id);
            document.addProperty("name", name);
            documents.add(document);
        }
        final var request = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocuments(documents);
        request.setFailOnUpdate(failOnUpdate);
        return request;
    }

    private void store(String... ids) {
        assertEquals(OperationStatus.OK, processor.processMessage(batch(false, "stored", ids)).getStatus());
    }

    private OperationResponse insertAll(UUID client, String... ids) {
        return processor.processMessage(batch(true, "inserted", ids), client);
    }

    private UUID begin() {
        final var client = BeforeTriggerTestSupport.newClient();
        assertEquals(OperationStatus.OK, processor.processMessage(new StartTransactionRequest(), client).getStatus());
        return client;
    }

    private void commit(UUID client) {
        assertEquals(OperationStatus.OK, processor.processMessage(new CommitTransactionRequest(), client).getStatus());
    }

    private String nameOf(String id) {
        final var request = new FindByIdRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.set_id(id);
        return processor.processMessage(request) instanceof FindByIdResponse found
                ? found.getDocument().get("name").asJsonString().getValue()
                : null;
    }

    @Test
    public void test_a_batch_with_a_committed_id_buffers_nothing_and_the_transaction_commits() {
        store("bt-c");
        final var client = begin();

        final var refused = insertAll(client, "bt-new", "bt-c");
        assertEquals(EXISTS, refused.getErrorCode());
        assertEquals(ErrorCode.DOCUMENT_ALREADY_EXISTS.getDefaultMessage() + ": bt-c", refused.getMessage());
        assertEquals(OperationStatus.OK, insertAll(client, "bt-other").getStatus());
        commit(client);

        assertNull(nameOf("bt-new"));
        assertEquals("stored", nameOf("bt-c"));
        assertEquals("inserted", nameOf("bt-other"));
    }

    @Test
    public void test_a_batch_with_an_id_the_transaction_buffered_is_refused() {
        final var client = begin();

        assertEquals(OperationStatus.OK, insertAll(client, "bt-own").getStatus());
        assertEquals(EXISTS, insertAll(client, "bt-own", "bt-own2").getErrorCode());
        commit(client);

        assertEquals("inserted", nameOf("bt-own"));
        assertNull(nameOf("bt-own2"));
    }

    @Test
    public void test_a_batch_after_the_transaction_deleted_the_id_is_accepted() {
        store("bt-d");
        final var client = begin();
        final var delete = new DeleteRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        delete.set_id("bt-d");

        assertEquals(OperationStatus.OK, processor.processMessage(delete, client).getStatus());
        assertEquals(OperationStatus.OK, insertAll(client, "bt-d").getStatus());
        commit(client);

        assertEquals("inserted", nameOf("bt-d"));
    }

    @Test
    public void test_a_refused_batch_runs_no_before_trigger() throws Exception {
        store("bt-h");
        BeforeTriggerTestSupport.installBeforeTrigger("veto", "veto",
                "export default (d) => { throw new Error('triggered'); };", EventType.CREATED, EventType.UPDATED);
        final var client = begin();

        assertEquals(EXISTS, insertAll(client, "bt-first", "bt-h").getErrorCode());
        final var triggered = insertAll(client, "bt-first");
        assertTrue(triggered.getMessage().contains("triggered"), triggered.getMessage());
        commit(client);
    }
}
