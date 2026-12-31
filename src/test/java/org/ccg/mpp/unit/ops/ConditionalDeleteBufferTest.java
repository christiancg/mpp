package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.data.TriggerDefinition;
import org.ccg.mpp.data.admin.AdminUserEntry;
import org.ccg.mpp.data.auth.PermissionLevel;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.ProcedureOperationHelper;
import org.ccg.mpp.ops.TransactionOperationHelper;
import org.ccg.mpp.ops.req.RequestParser;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.ops.resp.AggregateResponse;
import org.ccg.mpp.ops.resp.ConditionalDeleteResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.TriggerTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ConditionalDeleteBufferTest {
    private static final String WRITER = "tx_conditional_writer";
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final ClientTracker clientTracker = IocContainer.get(ClientTracker.class);
    private final Configuration configuration = Configuration.getInstance();
    private final Cache cache = IocContainer.get(Cache.class);
    private UUID clientId;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        AdminOperationHelper.saveUserEntry(new AdminUserEntry(WRITER, "h", false, Set.of(), new HashMap<>(),
                new HashMap<>(Map.of(TestGlobals.PROJECT + "|" + TestGlobals.COLL, PermissionLevel.READ_WRITE))));
        for (var i = 0; i < 6; i++) {
            assertEquals(OperationStatus.OK,
                    processor.processMessage(RequestParser.parseRequest(save("c" + i, i))).getStatus());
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
        TestUtils.setPrivateField(configuration, "transactionMaxOperations",
                ConfigKey.TRANSACTION_MAX_OPERATIONS.defaultValue());
        TestUtils.setPrivateField(configuration, "deleteMaxMatches", ConfigKey.DELETE_MAX_MATCHES.defaultValue());
        TriggerTestSupport.clearTriggersAndProcedures();
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static String save(String id, int n) {
        return "{\"type\":\"SAVE\",\"project\":\"" + TestGlobals.PROJECT + "\",\"collection\":\"" + TestGlobals.COLL
                + "\",\"document\":{\"_id\":\"" + id + "\",\"n\":" + n + "}}";
    }

    private static String deleteWhereNBelow(int bound) {
        return "{\"type\":\"DELETE\",\"project\":\"" + TestGlobals.PROJECT + "\",\"collection\":\"" + TestGlobals.COLL
                + "\",\"condition\":{\"fieldOperatorType\":\"SMALLER_THAN\",\"field\":\"n\"," + "\"value\":" + bound
                + "}}";
    }

    private static String deleteFirstSeeded() {
        return "{\"type\":\"DELETE\",\"project\":\"" + TestGlobals.PROJECT + "\",\"collection\":\"" + TestGlobals.COLL
                + "\",\"_id\":\"c0\"}";
    }

    private OperationResponse inTransaction(String json) {
        return processor.processMessage(RequestParser.parseRequest(json), clientId);
    }

    private Set<String> committedIds() {
        final var response = processor
                .processMessage(RequestParser.parseRequest("{\"type\":\"AGGREGATE\"," + "\"project\":\""
                        + TestGlobals.PROJECT + "\",\"collection\":\"" + TestGlobals.COLL + "\",\"pipeline\":[]}"));
        final var ids = new TreeSet<String>();
        if (response instanceof AggregateResponse aggregate) {
            aggregate.getResults().forEach(row -> ids.add(row.get(Globals.PK_FIELD).asJsonString().getValue()));
        }
        return ids;
    }

    private static long deletedCount(OperationResponse response) {
        return assertInstanceOf(ConditionalDeleteResponse.class, response, response.getMessage()).getDeletedCount();
    }

    @Test
    public void test_a_condition_sees_the_transactions_own_saves_and_deletes() {
        assertEquals(OperationStatus.OK, inTransaction(save("buffered", 1)).getStatus());
        assertEquals(OperationStatus.OK, inTransaction(deleteFirstSeeded()).getStatus());

        assertEquals(3L, deletedCount(inTransaction(deleteWhereNBelow(3))));

        TransactionOperationHelper.commit(clientId);
        assertEquals(Set.of("c3", "c4", "c5"), committedIds());
    }

    @Test
    public void test_commit_deletes_every_buffered_match() {
        assertEquals(4L, deletedCount(inTransaction(deleteWhereNBelow(4))));
        assertEquals(6, committedIds().size(), "nothing is applied before the commit");

        assertEquals(OperationStatus.OK, TransactionOperationHelper.commit(clientId).getStatus());

        assertEquals(Set.of("c4", "c5"), committedIds());
    }

    @Test
    public void test_rollback_keeps_every_document() {
        assertEquals(6L, deletedCount(inTransaction(deleteWhereNBelow(100))));

        TransactionOperationHelper.rollback(clientId);

        assertEquals(6, committedIds().size());
    }

    @Test
    public void test_no_match_buffers_nothing_and_answers_zero() {
        assertEquals(0L, deletedCount(inTransaction(deleteWhereNBelow(-1))));

        assertEquals(0, clientTracker.getActiveTransaction(clientId).getPendingOps().size());
    }

    @Test
    public void test_past_transaction_max_ops_is_400_26_and_buffers_nothing() throws Exception {
        TestUtils.setPrivateField(configuration, "transactionMaxOperations", 3);

        final var response = inTransaction(deleteWhereNBelow(4));

        assertEquals(ErrorCode.TRANSACTION_TOO_LARGE.getCode(), response.getErrorCode());
        assertEquals(0, clientTracker.getActiveTransaction(clientId).getPendingOps().size());
    }

    @Test
    public void test_the_cap_applies_inside_a_transaction() throws Exception {
        TestUtils.setPrivateField(configuration, "deleteMaxMatches", 2);

        final var response = inTransaction(deleteWhereNBelow(3));

        assertEquals(ErrorCode.TOO_MANY_DELETE_MATCHES.getCode(), response.getErrorCode());
        assertEquals(0, clientTracker.getActiveTransaction(clientId).getPendingOps().size());
    }

    @Test
    public void test_a_trigger_rejection_buffers_nothing() throws Exception {
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        ProcedureOperationHelper.executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, "guard",
                "export default (d) => { if (d.n === 2) { throw new Error('keep'); } };"), WRITER);
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL,
                List.of(new TriggerDefinition("guard", new LinkedHashSet<>(Set.of(EventType.DELETED)), "guard",
                        TriggerDefinition.MODE_DOCUMENT, TriggerDefinition.TIMING_BEFORE, false, true, WRITER, 1L, 1L,
                        1L, WRITER)));

        final var response = inTransaction(deleteWhereNBelow(4));

        assertEquals(ErrorCode.BEFORE_TRIGGER_REJECTED.getCode(), response.getErrorCode());
        assertEquals(0, clientTracker.getActiveTransaction(clientId).getPendingOps().size());
    }
}
