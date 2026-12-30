package org.ccg.mpp.unit.ops;

import static org.ccg.mpp.test.TriggerTestSupport.entry;
import static org.ccg.mpp.test.TriggerTestSupport.statusOf;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.ccg.mpp.bckg_ops.TriggerExecutor;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.bckg_ops.events.TriggerEvent;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.TriggerDefinition;
import org.ccg.mpp.data.admin.TriggerRunStatus;
import org.ccg.mpp.data.auth.PermissionLevel;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.CompiledProcedureCache;
import org.ccg.mpp.ops.DeleteOperationHelper;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.ProcedureOperationHelper;
import org.ccg.mpp.ops.SaveOperationHelper;
import org.ccg.mpp.ops.TriggerDispatcher;
import org.ccg.mpp.ops.TriggerRunLog;
import org.ccg.mpp.ops.UserOperationHelper;
import org.ccg.mpp.ops.admin.RestampedRecords;
import org.ccg.mpp.ops.req.CreateUserRequest;
import org.ccg.mpp.ops.req.DeleteRequest;
import org.ccg.mpp.ops.req.DeleteUserRequest;
import org.ccg.mpp.ops.req.FindByIdRequest;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.TriggerTestSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class TriggerDispatcherTest {
    private static final String OWNER = "trigowner";
    private static final String WRITER = "trigwriter";
    private static final String AUDIT_COLL = "auditColl";
    private static final Configuration configuration = Configuration.getInstance();
    private final Cache cache = IocContainer.get(Cache.class);
    private final FileSystem fs = IocContainer.get(FileSystem.class);
    private final TriggerExecutor triggerExecutor = IocContainer.get(TriggerExecutor.class);

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        IocContainer.get(FileSystem.class).createCollectionFile(TestGlobals.PROJECT, AUDIT_COLL);
        AdminOperationHelper.createPageCollections(TestGlobals.PROJECT, AUDIT_COLL);
        AdminOperationHelper
                .saveCollectionEntry(new org.ccg.mpp.data.admin.AdminCollectionEntry(TestGlobals.PROJECT, AUDIT_COLL));
        AdminOperationHelper.updateProjectOwners(TestGlobals.PROJECT, List.of(OWNER));
        createUser(OWNER, new HashMap<>());
        final var writerPerms = new HashMap<String, PermissionLevel>();
        createUser(WRITER, writerPerms);
        final var collPerms = new HashMap<String, PermissionLevel>();
        collPerms.put(TestGlobals.PROJECT + "|" + TestGlobals.COLL, PermissionLevel.READ_WRITE);
        final var change = new org.ccg.mpp.ops.req.ChangePermissionsRequest();
        change.setUsername(WRITER);
        change.setAdmin(false);
        change.setGlobalPermissions(new HashSet<>());
        change.setProjectPermissions(new HashMap<>());
        change.setCollectionPermissions(collPerms);
        UserOperationHelper.processChangePermissions(change, new RestampedRecords());
    }

    private static void createUser(String username, HashMap<String, PermissionLevel> projectPerms) {
        final var request = new CreateUserRequest();
        request.setUsername(username);
        request.setPassword("password123");
        request.setAdmin(false);
        request.setGlobalPermissions(new HashSet<>());
        request.setProjectPermissions(projectPerms);
        request.setCollectionPermissions(new HashMap<>());
        UserOperationHelper.processCreateUser(request);
    }

    @AfterAll
    static void tearDown() throws Exception {
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.setPrivateField(configuration, "triggerTimeoutMs", ConfigKey.TRIGGER_TIMEOUT_MS.defaultValue());
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.setPrivateField(configuration, "scriptsEnabled", true);
        TestUtils.setPrivateField(configuration, "scriptInstructionBudget", 10_000_000L);
        TestUtils.setPrivateField(configuration, "scriptTimeoutMs", 5_000L);
        TestUtils.setPrivateField(configuration, "triggerTimeoutMs", 5_000L);
        TestUtils.setPrivateField(configuration, "triggerMaxDepth", 3);
        TestUtils.setPrivateField(configuration, "scriptMaxDepth", 200);
        TestUtils.setPrivateField(configuration, "scriptMaxSourceBytes", 262_144L);
        TestUtils.setPrivateField(configuration, "scriptMaxMemoryBytes", 67_108_864L);
        TestUtils.setPrivateField(configuration, "procedureCacheMaxEntries", 128);
        TriggerTestSupport.clearTriggersAndProcedures();
    }

    private void storeAuditProcedure() throws Exception {
        ProcedureOperationHelper.executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, "audit",
                "import db from 'db'; import args from 'args';" + "db.save(db.name, '" + AUDIT_COLL
                        + "', { _id: args.id, by: args.actingUser,"
                        + " definer: args.definer, event: args.event }); return 'ok';"),
                OWNER);
    }

    private void storeBigResultProcedure() throws Exception {
        ProcedureOperationHelper.executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, "audit",
                "import db from 'db'; import args from 'args';" + "db.save(db.name, '" + AUDIT_COLL
                        + "', { _id: args.id, by: args.actingUser," + " definer: args.definer, event: args.event });"
                        + " return new Array(5000).fill('0123456789');"),
                OWNER);
    }

    private void installTrigger(String definer, boolean enabled, boolean allowCascade) {
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL,
                List.of(new TriggerDefinition("audit", new LinkedHashSet<>(Set.of(EventType.CREATED)), "audit",
                        TriggerDefinition.MODE_DOCUMENT, allowCascade, enabled, definer, 1L, 1L, 1L, definer)));
    }

    private static TriggerEvent event(String id, String actingUser, int depth) {
        return new TriggerEvent(EventType.CREATED, TestGlobals.PROJECT, TestGlobals.COLL, "audit", "audit", false,
                List.of(entry(id)), actingUser, depth);
    }

    private JsonObject auditRow(String id) {
        final var request = new FindByIdRequest(TestGlobals.PROJECT, AUDIT_COLL);
        request.set_id(id);
        final var response = IocContainer.get(org.ccg.mpp.ops.OperationProcessor.class).processMessage(request);
        if (response instanceof org.ccg.mpp.ops.resp.FindByIdResponse found) {
            return found.getDocument();
        }
        return null;
    }

    @Test
    public void test_trigger_runs_are_not_result_capped() throws Exception {
        TestUtils.setPrivateField(configuration, "scriptMaxResultBytes", 256L);
        try {
            storeBigResultProcedure();
            installTrigger(OWNER, true, false);
            TriggerDispatcher.dispatch(event("big-result", OWNER, 0));
            assertNotNull(auditRow("big-result"), "the trigger must complete despite its oversized result");
        } finally {
            TestUtils.setPrivateField(configuration, "scriptMaxResultBytes", 16_777_216L);
        }
    }

    @Test
    public void test_runs_with_definer_authority_not_writers_authority() throws Exception {
        storeAuditProcedure();
        installTrigger(OWNER, true, false);
        TriggerDispatcher.dispatch(event("low-privilege", WRITER, 0));
        final var row = auditRow("low-privilege");
        assertNotNull(row, "the audit row must exist even though the writer cannot write to that collection");
        assertEquals(WRITER, row.get("by").asJsonString().getValue());
        assertEquals(OWNER, row.get("definer").asJsonString().getValue());
    }

    @Test
    public void test_behaves_identically_for_low_and_high_privilege_writers() throws Exception {
        storeAuditProcedure();
        installTrigger(OWNER, true, false);
        TriggerDispatcher.dispatch(event("by-writer", WRITER, 0));
        TriggerDispatcher.dispatch(event("by-owner", OWNER, 0));
        assertNotNull(auditRow("by-writer"));
        assertNotNull(auditRow("by-owner"));
    }

    // No fallback to the writer (that would reinstate invoker rights) nor to an admin (that would let
    // deleting a user widen a trigger's authority).
    @Test
    public void test_deleted_definer_disables_trigger_and_does_not_fall_back_to_writer() throws Exception {
        storeAuditProcedure();
        createUser("temporary", new HashMap<>());
        installTrigger("temporary", true, false);
        final var deleteRequest = new DeleteUserRequest();
        deleteRequest.setUsername("temporary");
        UserOperationHelper.processDeleteUser(deleteRequest, new RestampedRecords());
        final var disabled = cache.getTriggersFor(TestGlobals.PROJECT, TestGlobals.COLL).getFirst();
        assertFalse(disabled.isEnabled(), "deleting the definer disables its trigger");
        assertTrue(disabled.getDisabledReason().contains("no longer exists"), disabled.getDisabledReason());
        TriggerDispatcher.dispatch(event("orphaned", OWNER, 0));
        assertNull(auditRow("orphaned"), "a trigger whose definer is gone must not run");
    }

    @Test
    public void test_null_definer_disables_the_trigger() throws Exception {
        storeAuditProcedure();
        installTrigger(null, true, false);
        TriggerDispatcher.dispatch(event("no-definer", OWNER, 0));
        assertNull(auditRow("no-definer"));
    }

    @Test
    public void test_drops_event_past_max_depth() throws Exception {
        storeAuditProcedure();
        installTrigger(OWNER, true, true);
        TestUtils.setPrivateField(configuration, "triggerMaxDepth", 2);
        final var failedBefore = triggerExecutor.getFailed();
        TriggerDispatcher.dispatch(event("too-deep", OWNER, 2));
        assertNull(auditRow("too-deep"));
        assertEquals(failedBefore + 1, triggerExecutor.getFailed());
    }

    @Test
    public void test_skips_disabled_trigger() throws Exception {
        storeAuditProcedure();
        installTrigger(OWNER, false, false);
        TriggerDispatcher.dispatch(event("disabled", OWNER, 0));
        assertNull(auditRow("disabled"));
    }

    @Test
    public void test_skips_trigger_removed_while_queued() throws Exception {
        storeAuditProcedure();
        installTrigger(OWNER, true, false);
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL, List.of());
        TriggerDispatcher.dispatch(event("gone", OWNER, 0));
        assertNull(auditRow("gone"));
    }

    @Test
    public void test_skips_when_the_procedure_was_removed_while_queued() throws Exception {
        storeAuditProcedure();
        installTrigger(OWNER, true, false);
        cache.removeProceduresForProject(TestGlobals.PROJECT);
        fs.metadataFiles().deleteProcedure(TestGlobals.PROJECT, "audit");
        TriggerDispatcher.dispatch(event("no-procedure", OWNER, 0));
        assertNull(auditRow("no-procedure"));
    }

    @Test
    public void test_stamps_issued_requests_with_incremented_depth() throws Exception {
        ProcedureOperationHelper.executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, "audit",
                "import db from 'db'; import args from 'args';" + "db.save(db.name, '" + AUDIT_COLL
                        + "', { _id: args.id, depth: args.depth });" + "return 'ok';"),
                OWNER);
        installTrigger(OWNER, true, true);
        TriggerDispatcher.dispatch(event("depth-one", OWNER, 1));
        final var row = auditRow("depth-one");
        assertNotNull(row);
        assertEquals(1d, row.get("depth").asJsonNumber().getValue().doubleValue());
    }

    @Test
    public void test_script_failure_is_logged_and_swallowed() throws Exception {
        ProcedureOperationHelper.executeSave(
                new SaveProcedureRequest(TestGlobals.PROJECT, "audit", "throw new Error('trigger blew up');"), OWNER);
        installTrigger(OWNER, true, false);
        final var failedBefore = triggerExecutor.getFailed();
        assertDoesNotThrow(() -> TriggerDispatcher.dispatch(event("boom", OWNER, 0)));
        assertEquals(failedBefore + 1, triggerExecutor.getFailed());
    }

    // With the run log off there is no record to consume, so the run is not wrapped in a transaction at
    // all: it applies its effects directly, which is the trade triggerRunLogEnabled=false makes.
    @Test
    public void test_runs_without_a_durable_record_when_the_run_log_is_disabled() throws Exception {
        TestUtils.setPrivateField(configuration, "triggerRunLogEnabled", false);
        try {
            storeAuditProcedure();
            installTrigger(OWNER, true, false);
            TriggerDispatcher.dispatch(event("unlogged", OWNER, 0));
            assertNotNull(auditRow("unlogged"), "the effects still apply without a run record");
        } finally {
            TestUtils.setPrivateField(configuration, "triggerRunLogEnabled", true);
        }
    }

    @Test
    public void test_a_failure_without_a_record_is_terminal() throws Exception {
        TestUtils.setPrivateField(configuration, "triggerRunLogEnabled", false);
        TestUtils.setPrivateField(configuration, "triggerMaxAttempts", 3);
        try {
            ProcedureOperationHelper.executeSave(
                    new SaveProcedureRequest(TestGlobals.PROJECT, "audit", "throw new Error('no record');"), OWNER);
            installTrigger(OWNER, true, false);
            final var retriedBefore = triggerExecutor.getRetried();
            assertDoesNotThrow(() -> TriggerDispatcher.dispatch(event("unlogged-boom", OWNER, 0)));
            assertEquals(retriedBefore, triggerExecutor.getRetried(), "nothing to replay means nothing to retry");
        } finally {
            TestUtils.setPrivateField(configuration, "triggerRunLogEnabled", true);
        }
    }

    @Test
    public void test_args_carry_writer_as_acting_user_and_the_definer_as_definer() throws Exception {
        storeAuditProcedure();
        installTrigger(OWNER, true, false);
        TriggerDispatcher.dispatch(event("identities", WRITER, 0));
        final var row = auditRow("identities");
        assert row != null;
        assertEquals(WRITER, row.get("by").asJsonString().getValue());
        assertEquals(OWNER, row.get("definer").asJsonString().getValue());
        assertEquals("CREATED", row.get("event").asJsonString().getValue());
    }

    @Test
    public void test_batch_mode_passes_documents() throws Exception {
        ProcedureOperationHelper
                .executeSave(
                        new SaveProcedureRequest(TestGlobals.PROJECT, "audit",
                                "import db from 'db'; import args from 'args';" + "db.save(db.name, '" + AUDIT_COLL
                                        + "', { _id: 'batch', count: args.documents.length });" + "return 'ok';"),
                        OWNER);
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL,
                List.of(new TriggerDefinition("audit", new LinkedHashSet<>(Set.of(EventType.CREATED)), "audit",
                        TriggerDefinition.MODE_BATCH, false, true, OWNER, 1L, 1L, 1L, OWNER)));
        TriggerDispatcher.dispatch(new TriggerEvent(EventType.CREATED, TestGlobals.PROJECT, TestGlobals.COLL, "audit",
                "audit", true, List.of(entry("a"), entry("b")), OWNER, 0));
        assertEquals(2d,
                Objects.requireNonNull(auditRow("batch")).get("count").asJsonNumber().getValue().doubleValue());
    }

    @Test
    public void test_trigger_timeout_is_applied() throws Exception {
        ProcedureOperationHelper.executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, "audit", "while (true) { }"),
                OWNER);
        installTrigger(OWNER, true, false);
        TestUtils.setPrivateField(configuration, "triggerTimeoutMs", 50L);
        final var failedBefore = triggerExecutor.getFailed();
        final var start = System.currentTimeMillis();
        TriggerDispatcher.dispatch(event("slow", OWNER, 0));
        assertTrue(System.currentTimeMillis() - start < 4_000, "the trigger budget, not scriptTimeoutMs, applied");
        assertEquals(failedBefore + 1, triggerExecutor.getFailed());
    }

    private void storeThrowingProcedure(String message) throws Exception {
        ProcedureOperationHelper.executeSave(
                new SaveProcedureRequest(TestGlobals.PROJECT, "audit", "throw new Error('" + message + "');"), OWNER);
    }

    private static String recordRunFor(String id) {
        return TriggerRunLog.record(new TriggerRunLog.TriggerRunDescriptor(TestGlobals.PROJECT, TestGlobals.COLL,
                "audit", "audit", EventType.CREATED, false, OWNER, 0, System.currentTimeMillis(), List.of(entry(id))));
    }

    private static TriggerEvent lastAttemptEvent(String id, String runId) {
        return new TriggerEvent(EventType.CREATED, TestGlobals.PROJECT, TestGlobals.COLL, "audit", "audit", false,
                List.of(entry(id)), OWNER, 0, runId, 1);
    }

    @Test
    public void test_a_script_error_naming_no_quorum_is_not_a_free_retry() throws Exception {
        TestUtils.setPrivateField(configuration, "triggerRunLogEnabled", true);
        TestUtils.setPrivateField(configuration, "triggerMaxAttempts", 1);
        TestUtils.setPrivateField(configuration, "triggerRetryBackoffMs", 60_000L);
        TestUtils.setPrivateField(configuration, "triggerRetryMaxBackoffMs", 60_000L);
        try {
            installTrigger(OWNER, true, false);
            storeThrowingProcedure(ErrorCode.NO_QUORUM.getDefaultMessage());
            final var waitingRun = recordRunFor("waiting");
            TriggerDispatcher.dispatch(lastAttemptEvent("waiting", waitingRun));
            assertEquals(TriggerRunStatus.DEAD_LETTERED, statusOf(waitingRun),
                    "the unbounded cluster retry is chosen from the response's error code, not from a message the"
                            + " script itself controls");

            IocContainer.get(CompiledProcedureCache.class).invalidateProject(TestGlobals.PROJECT);
            storeThrowingProcedure("something the trigger itself got wrong");
            final var brokenRun = recordRunFor("broken");
            TriggerDispatcher.dispatch(lastAttemptEvent("broken", brokenRun));
            assertEquals(TriggerRunStatus.DEAD_LETTERED, statusOf(brokenRun),
                    "a genuine trigger failure on the last attempt is dead-lettered");
        } finally {
            TestUtils.setPrivateField(configuration, "triggerMaxAttempts", 3);
            TestUtils.setPrivateField(configuration, "triggerRetryBackoffMs", 1_000L);
            TestUtils.setPrivateField(configuration, "triggerRunLogEnabled", false);
            TriggerTestSupport.consumeAllPendingRuns();
        }
    }

    private static void saveDocument(String id, String value) throws Exception {
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        final var object = new JsonObject();
        object.add("_id", new JsonString(id));
        object.add("value", new JsonString(value));
        request.setDocument(object);
        request.set_id(id);
        SaveOperationHelper.executeSave(request);
    }

    private static void deleteDocument(String id) throws Exception {
        final var request = new DeleteRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.set_id(id);
        DeleteOperationHelper.executeDelete(request);
    }

    private static TriggerEvent invokeRetryOf(TriggerEvent event) throws Exception {
        final var method = TriggerDispatcher.class.getDeclaredMethod("withCurrentEntries", TriggerEvent.class);
        method.setAccessible(true);
        return (TriggerEvent) method.invoke(null, event.retry(event.getAttempt() + 1));
    }

    @Test
    public void test_a_retried_updated_trigger_sees_the_current_document_not_the_original_snapshot() throws Exception {
        saveDocument("retry-fresh", "A");
        final var original = new TriggerEvent(EventType.UPDATED, TestGlobals.PROJECT, TestGlobals.COLL, "audit",
                "audit", false, List.of(entry("retry-fresh")), OWNER, 0, "retry-fresh-run", 1);
        saveDocument("retry-fresh", "B");

        final var retried = invokeRetryOf(original);

        assertNotNull(retried, "the document still exists, so the retry must proceed");
        assertEquals("B", retried.getEntries().getFirst().getData().get("value").asJsonString().getValue(),
                "a retried UPDATED trigger must see the document's current value, not the value captured at the"
                        + " original commit");
    }

    @Test
    public void test_a_retry_is_skipped_when_the_document_no_longer_exists() throws Exception {
        saveDocument("retry-gone", "A");
        final var original = new TriggerEvent(EventType.UPDATED, TestGlobals.PROJECT, TestGlobals.COLL, "audit",
                "audit", false, List.of(entry("retry-gone")), OWNER, 0, "retry-gone-run", 1);
        deleteDocument("retry-gone");

        final var retried = invokeRetryOf(original);

        assertNull(retried,
                "a retry for a document that no longer exists must be skipped, not replayed on stale" + " data");
    }

    @Test
    public void test_a_retried_deleted_trigger_still_uses_its_captured_snapshot() throws Exception {
        final var deletedEntry = entry("retry-deleted");
        deletedEntry.getData().add("value", new JsonString("captured"));
        final var original = new TriggerEvent(EventType.DELETED, TestGlobals.PROJECT, TestGlobals.COLL, "audit",
                "audit", false, List.of(deletedEntry), OWNER, 0, "retry-deleted-run", 1);

        final var retried = invokeRetryOf(original);

        assertNotNull(retried, "a DELETED retry has nothing to re-read and must still proceed from its capture");
        assertEquals("captured", retried.getEntries().getFirst().getData().get("value").asJsonString().getValue());
    }

    @Test
    public void test_a_batch_retry_proceeds_with_the_surviving_subset() throws Exception {
        saveDocument("retry-batch-a", "A");
        saveDocument("retry-batch-b", "B");
        final var original = new TriggerEvent(EventType.CREATED, TestGlobals.PROJECT, TestGlobals.COLL, "audit",
                "audit", true, List.of(entry("retry-batch-a"), entry("retry-batch-b")), OWNER, 0, "retry-batch-run", 1);
        deleteDocument("retry-batch-a");

        final var retried = invokeRetryOf(original);

        assertNotNull(retried, "one surviving id is still enough for the batch retry to proceed");
        assertEquals(1, retried.getEntries().size());
        assertEquals("retry-batch-b", retried.getEntries().getFirst().get_id());
    }
}
