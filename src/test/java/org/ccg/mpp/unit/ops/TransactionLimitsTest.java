package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.conn.ClientTracker;
import org.ccg.mpp.data.Transaction;
import org.ccg.mpp.data.admin.AdminUserEntry;
import org.ccg.mpp.data.auth.PermissionLevel;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.ProcedureOperationHelper;
import org.ccg.mpp.ops.TransactionOperationHelper;
import org.ccg.mpp.ops.TriggerOperationHelper;
import org.ccg.mpp.ops.TwoPhaseParticipant;
import org.ccg.mpp.ops.req.RequestParser;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.ops.req.SaveTriggerRequest;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.tx.CommitAuthorization;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

public class TransactionLimitsTest {
    private static final String WRITER = "tx_limited_writer";
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final ClientTracker clientTracker = IocContainer.get(ClientTracker.class);
    private final Configuration configuration = Configuration.getInstance();
    private final Cache cache = IocContainer.get(Cache.class);
    private final FileSystem fs = IocContainer.get(FileSystem.class);
    private UUID clientId;

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        grantCollection(PermissionLevel.READ_WRITE);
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
        TestUtils.setPrivateField(configuration, "transactionMaxBytes", ConfigKey.TRANSACTION_MAX_BYTES.defaultValue());
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static void grantCollection(PermissionLevel level) throws Exception {
        AdminOperationHelper.saveUserEntry(new AdminUserEntry(WRITER, "h", false, Set.of(), new HashMap<>(),
                new HashMap<>(Map.of(TestGlobals.PROJECT + "|" + TestGlobals.COLL, level))));
    }

    private OperationResponse send(String json) {
        return processor.processMessage(RequestParser.parseRequest(json), clientId);
    }

    private static String save(String id, String payload) {
        return "{\"type\":\"SAVE\",\"project\":\"" + TestGlobals.PROJECT + "\",\"collection\":\"" + TestGlobals.COLL
                + "\",\"document\":{\"_id\":\"" + id + "\",\"p\":\"" + payload + "\"}}";
    }

    private static final String BULK_SAVE_TWO = "{\"type\":\"BULK_SAVE\",\"project\":\"" + TestGlobals.PROJECT
            + "\",\"collection\":\"" + TestGlobals.COLL + "\",\"documents\":[{\"_id\":\"b1\"},{\"_id\":\"b2\"}]}";
    private static final String DELETE_OK1 = "{\"type\":\"DELETE\",\"project\":\"" + TestGlobals.PROJECT
            + "\",\"collection\":\"" + TestGlobals.COLL + "\",\"_id\":\"ok1\"}";

    private static boolean collectionIsWritable() throws InterruptedException {
        final var locks = IocContainer.get(ResourceLocking.class);
        final var free = new java.util.concurrent.atomic.AtomicBoolean();
        final var probe = Thread.ofPlatform().start(() -> {
            free.set(locks.tryLockWrite(TestGlobals.PROJECT, TestGlobals.COLL));
            if (free.get()) {
                locks.releaseWrite(TestGlobals.PROJECT, TestGlobals.COLL);
            }
        });
        probe.join(5000);
        return free.get();
    }

    private OperationResponse findById(String id) {
        return processor.processMessage(RequestParser.parseRequest("{\"type\":\"FIND_BY_ID\",\"project\":\""
                + TestGlobals.PROJECT + "\",\"collection\":\"" + TestGlobals.COLL + "\",\"_id\":\"" + id + "\"}"));
    }

