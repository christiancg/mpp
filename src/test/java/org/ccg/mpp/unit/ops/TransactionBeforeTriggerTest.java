package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.CommitTransactionRequest;
import org.ccg.mpp.ops.req.DeleteRequest;
import org.ccg.mpp.ops.req.FindByIdRequest;
import org.ccg.mpp.ops.req.RollbackTransactionRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.req.StartTransactionRequest;
import org.ccg.mpp.ops.resp.BulkSaveResponse;
import org.ccg.mpp.ops.resp.FindByIdResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class TransactionBeforeTriggerTest {
    private static final Configuration configuration = Configuration.getInstance();
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);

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
    }

    private void installBeforeTrigger(String name, String procedure, String source, EventType... events)
            throws Exception {
        BeforeTriggerTestSupport.installBeforeTrigger(name, procedure, source, events);
    }

    private UUID newClient() {
        return BeforeTriggerTestSupport.newClient();
    }

    private static JsonObject document(String id) {
        return BeforeTriggerTestSupport.document(id);
    }

    private org.ccg.mpp.ops.resp.OperationResponse save(String id, UUID clientId) {
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocument(document(id));
        request.set_id(id);
        return processor.processMessage(request, clientId);
    }

    private JsonObject find(String id) {
        final var request = new FindByIdRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.set_id(id);
        final var response = processor.processMessage(request);
        return response instanceof FindByIdResponse found ? found.getDocument() : null;
    }

    @Test
    public void test_buffer_save_applies_the_replacement() throws Exception {
        installBeforeTrigger("calc", "calc", "export default (d) => ({ ...d, total: d.qty * d.price });",
                EventType.CREATED, EventType.UPDATED);
        final var client = newClient();
        processor.processMessage(new StartTransactionRequest(), client);
        assertEquals(OperationStatus.OK, save("t1", client).getStatus());
        assertEquals(OperationStatus.OK, processor.processMessage(new CommitTransactionRequest(), client).getStatus());
        assertEquals(20.0, Objects.requireNonNull(find("t1")).get("total").asJsonNumber().getValue().doubleValue());
    }

    @Test
    public void test_buffer_save_rejection_buffers_nothing() throws Exception {
        installBeforeTrigger("veto", "veto", "export default (d) => { throw new Error('nope'); };", EventType.CREATED,
                EventType.UPDATED);
        final var client = newClient();
        processor.processMessage(new StartTransactionRequest(), client);
        assertEquals(ErrorCode.BEFORE_TRIGGER_REJECTED.getCode(), save("t2", client).getErrorCode());
        processor.processMessage(new CommitTransactionRequest(), client);
        assertNull(find("t2"));
    }

    // The ordering that matters: a trigger can inflate a document past maxDocumentBytes, so the replacement has
    // to be size-checked rather than only the caller's own document.
    @Test
    public void test_a_replacement_is_size_checked() throws Exception {
        installBeforeTrigger("fat", "fat", "export default (d) => ({ ...d, blob: 'x'.repeat(3000) });",
                EventType.CREATED, EventType.UPDATED);
        TestUtils.setPrivateField(configuration, "maxDocumentBytes", 1_000L);
        try {
            final var client = newClient();
            processor.processMessage(new StartTransactionRequest(), client);
            assertEquals(ErrorCode.DOCUMENT_TOO_LARGE.getCode(), save("t3", client).getErrorCode());
        } finally {
            TestUtils.setPrivateField(configuration, "maxDocumentBytes", 1_048_576L);
        }
    }

    @Test
    public void test_buffer_bulk_save_applies_the_replacement() throws Exception {
        installBeforeTrigger("calc", "calc", "export default (d) => ({ ...d, total: d.qty * d.price });",
                EventType.CREATED, EventType.UPDATED);
        final var client = newClient();
        processor.processMessage(new StartTransactionRequest(), client);
        final var request = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocuments(List.of(document("t4"), document("t5")));
        assertEquals(OperationStatus.OK, processor.processMessage(request, client).getStatus());
        assertEquals(OperationStatus.OK, processor.processMessage(new CommitTransactionRequest(), client).getStatus());
        assertEquals(20.0, Objects.requireNonNull(find("t4")).get("total").asJsonNumber().getValue().doubleValue());
        assertEquals(20.0, Objects.requireNonNull(find("t5")).get("total").asJsonNumber().getValue().doubleValue());
    }

    @Test
    public void test_buffer_bulk_save_rejection_buffers_nothing() throws Exception {
        installBeforeTrigger("veto", "veto",
                "export default (d) => { if (d._id === 't7') { throw new Error('no'); } };", EventType.CREATED,
                EventType.UPDATED);
        final var client = newClient();
        processor.processMessage(new StartTransactionRequest(), client);
        final var request = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocuments(List.of(document("t6"), document("t7")));
        assertEquals(ErrorCode.BEFORE_TRIGGER_REJECTED.getCode(),
                processor.processMessage(request, client).getErrorCode());
        processor.processMessage(new CommitTransactionRequest(), client);
        assertNull(find("t6"));
        assertNull(find("t7"));
    }

    @Test
    public void test_buffer_delete_veto_leaves_the_document() throws Exception {
        assertEquals(OperationStatus.OK, save("t8", newClient()).getStatus());
        installBeforeTrigger("lock", "lock", "export default (d) => { throw new Error('locked'); };",
                EventType.DELETED);
        final var client = newClient();
        processor.processMessage(new StartTransactionRequest(), client);
        final var request = new DeleteRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.set_id("t8");
        assertEquals(ErrorCode.BEFORE_TRIGGER_REJECTED.getCode(),
                processor.processMessage(request, client).getErrorCode());
        processor.processMessage(new CommitTransactionRequest(), client);
        assertNotNull(find("t8"));
    }

    @Test
    public void test_buffer_delete_proceeds_when_the_trigger_accepts() throws Exception {
        assertEquals(OperationStatus.OK, save("t9", newClient()).getStatus());
        installBeforeTrigger("ok", "oktrigger", "export default (d) => { };", EventType.DELETED);
        final var client = newClient();
        processor.processMessage(new StartTransactionRequest(), client);
        final var request = new DeleteRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.set_id("t9");
        assertEquals(OperationStatus.OK, processor.processMessage(request, client).getStatus());
        assertEquals(OperationStatus.OK, processor.processMessage(new CommitTransactionRequest(), client).getStatus());
        assertNull(find("t9"));
    }

    private void vetoOn(String id) throws Exception {
        installBeforeTrigger("veto", "veto",
                "export default (d) => { if (d._id === '" + id + "') { throw new Error('no'); } };", EventType.CREATED,
                EventType.UPDATED);
    }

    private void bulkRejectedAt(UUID client, String keptId, String vetoedId) {
        final var request = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocuments(List.of(document(keptId), document(vetoedId)));
        assertEquals(ErrorCode.BEFORE_TRIGGER_REJECTED.getCode(),
                processor.processMessage(request, client).getErrorCode());
    }

    @Test
    public void test_a_rejected_bulk_save_leaves_no_overlay_entries() throws Exception {
        vetoOn("t20");
        final var client = newClient();
        processor.processMessage(new StartTransactionRequest(), client);
        try {
            bulkRejectedAt(client, "t19", "t20");

            final var request = new FindByIdRequest(TestGlobals.PROJECT, TestGlobals.COLL);
            request.set_id("t19");
            assertEquals(OperationStatus.NOT_FOUND, processor.processMessage(request, client).getStatus(),
                    "an object from a refused bulk save must not be readable through the transaction's overlay");
        } finally {
            processor.processMessage(new RollbackTransactionRequest(), client);
        }
    }

    @Test
    public void test_a_later_save_of_a_rejected_id_is_classified_as_an_insert() throws Exception {
        vetoOn("t22");
        final var client = newClient();
        processor.processMessage(new StartTransactionRequest(), client);
        try {
            bulkRejectedAt(client, "t21", "t22");

            final var retry = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
            retry.setDocuments(List.of(document("t21")));
            final var response = (BulkSaveResponse) processor.processMessage(retry, client);

            assertEquals(List.of("t21"), response.getInsertedIds(),
                    "a phantom overlay entry would classify the retry as an update and fire the wrong event");
            assertTrue(response.getUpdatedIds().isEmpty());
        } finally {
            processor.processMessage(new RollbackTransactionRequest(), client);
        }
    }

    @Test
    public void test_an_idless_transactional_save_whose_trigger_drops_the_id_is_refused() throws Exception {
        installBeforeTrigger("freshTx", "freshTx", "export default () => ({ fresh: true });", EventType.CREATED);
        final var client = newClient();
        processor.processMessage(new StartTransactionRequest(), client);
        final var object = new JsonObject();
        object.add("qty", new JsonNumber(1));
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocument(object);

        assertEquals(ErrorCode.BEFORE_TRIGGER_REJECTED.getCode(),
                processor.processMessage(request, client).getErrorCode());
        processor.processMessage(new org.ccg.mpp.ops.req.RollbackTransactionRequest(), client);
    }
}
