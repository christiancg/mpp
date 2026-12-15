package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.List;
import java.util.Set;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.TriggerDefinition;
import org.ccg.mpp.data.admin.AdminUserEntry;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.ProcedureOperationHelper;
import org.ccg.mpp.ops.TriggerOperationHelper;
import org.ccg.mpp.ops.req.DeleteProcedureRequest;
import org.ccg.mpp.ops.req.DeleteTriggerRequest;
import org.ccg.mpp.ops.req.ListTriggersRequest;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.ops.req.SaveTriggerRequest;
import org.ccg.mpp.ops.resp.ListTriggersResponse;
import org.ccg.mpp.ops.resp.SaveTriggerResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class TriggerOperationHelperTest {
    private static final String ACTOR = "alice";
    private static final Configuration configuration = Configuration.getInstance();
    private final Cache cache = IocContainer.get(Cache.class);
    private final FileSystem fs = IocContainer.get(FileSystem.class);

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
    }

    @AfterAll
    static void tearDown() throws Exception {
        TestUtils.setPrivateField(configuration, "scriptsEnabled", true);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        TestUtils.setPrivateField(configuration, "scriptsEnabled", true);
        TestUtils.setPrivateField(configuration, "scriptMaxSourceBytes", 262_144L);
        fs.metadataFiles().deleteTriggers(TestGlobals.PROJECT, TestGlobals.COLL);
        cache.removeTriggers(TestGlobals.PROJECT, TestGlobals.COLL);
        for (final var name : fs.metadataFiles().listProcedureNames(TestGlobals.PROJECT)) {
            fs.metadataFiles().deleteProcedure(TestGlobals.PROJECT, name);
        }
        cache.removeProceduresForProject(TestGlobals.PROJECT);
        ProcedureOperationHelper.executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, "recalc", "return 1;"),
                ACTOR);
    }

    private static SaveTriggerRequest request(String name) {
        return new SaveTriggerRequest(TestGlobals.PROJECT, TestGlobals.COLL, name, List.of("CREATED"), "recalc");
    }

    private SaveTriggerResponse save(SaveTriggerRequest request) throws Exception {
        final var response = TriggerOperationHelper.executeSave(request, ACTOR);
        assertInstanceOf(SaveTriggerResponse.class, response, response.getMessage());
        return (SaveTriggerResponse) response;
    }

    @Test
    public void test_save_persists_the_trigger() throws Exception {
        final var response = save(request("audit"));
        assertEquals(1L, response.getVersion());
        assertEquals(ACTOR, response.getDefiner());
        final var stored = cache.getTriggersFor(TestGlobals.PROJECT, TestGlobals.COLL);
        assertEquals(1, stored.size());
        assertEquals("audit", stored.getFirst().getName());
        assertEquals("recalc", stored.getFirst().getProcedureName());
    }

    @Test
    public void test_save_rejects_the_reserved_history_collection() throws Exception {
        IocContainer.get(FileSystem.class).createCollectionFile(TestGlobals.PROJECT,
                Globals.SCRIPT_RUNS_COLLECTION_NAME);
        AdminOperationHelper.createPageCollections(TestGlobals.PROJECT, Globals.SCRIPT_RUNS_COLLECTION_NAME);
        AdminOperationHelper.saveCollectionEntry(
                new org.ccg.mpp.data.admin.AdminCollEntry(TestGlobals.PROJECT, Globals.SCRIPT_RUNS_COLLECTION_NAME));

        final var response = TriggerOperationHelper.executeSave(new SaveTriggerRequest(TestGlobals.PROJECT,
                Globals.SCRIPT_RUNS_COLLECTION_NAME, "t", List.of("CREATED"), "recalc"), ACTOR);

        assertEquals(ErrorCode.INVALID_TRIGGER.getCode(), response.getErrorCode(),
                "accepting it reports success for a trigger that afterWrite short-circuits and never fires");
    }

    @Test
    public void test_save_rejects_unknown_collection() throws Exception {
        final var response = TriggerOperationHelper.executeSave(
                new SaveTriggerRequest(TestGlobals.PROJECT, "missingColl", "t", List.of("CREATED"), "recalc"), ACTOR);
        assertEquals(ErrorCode.PROJECT_NOT_FOUND.getCode(), response.getErrorCode());
    }

    @Test
    public void test_save_rejects_empty_events() throws Exception {
        final var request = new SaveTriggerRequest(TestGlobals.PROJECT, TestGlobals.COLL, "t", List.of(), "recalc");
        final var response = TriggerOperationHelper.executeSave(request, ACTOR);
        assertEquals(ErrorCode.INVALID_TRIGGER.getCode(), response.getErrorCode());
        assertTrue(response.getMessage().contains("at least one event"));
    }

    @Test
    public void test_save_rejects_unknown_event() throws Exception {
        final var request = new SaveTriggerRequest(TestGlobals.PROJECT, TestGlobals.COLL, "t", List.of("EXPLODED"),
                "recalc");
        final var response = TriggerOperationHelper.executeSave(request, ACTOR);
        assertEquals(ErrorCode.INVALID_TRIGGER.getCode(), response.getErrorCode());
        assertTrue(response.getMessage().contains("EXPLODED"));
    }

    @Test
    public void test_save_rejects_unknown_mode() throws Exception {
        final var request = request("t");
        request.setMode("sometimes");
        final var response = TriggerOperationHelper.executeSave(request, ACTOR);
        assertEquals(ErrorCode.INVALID_TRIGGER.getCode(), response.getErrorCode());
        assertTrue(response.getMessage().contains("document"));
    }

    @Test
    public void test_save_rejects_missing_procedure() throws Exception {
        final var request = new SaveTriggerRequest(TestGlobals.PROJECT, TestGlobals.COLL, "t", List.of("CREATED"),
                "nonexistent");
        assertEquals(ErrorCode.PROCEDURE_NOT_FOUND.getCode(),
                TriggerOperationHelper.executeSave(request, ACTOR).getErrorCode());
    }

    @Test
    public void test_save_rejects_disabled_procedure() throws Exception {
        final var disabled = new SaveProcedureRequest(TestGlobals.PROJECT, "off", "return 1;");
        disabled.setEnabled(false);
        ProcedureOperationHelper.executeSave(disabled, ACTOR);
        final var request = new SaveTriggerRequest(TestGlobals.PROJECT, TestGlobals.COLL, "t", List.of("CREATED"),
                "off");
        assertEquals(ErrorCode.PROCEDURE_NOT_FOUND.getCode(),
                TriggerOperationHelper.executeSave(request, ACTOR).getErrorCode());
    }

    @Test
    public void test_save_replaces_trigger_of_same_name() throws Exception {
        save(request("audit"));
        final var second = request("audit");
        second.setMode(TriggerDefinition.MODE_BATCH);
        assertEquals(2L, save(second).getVersion());
        final var stored = cache.getTriggersFor(TestGlobals.PROJECT, TestGlobals.COLL);
        assertEquals(1, stored.size());
        assertTrue(stored.getFirst().isBatchMode());
    }

    @Test
    public void test_save_keeps_other_triggers() throws Exception {
        save(request("first"));
        save(request("second"));
        assertEquals(2, cache.getTriggersFor(TestGlobals.PROJECT, TestGlobals.COLL).size());
    }

    @Test
    public void test_stale_if_version_conflicts() throws Exception {
        save(request("audit"));
        final var request = request("audit");
        request.setIfVersion(99L);
        assertEquals(ErrorCode.PROCEDURE_VERSION_CONFLICT.getCode(),
                TriggerOperationHelper.executeSave(request, ACTOR).getErrorCode());
    }

    @Test
    public void test_save_stamps_definer_from_acting_user() throws Exception {
        save(request("audit"));
        assertEquals(ACTOR, cache.getTriggersFor(TestGlobals.PROJECT, TestGlobals.COLL).getFirst().getDefiner());
    }

    @Test
    public void test_re_save_by_an_admin_re_stamps_definer() throws Exception {
        save(request("audit"));
        AdminOperationHelper
                .saveUserEntry(new AdminUserEntry("bob", "h", true, Set.of(), new HashMap<>(), new HashMap<>()));
        try {
            TriggerOperationHelper.executeSave(request("audit"), "bob");
            assertEquals("bob", cache.getTriggersFor(TestGlobals.PROJECT, TestGlobals.COLL).getFirst().getDefiner());
        } finally {
            AdminOperationHelper.deleteUserEntry("bob");
        }
    }

    @Test
    public void test_delete_is_idempotent_when_absent() throws Exception {
        assertEquals(OperationStatus.OK,
                TriggerOperationHelper
                        .executeDelete(new DeleteTriggerRequest(TestGlobals.PROJECT, TestGlobals.COLL, "never"), ACTOR)
                        .getStatus());
    }

    @Test
    public void test_delete_removes_the_trigger_and_the_file_when_last() throws Exception {
        save(request("audit"));
        assertEquals(OperationStatus.OK,
                TriggerOperationHelper
                        .executeDelete(new DeleteTriggerRequest(TestGlobals.PROJECT, TestGlobals.COLL, "audit"), ACTOR)
                        .getStatus());
        assertTrue(cache.getTriggersFor(TestGlobals.PROJECT, TestGlobals.COLL).isEmpty());
        assertNull(fs.metadataFiles().readTriggers(TestGlobals.PROJECT, TestGlobals.COLL));
    }

    @Test
    public void test_delete_rejects_unknown_collection() throws Exception {
        assertEquals(ErrorCode.PROJECT_NOT_FOUND.getCode(),
                TriggerOperationHelper
                        .executeDelete(new DeleteTriggerRequest(TestGlobals.PROJECT, "missingColl", "t"), ACTOR)
                        .getErrorCode());
    }

    @Test
    public void test_deleting_referenced_procedure_is_rejected() throws Exception {
        save(request("audit"));
        final var response = ProcedureOperationHelper
                .executeDelete(new DeleteProcedureRequest(TestGlobals.PROJECT, "recalc"), ACTOR);
        assertEquals(ErrorCode.INVALID_TRIGGER.getCode(), response.getErrorCode());
        assertTrue(response.getMessage().contains("audit"));
        assertNotNull(cache.getProcedure(TestGlobals.PROJECT, "recalc"));
    }

    @Test
    public void test_deleting_unreferenced_procedure_is_allowed() throws Exception {
        save(request("audit"));
        ProcedureOperationHelper.executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, "spare", "return 2;"),
                ACTOR);
        assertEquals(OperationStatus.OK, ProcedureOperationHelper
                .executeDelete(new DeleteProcedureRequest(TestGlobals.PROJECT, "spare"), ACTOR).getStatus());
    }

    @Test
    public void test_list_returns_the_collection_name() throws Exception {
        save(request("audit"));
        final var response = (ListTriggersResponse) TriggerOperationHelper
                .executeList(new ListTriggersRequest(TestGlobals.PROJECT, TestGlobals.COLL));
        assertEquals(1, response.getTriggers().size());
        assertEquals(TestGlobals.COLL,
                response.getTriggers().getFirst().get("collectionName").asJsonString().getValue());
    }

    @Test
    public void test_list_without_collection_covers_the_whole_project() throws Exception {
        save(request("audit"));
        final var response = (ListTriggersResponse) TriggerOperationHelper
                .executeList(new ListTriggersRequest(TestGlobals.PROJECT, null));
        assertEquals(1, response.getTriggers().size());
    }

    @Test
    public void test_list_rejects_unknown_project() {
        assertEquals(ErrorCode.PROJECT_NOT_FOUND.getCode(),
                TriggerOperationHelper.executeList(new ListTriggersRequest("missingProject", null)).getErrorCode());
    }

    @Test
    public void test_trigger_referencing_finds_nothing_when_absent() {
        assertNull(TriggerOperationHelper.triggerReferencing(TestGlobals.PROJECT, "recalc"));
    }

    @Test
    public void test_save_response_type_is_save_trigger() throws Exception {
        assertEquals(OperationType.SAVE_TRIGGER, save(request("audit")).getType());
    }

    private static SaveTriggerRequest timed(long timeoutMs) {
        final var request = request("notify");
        request.setTimeoutMs(timeoutMs);
        return request;
    }

    @Test
    public void test_save_trigger_keeps_timeout() throws Exception {
        save(timed(15_000));
        assertEquals(15_000L, cache.getTriggersFor(TestGlobals.PROJECT, TestGlobals.COLL).getFirst().getTimeoutMs());
        final var listed = (ListTriggersResponse) TriggerOperationHelper
                .executeList(new ListTriggersRequest(TestGlobals.PROJECT, TestGlobals.COLL));
        assertEquals(15_000L, listed.getTriggers().getFirst().get("timeoutMs").asJsonNumber().getValue().longValue());
    }

    @Test
    public void test_negative_timeout_is_400_14() throws Exception {
        final var response = TriggerOperationHelper.executeSave(timed(-1), ACTOR);
        assertEquals(ErrorCode.INVALID_TRIGGER.getCode(), response.getErrorCode());
        assertTrue(response.getMessage().contains("negative"), response.getMessage());
    }

    @Test
    public void test_timeout_above_ceiling_is_400_14_naming_the_ceiling() throws Exception {
        final var response = TriggerOperationHelper.executeSave(timed(300_001), ACTOR);
        assertEquals(ErrorCode.INVALID_TRIGGER.getCode(), response.getErrorCode());
        assertTrue(response.getMessage().contains("triggerMaxTimeoutMs (300000 ms)"), response.getMessage());
        assertTrue(cache.getTriggersFor(TestGlobals.PROJECT, TestGlobals.COLL).isEmpty());
    }

    @Test
    public void test_timeout_equal_to_ceiling_is_accepted() throws Exception {
        save(timed(300_000));
        assertEquals(300_000L, cache.getTriggersFor(TestGlobals.PROJECT, TestGlobals.COLL).getFirst().getTimeoutMs());
    }

    @Test
    public void test_zero_timeout_means_default() throws Exception {
        save(timed(0));
        final var stored = cache.getTriggersFor(TestGlobals.PROJECT, TestGlobals.COLL).getFirst();
        assertEquals(0L, stored.getTimeoutMs());
        assertFalse(stored.toJsonObject().has("timeoutMs"));
    }

}