    @Test
    public void test_a_write_past_the_operation_limit_is_refused_and_the_transaction_still_commits() throws Exception {
        TestUtils.setPrivateField(configuration, "transactionMaxOperations", 2);
        assertEquals(OperationStatus.OK, send(save("ok1", "x")).getStatus());
        assertEquals(ErrorCode.TRANSACTION_TOO_LARGE.getCode(), send(BULK_SAVE_TWO).getErrorCode());
        assertEquals(OperationStatus.OK, send(save("ok2", "x")).getStatus());
        assertEquals(ErrorCode.TRANSACTION_TOO_LARGE.getCode(), send(save("over", "x")).getErrorCode());
        assertEquals(ErrorCode.TRANSACTION_TOO_LARGE.getCode(), send(DELETE_OK1).getErrorCode());

        assertEquals(OperationStatus.OK, TransactionOperationHelper.commit(clientId).getStatus());
        assertEquals(OperationStatus.OK, findById("ok1").getStatus());
        assertEquals(OperationStatus.OK, findById("ok2").getStatus());
        assertEquals(ErrorCode.DOCUMENT_NOT_FOUND.getCode(), findById("over").getErrorCode());
        assertEquals(ErrorCode.DOCUMENT_NOT_FOUND.getCode(), findById("b1").getErrorCode());
    }

    @Test
    public void test_a_write_refused_for_its_operation_count_never_takes_the_collection_lock() throws Exception {
        TestUtils.setPrivateField(configuration, "transactionMaxOperations", 1);
        assertEquals(ErrorCode.TRANSACTION_TOO_LARGE.getCode(), send(BULK_SAVE_TWO).getErrorCode());
        assertTrue(collectionIsWritable());
        assertTrue(clientTracker.getActiveTransaction(clientId).getHeldLocks().isEmpty());
    }

    @Test
    public void test_a_commit_with_no_user_is_an_internal_caller_and_is_not_rechecked() {
        assertEquals(OperationStatus.OK, send(save("held", "x")).getStatus());
        assertTrue(CommitAuthorization.allows(clientTracker.getActiveTransaction(clientId), null));
        assertFalse(CommitAuthorization.allows(clientTracker.getActiveTransaction(clientId), "no_such_user"));
    }

    @Test
    public void test_a_write_past_the_byte_limit_is_refused_and_rollback_still_works() throws Exception {
        TestUtils.setPrivateField(configuration, "transactionMaxBytes", "1Kb");
        assertEquals(OperationStatus.OK, send(save("small", "x")).getStatus());
        assertEquals(ErrorCode.TRANSACTION_TOO_LARGE.getCode(), send(save("big", "y".repeat(2000))).getErrorCode());
        assertEquals(OperationStatus.OK, TransactionOperationHelper.abort(clientId).getStatus());
        assertEquals(ErrorCode.DOCUMENT_NOT_FOUND.getCode(), findById("small").getErrorCode());
    }

