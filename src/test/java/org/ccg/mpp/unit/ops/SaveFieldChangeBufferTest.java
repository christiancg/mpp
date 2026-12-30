package org.ccg.mpp.unit.ops;

import static org.ccg.mpp.test.FieldChangeRequests.compare;
import static org.ccg.mpp.test.FieldChangeRequests.increment;
import static org.ccg.mpp.test.FieldChangeRequests.saveMessage;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.data.admin.AdminUserEntry;
import org.ccg.mpp.data.auth.PermissionLevel;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.TransactionOperationHelper;
import org.ccg.mpp.ops.req.DeleteRequest;
import org.ccg.mpp.ops.req.FindByIdRequest;
import org.ccg.mpp.ops.req.RequestParser;
import org.ccg.mpp.ops.resp.ConditionalSaveResponse;
import org.ccg.mpp.ops.resp.FindByIdResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class SaveFieldChangeBufferTest {
    private static final String WRITER = "tx_field_updater";
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final ClientTracker clientTracker = IocContainer.get(ClientTracker.class);
    private final Configuration configuration = Configuration.getInstance();
    private UUID clientId;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        AdminOperationHelper.saveUserEntry(new AdminUserEntry(WRITER, "h", false, Set.of(), new HashMap<>(),
                new HashMap<>(Map.of(TestGlobals.PROJECT + "|" + TestGlobals.COLL, PermissionLevel.READ_WRITE))));
        for (final var id : new String[]{"a", "b"}) {
            assertEquals(OperationStatus.OK, processor
                    .processMessage(
                            RequestParser.parseRequest(saveMessage("'document':{'_id':'" + id + "','n':1,'t':'x'}")))
                    .getStatus());
        }
        clientId = clientTracker.registerForwardedClient(WRITER);
        TransactionOperationHelper.start(clientId);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (clientTracker.getActiveTransaction(clientId) != null) {
            TransactionOperationHelper.abort(clientId);
        }
        clientTracker.removeById(clientId);
        TestUtils.setPrivateField(configuration, "updateMaxMatches", ConfigKey.UPDATE_MAX_MATCHES.defaultValue());
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private OperationResponse inTransaction(String members) {
        return processor.processMessage(RequestParser.parseRequest(saveMessage(members)), clientId);
    }

    private static long updated(OperationResponse response) {
        return assertInstanceOf(ConditionalSaveResponse.class, response, response.getMessage()).getUpdatedCount();
    }

    private double committed(String id) {
        final var request = new FindByIdRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.set_id(id);
        return assertInstanceOf(FindByIdResponse.class, processor.processMessage(request)).getDocument().get("n")
                .asJsonNumber().doubleValue();
    }

    private int bufferedOperations() {
        return clientTracker.getActiveTransaction(clientId).getPendingOps().size();
    }

    @Test
    public void test_increments_in_one_transaction_add_up() {
        assertEquals(1, updated(inTransaction("'_id':'a'," + increment("n", 1))));
        assertEquals(2,
                updated(inTransaction("'condition':" + compare("t", "EQUALS", "'x'") + "," + increment("n", 10))));
        assertEquals(1,
                updated(inTransaction("'condition':" + compare("n", "EQUALS", "12") + "," + increment("n", 100))));
        assertEquals(1, committed("a"));

        assertEquals(OperationStatus.OK, TransactionOperationHelper.commit(clientId).getStatus());

        assertEquals(112, committed("a"));
        assertEquals(11, committed("b"));
    }

    @Test
    public void test_a_rollback_restores_the_document() {
        assertEquals(1, updated(inTransaction("'_id':'a'," + increment("n", 1))));

        TransactionOperationHelper.rollback(clientId);

        assertEquals(1, committed("a"));
    }

    @Test
    public void test_an_id_saved_or_deleted_earlier_in_the_transaction() {
        assertEquals(OperationStatus.OK, inTransaction("'document':{'_id':'new','n':5}").getStatus());
        assertEquals(1, updated(inTransaction("'_id':'new'," + increment("n", 1))));
        final var delete = new DeleteRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        delete.set_id("b");
        assertEquals(OperationStatus.OK, processor.processMessage(delete, clientId).getStatus());

        final var gone = inTransaction("'_id':'b'," + increment("n", 1));

        assertEquals(ErrorCode.DOCUMENT_NOT_FOUND.getCode(), gone.getErrorCode());
        assertEquals(OperationStatus.NOT_FOUND, gone.getStatus());
        assertEquals(OperationStatus.OK, TransactionOperationHelper.commit(clientId).getStatus());
        assertEquals(6, committed("new"));
    }

    @Test
    public void test_a_refusal_buffers_nothing_and_leaves_the_transaction_usable() throws Exception {
        final var refused = inTransaction("'condition':" + compare("n", "EQUALS", "1") + "," + increment("t", 1));

        assertEquals(ErrorCode.UPDATE_NOT_APPLICABLE.getCode(), refused.getErrorCode());
        assertEquals(OperationType.SAVE, refused.getType());
        assertEquals(0, bufferedOperations());

        TestUtils.setPrivateField(configuration, "updateMaxMatches", 1);
        assertEquals(ErrorCode.TOO_MANY_UPDATE_MATCHES.getCode(),
                inTransaction("'condition':" + compare("n", "EQUALS", "1") + "," + increment("n", 1)).getErrorCode());
        final var thrown = inTransaction("'_id':'a','set':[{'field':'n','operator':{'type':'SCRIPT',"
                + "'script':'export default d => { throw new Error(1); }'}}]");
        assertEquals(ErrorCode.SCRIPT_FAILED.getCode(), thrown.getErrorCode());
        assertEquals(0, bufferedOperations());

        assertEquals(1, updated(inTransaction("'_id':'a'," + increment("n", 1))));
        assertEquals(OperationStatus.OK, TransactionOperationHelper.commit(clientId).getStatus());
        assertEquals(2, committed("a"));
    }
}
