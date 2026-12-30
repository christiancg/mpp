package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.RollbackTransactionRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.req.StartTransactionRequest;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class TransactionBeforeTriggerSizeTest {
    private static final long SMALL_ENTRY_CAP = 1_000L;
    private static final long DEFAULT_ENTRY_CAP = 1_048_576L;
    private static final Configuration configuration = Configuration.getInstance();
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);

    @BeforeAll
    static void setUp() throws Exception {
        BeforeTriggerTestSupport.setUpAll();
    }

    @AfterAll
    static void tearDown() throws Exception {
        TestUtils.setPrivateField(configuration, "maxDocumentBytes", DEFAULT_ENTRY_CAP);
        BeforeTriggerTestSupport.tearDownAll();
    }

    @BeforeEach
    void reset() throws Exception {
        BeforeTriggerTestSupport.reset();
        TestUtils.setPrivateField(configuration, "maxDocumentBytes", SMALL_ENTRY_CAP);
    }

    private static void installBlobStrippingTrigger() throws Exception {
        BeforeTriggerTestSupport.installBeforeTrigger("strip", "strip",
                "export default (d) => { const { blob, ...rest } = d; return rest; };", EventType.CREATED,
                EventType.UPDATED);
    }

    private UUID transactionalClient() {
        final var client = BeforeTriggerTestSupport.newClient();
        processor.processMessage(new StartTransactionRequest(), client);
        return client;
    }

    private static JsonObject oversized(String id) {
        final var object = new JsonObject();
        object.add("_id", new JsonString(id));
        object.add("blob", new JsonString("x".repeat(3_000)));
        return object;
    }

    private OperationResponse save(String id, UUID clientId) {
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocument(oversized(id));
        request.set_id(id);
        return clientId == null ? processor.processMessage(request) : processor.processMessage(request, clientId);
    }

    private OperationResponse bulkSave(UUID clientId, String... ids) {
        final var request = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocuments(java.util.Arrays.stream(ids).map(TransactionBeforeTriggerSizeTest::oversized).toList());
        return processor.processMessage(request, clientId);
    }

    private void rollback(UUID clientId) {
        processor.processMessage(new RollbackTransactionRequest(), clientId);
    }

    @Test
    public void test_a_trigger_that_shrinks_an_oversized_document_is_accepted_in_and_out_of_a_transaction()
            throws Exception {
        installBlobStrippingTrigger();

        assertEquals(OperationStatus.OK, save("standalone", null).getStatus());
        final var client = transactionalClient();
        try {
            assertEquals(OperationStatus.OK, save("buffered", client).getStatus(),
                    "the transaction must size-check the document the trigger produced, as the standalone path does");
        } finally {
            rollback(client);
        }
    }

    @Test
    public void test_a_trigger_that_shrinks_an_oversized_bulk_is_accepted_in_a_transaction() throws Exception {
        installBlobStrippingTrigger();
        final var client = transactionalClient();
        try {
            assertEquals(OperationStatus.OK, bulkSave(client, "bulk-a", "bulk-b").getStatus());
        } finally {
            rollback(client);
        }
    }

    @Test
    public void test_an_oversized_document_without_a_trigger_is_refused_in_a_transaction() {
        final var client = transactionalClient();
        try {
            assertEquals(ErrorCode.DOCUMENT_TOO_LARGE.getCode(), save("refused", client).getErrorCode());
            assertEquals(ErrorCode.DOCUMENT_TOO_LARGE.getCode(), bulkSave(client, "refused-bulk").getErrorCode());
        } finally {
            rollback(client);
        }
    }

    @Test
    public void test_a_duplicate_bulk_id_is_still_refused_before_any_trigger() {
        final var client = transactionalClient();
        try {
            assertEquals(ErrorCode.DUPLICATE_ID.getCode(), bulkSave(client, "twice", "twice").getErrorCode());
        } finally {
            rollback(client);
        }
    }
}
