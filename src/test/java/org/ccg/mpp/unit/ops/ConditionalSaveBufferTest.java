package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.data.TriggerDefinition;
import org.ccg.mpp.data.admin.AdminUserEntry;
import org.ccg.mpp.data.auth.PermissionLevel;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.ProcedureOperationHelper;
import org.ccg.mpp.ops.TransactionOperationHelper;
import org.ccg.mpp.ops.req.RequestParser;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.ops.resp.ConditionalSaveResponse;
import org.ccg.mpp.ops.resp.FindByIdResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.TriggerTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ConditionalSaveBufferTest {
    private static final String WRITER = "tx_conditional_updater";
    private static final long COLD_TRIGGER_TIMEOUT_MS = 30_000L;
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
        TestUtils.setPrivateField(configuration, "updateMaxMatches", ConfigKey.UPDATE_MAX_MATCHES.defaultValue());
        TriggerTestSupport.clearTriggersAndProcedures();
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.setPrivateField(configuration, "beforeTriggerTimeoutMs",
                ConfigKey.BEFORE_TRIGGER_TIMEOUT_MS.defaultValue());
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static String save(String id, int n) {
        return "{\"type\":\"SAVE\",\"project\":\"" + TestGlobals.PROJECT + "\",\"collection\":\"" + TestGlobals.COLL
                + "\",\"document\":{\"_id\":\"" + id + "\",\"n\":" + n + "}}";
    }

    private static String saveWhereNBelow(int bound, String status) {
        return "{\"type\":\"SAVE\",\"project\":\"" + TestGlobals.PROJECT + "\",\"collection\":\"" + TestGlobals.COLL
                + "\",\"condition\":{\"fieldOperatorType\":\"SMALLER_THAN\",\"field\":\"n\"," + "\"value\":" + bound
                + "},\"document\":{\"status\":\"" + status + "\"}}";
    }

    private static String deleteFirstSeeded() {
        return "{\"type\":\"DELETE\",\"project\":\"" + TestGlobals.PROJECT + "\",\"collection\":\"" + TestGlobals.COLL
                + "\",\"_id\":\"c0\"}";
    }

    private OperationResponse inTransaction(String json) {
        return processor.processMessage(RequestParser.parseRequest(json), clientId);
    }

    private String committedStatus(String id) {
        final var response = processor.processMessage(
                RequestParser.parseRequest("{\"type\":\"FIND_BY_ID\"," + "\"project\":\"" + TestGlobals.PROJECT
                        + "\",\"collection\":\"" + TestGlobals.COLL + "\",\"_id\":\"" + id + "\"}"));
        final var document = assertInstanceOf(FindByIdResponse.class, response, response.getMessage()).getDocument();
        return document.has("status") ? document.get("status").asJsonString().getValue() : null;
    }

    private int committedN(String id) {
        final var response = processor.processMessage(
                RequestParser.parseRequest("{\"type\":\"FIND_BY_ID\"," + "\"project\":\"" + TestGlobals.PROJECT
                        + "\",\"collection\":\"" + TestGlobals.COLL + "\",\"_id\":\"" + id + "\"}"));
        return assertInstanceOf(FindByIdResponse.class, response).getDocument().get("n").asJsonNumber().getValue()
                .intValue();
    }

    private static long updatedCount(OperationResponse response) {
        return assertInstanceOf(ConditionalSaveResponse.class, response, response.getMessage()).getUpdatedCount();
    }

    @Test
    public void test_a_condition_sees_the_transactions_own_saves_and_deletes() {
        assertEquals(OperationStatus.OK, inTransaction(save("buffered", 1)).getStatus());
        assertEquals(OperationStatus.OK, inTransaction(deleteFirstSeeded()).getStatus());

        assertEquals(3L, updatedCount(inTransaction(saveWhereNBelow(3, "seen"))));

        TransactionOperationHelper.commit(clientId);
        assertEquals("seen", committedStatus("buffered"));
        assertEquals("seen", committedStatus("c1"));
        assertEquals("seen", committedStatus("c2"));
        assertNull(committedStatus("c3"));
    }

    @Test
    public void test_commit_applies_every_merge_and_keeps_the_other_fields() {
        assertEquals(4L, updatedCount(inTransaction(saveWhereNBelow(4, "done"))));
        assertNull(committedStatus("c1"), "nothing is applied before the commit");

        assertEquals(OperationStatus.OK, TransactionOperationHelper.commit(clientId).getStatus());

        for (var i = 0; i < 6; i++) {
            assertEquals(i < 4 ? "done" : null, committedStatus("c" + i));
            assertEquals(i, committedN("c" + i));
        }
    }

    @Test
    public void test_rollback_changes_nothing() {
        assertEquals(6L, updatedCount(inTransaction(saveWhereNBelow(100, "done"))));

        TransactionOperationHelper.rollback(clientId);

        for (var i = 0; i < 6; i++) {
            assertNull(committedStatus("c" + i));
        }
    }

    @Test
    public void test_no_match_buffers_nothing_and_answers_zero() {
        assertEquals(0L, updatedCount(inTransaction(saveWhereNBelow(-1, "done"))));

        assertEquals(0, clientTracker.getActiveTransaction(clientId).getPendingOps().size());
    }

    @Test
    public void test_past_transaction_max_ops_is_400_26_and_buffers_nothing() throws Exception {
        TestUtils.setPrivateField(configuration, "transactionMaxOperations", 3);

        final var response = inTransaction(saveWhereNBelow(4, "done"));

        assertEquals(ErrorCode.TRANSACTION_TOO_LARGE.getCode(), response.getErrorCode());
        assertEquals(OperationType.SAVE, response.getType());
        assertEquals(0, clientTracker.getActiveTransaction(clientId).getPendingOps().size());
    }

    @Test
    public void test_a_patch_without_the_required_fields_is_buffered_once_merged() {
        assertEquals(OperationStatus.OK,
                processor.processMessage(RequestParser.parseRequest(
                        "{\"type\":\"SAVE_SCHEMA\",\"project\":\"" + TestGlobals.PROJECT + "\",\"collection\":\""
                                + TestGlobals.COLL + "\",\"schema\":{\"type\":\"object\",\"required\":[\"n\"],"
                                + "\"properties\":{\"status\":{\"type\":\"string\"}}}}"))
                        .getStatus());

        assertEquals(2L, updatedCount(inTransaction(saveWhereNBelow(2, "done"))));
        assertEquals(OperationStatus.OK, TransactionOperationHelper.commit(clientId).getStatus());

        assertEquals("done", committedStatus("c1"));
        assertEquals(1, committedN("c1"));
    }

    @Test
    public void test_the_cap_applies_inside_a_transaction() throws Exception {
        TestUtils.setPrivateField(configuration, "updateMaxMatches", 2);

        final var response = inTransaction(saveWhereNBelow(3, "done"));

        assertEquals(ErrorCode.TOO_MANY_UPDATE_MATCHES.getCode(), response.getErrorCode());
        assertEquals(0, clientTracker.getActiveTransaction(clientId).getPendingOps().size());
    }

    @Test
    public void test_a_trigger_rejection_buffers_nothing() throws Exception {
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.setPrivateField(configuration, "beforeTriggerTimeoutMs", COLD_TRIGGER_TIMEOUT_MS);
        ProcedureOperationHelper.executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, "guard",
                "export default (d) => { if (d.n === 2) { throw new Error('keep'); } };"), WRITER);
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL,
                List.of(new TriggerDefinition("guard", new LinkedHashSet<>(Set.of(EventType.UPDATED)), "guard",
                        TriggerDefinition.MODE_DOCUMENT, TriggerDefinition.TIMING_BEFORE, false, true, WRITER, 1L, 1L,
                        1L, WRITER)));

        final var response = inTransaction(saveWhereNBelow(4, "done"));

        assertEquals(ErrorCode.BEFORE_TRIGGER_REJECTED.getCode(), response.getErrorCode());
        assertEquals(OperationType.SAVE, response.getType());
        assertEquals(0, clientTracker.getActiveTransaction(clientId).getPendingOps().size());
    }
}
