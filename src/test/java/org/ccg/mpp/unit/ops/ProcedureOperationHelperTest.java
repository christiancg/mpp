package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.*;

import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.ProcedureOperationHelper;
import org.ccg.mpp.ops.req.DeleteProcedureRequest;
import org.ccg.mpp.ops.req.ListProceduresRequest;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.ops.resp.ListProceduresResponse;
import org.ccg.mpp.ops.resp.SaveProcedureResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ProcedureOperationHelperTest {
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
        TestUtils.setPrivateField(configuration, "scriptMaxSourceBytes",
                ConfigKey.SCRIPT_MAX_SOURCE_BYTES.defaultValue());
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        TestUtils.setPrivateField(configuration, "scriptsEnabled", true);
        TestUtils.setPrivateField(configuration, "scriptMaxSourceBytes", 262_144L);
        for (final var name : fs.metadataFiles().listProcedureNames(TestGlobals.PROJECT)) {
            fs.metadataFiles().deleteProcedure(TestGlobals.PROJECT, name);
        }
        cache.removeProceduresForProject(TestGlobals.PROJECT);
    }

    private static SaveProcedureRequest saveRequest(String script) {
        return new SaveProcedureRequest(TestGlobals.PROJECT, "p", script);
    }

    @Test
    public void test_a_save_invalidates_the_compiled_entry() throws Exception {
        final var compiledProcedures = org.ccg.mpp.ioc.IocContainer.get(org.ccg.mpp.ops.CompiledProcedureCache.class);
        save("return 1;");
        final var stale = compiledProcedures.get(TestGlobals.PROJECT, "p", 1L, "return 1;");

        save("return 2;");

        assertNotSame(stale, compiledProcedures.get(TestGlobals.PROJECT, "p", 1L, "return 1;"),
                "an in-flight compile can re-publish a key after a delete, so the save must invalidate too");
    }

    private SaveProcedureResponse save(String script) throws Exception {
        final var response = ProcedureOperationHelper.executeSave(saveRequest(script), ACTOR);
        assertInstanceOf(SaveProcedureResponse.class, response, response.getMessage());
        return (SaveProcedureResponse) response;
    }

    @Test
    public void test_save_rejects_when_scripts_disabled() throws Exception {
        TestUtils.setPrivateField(configuration, "scriptsEnabled", false);
        final var response = ProcedureOperationHelper.executeSave(saveRequest("return 1;"), ACTOR);
        assertEquals(OperationStatus.FORBIDDEN, response.getStatus());
        assertEquals(ErrorCode.SCRIPTS_DISABLED.getCode(), response.getErrorCode());
        assertEquals(OperationType.SAVE_PROCEDURE, response.getType());
    }

    @Test
    public void test_save_rejects_unknown_project() throws Exception {
        final var response = ProcedureOperationHelper
                .executeSave(new SaveProcedureRequest("missingProject", "p", "return 1;"), ACTOR);
        assertEquals(ErrorCode.PROJECT_NOT_FOUND.getCode(), response.getErrorCode());
        assertTrue(response.getMessage().contains("missingProject"));
    }

    @Test
    public void test_save_rejects_oversized_source() throws Exception {
        TestUtils.setPrivateField(configuration, "scriptMaxSourceBytes", 8L);
        final var response = ProcedureOperationHelper.executeSave(saveRequest("return 123456789;"), ACTOR);
        assertEquals(ErrorCode.SCRIPT_TOO_LARGE.getCode(), response.getErrorCode());
    }

    @Test
    public void test_save_rejects_unparseable_source() throws Exception {
        final var response = ProcedureOperationHelper.executeSave(saveRequest("return (;"), ACTOR);
        assertEquals(ErrorCode.INVALID_PROCEDURE.getCode(), response.getErrorCode());
        assertTrue(response.getMessage().contains("line"), response.getMessage());
        assertNull(cache.getProcedure(TestGlobals.PROJECT, "p"));
    }

    @Test
    public void test_save_assigns_version_one_then_increments() throws Exception {
        assertEquals(1L, save("return 1;").getVersion());
        assertEquals(2L, save("return 2;").getVersion());
        assertEquals(3L, save("return 3;").getVersion());
        assertEquals("return 3;", cache.getProcedure(TestGlobals.PROJECT, "p").getSource());
    }

    @Test
    public void test_save_preserves_created_at_on_update() throws Exception {
        save("return 1;");
        final var createdAt = cache.getProcedure(TestGlobals.PROJECT, "p").getCreatedAt();
        save("return 2;");
        assertEquals(createdAt, cache.getProcedure(TestGlobals.PROJECT, "p").getCreatedAt());
    }

    @Test
    public void test_save_records_the_acting_user() throws Exception {
        save("return 1;");
        assertEquals(ACTOR, cache.getProcedure(TestGlobals.PROJECT, "p").getUpdatedBy());
    }

    @Test
    public void test_save_with_stale_if_version_conflicts() throws Exception {
        save("return 1;");
        final var request = saveRequest("return 2;");
        request.setIfVersion(99L);
        final var response = ProcedureOperationHelper.executeSave(request, ACTOR);
        assertEquals(ErrorCode.PROCEDURE_VERSION_CONFLICT.getCode(), response.getErrorCode());
        assertEquals("return 1;", cache.getProcedure(TestGlobals.PROJECT, "p").getSource());
    }

    @Test
    public void test_save_with_matching_if_version_succeeds() throws Exception {
        save("return 1;");
        final var request = saveRequest("return 2;");
        request.setIfVersion(1L);
        assertInstanceOf(SaveProcedureResponse.class, ProcedureOperationHelper.executeSave(request, ACTOR));
        assertEquals("return 2;", cache.getProcedure(TestGlobals.PROJECT, "p").getSource());
    }

    @Test
    public void test_if_version_zero_is_not_treated_as_absent() throws Exception {
        final var create = saveRequest("return 1;");
        create.setIfVersion(0L);
        assertInstanceOf(SaveProcedureResponse.class, ProcedureOperationHelper.executeSave(create, ACTOR));
        final var again = saveRequest("return 2;");
        again.setIfVersion(0L);
        assertEquals(ErrorCode.PROCEDURE_VERSION_CONFLICT.getCode(),
                ProcedureOperationHelper.executeSave(again, ACTOR).getErrorCode());
    }

    @Test
    public void test_delete_is_idempotent_when_absent() throws Exception {
        final var response = ProcedureOperationHelper
                .executeDelete(new DeleteProcedureRequest(TestGlobals.PROJECT, "never-existed"), ACTOR);
        assertEquals(OperationStatus.OK, response.getStatus());
    }

    @Test
    public void test_delete_removes_the_procedure() throws Exception {
        save("return 1;");
        assertEquals(OperationStatus.OK, ProcedureOperationHelper
                .executeDelete(new DeleteProcedureRequest(TestGlobals.PROJECT, "p"), ACTOR).getStatus());
        assertNull(cache.getProcedure(TestGlobals.PROJECT, "p"));
        assertTrue(fs.metadataFiles().listProcedureNames(TestGlobals.PROJECT).isEmpty());
    }

    @Test
    public void test_delete_rejects_unknown_project() throws Exception {
        final var response = ProcedureOperationHelper.executeDelete(new DeleteProcedureRequest("missingProject", "p"),
                ACTOR);
        assertEquals(ErrorCode.PROJECT_NOT_FOUND.getCode(), response.getErrorCode());
    }

    @Test
    public void test_list_omits_source_unless_requested() throws Exception {
        save("return 1;");
        final var withoutSource = (ListProceduresResponse) ProcedureOperationHelper
                .executeList(new ListProceduresRequest(TestGlobals.PROJECT), null);
        assertEquals(1, withoutSource.getProcedures().size());
        assertFalse(withoutSource.getProcedures().getFirst().has("source"));

        final var request = new ListProceduresRequest(TestGlobals.PROJECT);
        request.setIncludeSource(true);
        final var withSource = (ListProceduresResponse) ProcedureOperationHelper.executeList(request, null);
        assertEquals("return 1;", withSource.getProcedures().getFirst().get("source").asJsonString().getValue());
    }

    @Test
    public void test_list_is_empty_for_a_project_with_no_procedures() {
        final var response = (ListProceduresResponse) ProcedureOperationHelper
                .executeList(new ListProceduresRequest(TestGlobals.PROJECT), null);
        assertTrue(response.getProcedures().isEmpty());
    }

    @Test
    public void test_list_rejects_unknown_project() {
        assertEquals(ErrorCode.PROJECT_NOT_FOUND.getCode(),
                ProcedureOperationHelper.executeList(new ListProceduresRequest("missingProject"), null).getErrorCode());
    }

    @Test
    public void test_disabled_flag_is_persisted() throws Exception {
        final var request = saveRequest("return 1;");
        request.setEnabled(false);
        ProcedureOperationHelper.executeSave(request, ACTOR);
        assertFalse(cache.getProcedure(TestGlobals.PROJECT, "p").isEnabled());
    }

    @Test
    public void test_description_is_persisted() throws Exception {
        final var request = saveRequest("return 1;");
        request.setDescription("recalculates the totals");
        ProcedureOperationHelper.executeSave(request, ACTOR);
        assertEquals("recalculates the totals", cache.getProcedure(TestGlobals.PROJECT, "p").getDescription());
    }

    @Test
    public void test_a_version_conflict_names_the_procedure_and_its_version() throws Exception {
        final var request = saveRequest("return 2;");
        request.setIfVersion(4L);
        final var conflict = ErrorCode.PROCEDURE_VERSION_CONFLICT.getDefaultMessage();

        assertEquals(conflict + ": procedure 'p' doesn't exist",
                ProcedureOperationHelper.executeSave(request, ACTOR).getMessage());
        save("return 1;");
        assertEquals(conflict + ": procedure 'p' is at version 1",
                ProcedureOperationHelper.executeSave(request, ACTOR).getMessage());
    }
}