    @Test
    public void deleteWithTriggerPayloadCountsDocumentBytes() throws Exception {
        final var fat = "{\"type\":\"SAVE\",\"project\":\"" + TestGlobals.PROJECT + "\",\"collection\":\""
                + TestGlobals.COLL + "\",\"document\":{\"_id\":\"ok1\",\"p\":\"" + "y".repeat(2000) + "\"}}";
        assertEquals(OperationStatus.OK, processor.processMessage(RequestParser.parseRequest(fat)).getStatus());
        TestUtils.setPrivateField(configuration, "transactionMaxBytes", "1Kb");
        assertEquals(OperationStatus.OK, send(DELETE_OK1).getStatus(), "no trigger: the id alone is buffered");
        TransactionOperationHelper.abort(clientId);
        TransactionOperationHelper.start(clientId);

        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        assertEquals(OperationStatus.OK,
                ProcedureOperationHelper
                        .executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, "on_delete", "return 1;"), WRITER)
                        .getStatus());
        assertEquals(OperationStatus.OK, TriggerOperationHelper.executeSave(
                new SaveTriggerRequest(TestGlobals.PROJECT, TestGlobals.COLL, "audit", List.of("DELETED"), "on_delete"),
                WRITER).getStatus());
        try {
            assertEquals(ErrorCode.TRANSACTION_TOO_LARGE.getCode(), send(DELETE_OK1).getErrorCode());
        } finally {
            TestUtils.setPrivateField(configuration, "triggersEnabled", ConfigKey.TRIGGERS_ENABLED.defaultValue());
            fs.metadataFiles().deleteTriggers(TestGlobals.PROJECT, TestGlobals.COLL);
            cache.removeTriggers(TestGlobals.PROJECT, TestGlobals.COLL);
            fs.metadataFiles().deleteProcedure(TestGlobals.PROJECT, "on_delete");
            cache.removeProceduresForProject(TestGlobals.PROJECT);
        }
    }

    @Test
    public void commitThatOverflowsBeforeTheFenceIsRefusedAndReleases() throws Exception {
        assertEquals(OperationStatus.OK, send(save("overflowed", "x")).getStatus());
        try (var authorization = Mockito.mockStatic(CommitAuthorization.class)) {
            authorization.when(() -> CommitAuthorization.allows(Mockito.any(), Mockito.any()))
                    .thenThrow(new StackOverflowError());
            assertEquals(ErrorCode.ERROR_PROCESSING_TRANSACTION.getCode(),
                    TransactionOperationHelper.commit(clientId).getErrorCode());
        }
        assertTrue(collectionIsWritable());
        assertEquals(ErrorCode.DOCUMENT_NOT_FOUND.getCode(), findById("overflowed").getErrorCode());
    }

    @Test
    public void test_a_commit_after_the_write_grant_was_revoked_is_refused_and_applies_nothing() throws Exception {
        assertEquals(OperationStatus.OK, send(save("revoked", "x")).getStatus());
        grantCollection(PermissionLevel.READ);

        final var response = TransactionOperationHelper.commit(clientId);

        assertEquals(ErrorCode.NO_PERMISSIONS.getCode(), response.getErrorCode());
        assertEquals(ErrorCode.DOCUMENT_NOT_FOUND.getCode(), findById("revoked").getErrorCode());
        assertTrue(collectionIsWritable());
    }

    @Test
    public void test_a_commit_after_the_user_was_deleted_is_refused() throws Exception {
        assertEquals(OperationStatus.OK, send(save("orphan", "x")).getStatus());
        AdminOperationHelper.deleteUserEntry(WRITER);

        assertEquals(ErrorCode.NO_PERMISSIONS.getCode(), TransactionOperationHelper.commit(clientId).getErrorCode());
        assertEquals(ErrorCode.DOCUMENT_NOT_FOUND.getCode(), findById("orphan").getErrorCode());
    }

    @Test
    public void test_the_transaction_counts_what_it_buffers() {
        final var transaction = new Transaction(UUID.randomUUID(), UUID.randomUUID());
        assertFalse(transaction.wouldExceed(2, 10, 2, 100));
        transaction.accountBuffered(2, 10);
        assertTrue(transaction.wouldExceed(1, 0, 2, 100));
        assertTrue(transaction.wouldExceed(0, 91, 0, 100));
        assertFalse(transaction.wouldExceed(1_000, 0, 0, 100));
        assertTrue(transaction.ageMillis() >= 0);
    }

    @Test
    public void test_a_project_owner_without_grants_still_commits() throws Exception {
        assertEquals(OperationStatus.OK, send(save("owned", "x")).getStatus());
        AdminOperationHelper
                .saveUserEntry(new AdminUserEntry(WRITER, "h", false, Set.of(), new HashMap<>(), new HashMap<>()));
        AdminOperationHelper.updateProjectOwners(TestGlobals.PROJECT, List.of(WRITER));
        try {
            assertEquals(OperationStatus.OK, TransactionOperationHelper.commit(clientId).getStatus());
            assertEquals(OperationStatus.OK, findById("owned").getStatus());
        } finally {
            AdminOperationHelper.updateProjectOwners(TestGlobals.PROJECT, List.of());
        }
    }

    @Test
    public void test_a_two_phase_participant_votes_no_once_the_grant_was_revoked() throws Exception {
        assertEquals(OperationStatus.OK, send(save("prepared", "x")).getStatus());
        assertTrue(TwoPhaseParticipant.prepare(clientId, "127.0.0.1:1", List.of()));
        grantCollection(PermissionLevel.READ);
        assertFalse(TwoPhaseParticipant.prepare(clientId, "127.0.0.1:1", List.of()));
    }
}
