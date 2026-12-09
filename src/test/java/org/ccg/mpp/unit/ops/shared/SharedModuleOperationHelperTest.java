package org.ccg.mpp.unit.ops.shared;

import static org.ccg.mpp.test.SharedModuleFixtures.everywhere;
import static org.ccg.mpp.test.SharedModuleFixtures.save;
import static org.ccg.mpp.test.SharedModuleFixtures.sharedWith;
import static org.ccg.mpp.test.SharedModuleFixtures.stored;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.admin.AdminProjectEntry;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.ProcedureOperationHelper;
import org.ccg.mpp.ops.SharedModuleOperationHelper;
import org.ccg.mpp.ops.req.DeleteSharedModuleRequest;
import org.ccg.mpp.ops.req.ListSharedModulesRequest;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.ops.req.SaveSharedModuleRequest;
import org.ccg.mpp.ops.req.validations.RequestValidator;
import org.ccg.mpp.ops.resp.ListSharedModulesResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.SaveSharedModuleResponse;
import org.ccg.mpp.test.SharedModuleFixtures;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class SharedModuleOperationHelperTest {
    private static final String PROJECT = TestGlobals.PROJECT;
    private static final String OTHER = "sm_other_project";
    private static final String LIB = "export const one = 1;";
    private static final Configuration configuration = Configuration.getInstance();
    private final FileSystem fs = IocContainer.get(FileSystem.class);

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        AdminOperationHelper.saveProjectEntry(new AdminProjectEntry(OTHER));
        IocContainer.get(FileSystem.class).createProjectFolder(OTHER);
    }

    @AfterAll
    static void tearDown() throws Exception {
        SharedModuleFixtures.clear();
        TestUtils.setPrivateField(configuration, "scriptsEnabled", true);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        SharedModuleFixtures.clear();
        TestUtils.setPrivateField(configuration, "scriptsEnabled", true);
    }

    private static ErrorCode codeOf(OperationResponse response) {
        return response.getErrorCode() == null ? null : ErrorCode.byCode(response.getErrorCode());
    }

    @Test
    public void test_save_creates_version_one_and_a_resave_raises_it() throws Exception {
        final var first = save(sharedWith("postgres", LIB, PROJECT));
        assertEquals(1L, assertInstanceOf(SaveSharedModuleResponse.class, first).getVersion());
        final var second = save(sharedWith("postgres", "export const two = 2;", PROJECT, OTHER));
        assertEquals(2L, ((SaveSharedModuleResponse) second).getVersion());
        final var definition = stored("postgres");
        assertEquals(Stream.of(PROJECT, OTHER).sorted().toList(), definition.getProjects());
        assertEquals(SharedModuleFixtures.ADMIN, definition.getUpdatedBy());
        assertNotNull(fs.metadataFiles().readSharedModule("postgres"));
        assertEquals(List.of("postgres"), fs.metadataFiles().listSharedModuleNames());
    }

    @Test
    public void test_if_version_guards_the_save() {
        final var stale = sharedWith("postgres", LIB, PROJECT);
        stale.setIfVersion(0L);
        assertEquals(OperationStatus.OK, save(stale).getStatus());
        assertEquals(ErrorCode.PROCEDURE_VERSION_CONFLICT, codeOf(save(stale)));
        final var current = sharedWith("postgres", LIB, PROJECT);
        current.setIfVersion(1L);
        assertEquals(OperationStatus.OK, save(current).getStatus());
    }

    @Test
    public void test_scripts_disabled_refuses_the_save() throws Exception {
        TestUtils.setPrivateField(configuration, "scriptsEnabled", false);
        assertEquals(ErrorCode.SCRIPTS_DISABLED, codeOf(save(everywhere("text", LIB))));
    }

    @Test
    public void test_unparsable_and_oversized_sources_are_refused() throws Exception {
        final var unparsable = save(everywhere("text", "export const = ;"));
        assertEquals(ErrorCode.INVALID_PROCEDURE, codeOf(unparsable));
        assertTrue(unparsable.getMessage().contains("line"), unparsable.getMessage());
        final var original = configuration.getScriptMaxSourceBytes();
        TestUtils.setPrivateField(configuration, "scriptMaxSourceBytes", 8L);
        try {
            assertEquals(ErrorCode.SCRIPT_TOO_LARGE, codeOf(save(everywhere("text", LIB))));
        } finally {
            TestUtils.setPrivateField(configuration, "scriptMaxSourceBytes", original);
        }
    }

    @Test
    public void test_an_unknown_project_is_refused() {
        final var response = save(sharedWith("postgres", LIB, PROJECT, "sm_missing"));
        assertEquals(ErrorCode.PROJECT_NOT_FOUND, codeOf(response));
        assertTrue(response.getMessage().contains("sm_missing"));
        assertNull(stored("postgres"));
    }

    @Test
    public void test_a_project_name_must_match_its_registered_casing_exactly() {
        final var response = save(sharedWith("postgres", LIB, PROJECT.toUpperCase(Locale.ROOT)));
        assertEquals(ErrorCode.PROJECT_NOT_FOUND, codeOf(response));
        assertNull(stored("postgres"));
        assertEquals(OperationStatus.OK, save(sharedWith("postgres", LIB, PROJECT)).getStatus());
        assertEquals(List.of(PROJECT), stored("postgres").getProjects());
    }

    @Test
    public void test_an_unreadable_module_fails_the_listing_instead_of_being_left_out() throws Exception {
        save(everywhere("text", LIB));
        fs.metadataFiles().writeSharedModule("broken", "not json at all");
        final var listed = SharedModuleOperationHelper.process(new ListSharedModulesRequest(), null);
        assertEquals(ErrorCode.ERROR_RETRIEVING, codeOf(listed));
        assertFalse(listed instanceof ListSharedModulesResponse);
    }

    @Test
    public void test_the_module_count_is_capped_but_a_replacement_still_saves() {
        configuration.override(ConfigKey.MAX_SHARED_MODULES, "1");
        assertEquals(OperationStatus.OK, save(everywhere("first", LIB)).getStatus());
        assertEquals(ErrorCode.TOO_MANY_SHARED_MODULES, codeOf(save(everywhere("second", LIB))));
        assertEquals(OperationStatus.OK, save(everywhere("first", "export const two = 2;")).getStatus());
    }

    @Test
    public void test_a_name_differing_only_in_case_collides_on_disk() {
        assertEquals(OperationStatus.OK, save(everywhere("Driver", LIB)).getStatus());
        assertEquals(ErrorCode.NAME_COLLIDES_ON_DISK, codeOf(save(everywhere("driver", LIB))));
    }

    @Test
    public void test_delete_removes_the_module_and_answers_ok_when_it_is_missing() throws Exception {
        save(everywhere("text", LIB));
        final var deleted = SharedModuleOperationHelper.process(new DeleteSharedModuleRequest("text"), null);
        assertEquals(OperationStatus.OK, deleted.getStatus());
        assertNull(stored("text"));
        assertNull(fs.metadataFiles().readSharedModule("text"));
        final var again = SharedModuleOperationHelper.process(new DeleteSharedModuleRequest("text"), null);
        assertEquals(OperationStatus.OK, again.getStatus());
    }

    @Test
    public void test_a_shared_module_cannot_import_procedures_the_script_module_or_computed_names() {
        for (final var source : List.of("import { a } from \"procedures/lib\"; export const b = a;",
                "export async function load(name) { return import(name); }",
                "import script from \"script\"; export const s = script;",
                "export async function load(n) { return `${await import(n)}`; }",
                "export async function lib() { return import(\"procedures/lib\"); }")) {
            final var response = save(everywhere("text", source));
            assertEquals(ErrorCode.INVALID_SHARED_MODULE, codeOf(response), source);
        }
    }

    @Test
    public void test_a_shared_import_must_exist_be_enabled_and_cover_the_importer() {
        final var importer = "import { one } from \"shared/base\"; export const two = one + 1;";
        assertEquals(ErrorCode.PROCEDURE_IMPORT_NOT_FOUND, codeOf(save(everywhere("derived", importer))));
        save(sharedWith("base", LIB, PROJECT));
        assertEquals(OperationStatus.OK, save(sharedWith("derived", importer, PROJECT)).getStatus());
        assertEquals(ErrorCode.PROCEDURE_IMPORT_NOT_FOUND,
                codeOf(save(sharedWith("derived", importer, PROJECT, OTHER))));
        assertEquals(ErrorCode.PROCEDURE_IMPORT_NOT_FOUND, codeOf(save(everywhere("derived", importer))));
        final var disabled = everywhere("base", LIB);
        disabled.setEnabled(false);
        save(disabled);
        assertEquals(ErrorCode.PROCEDURE_IMPORT_NOT_FOUND, codeOf(save(sharedWith("derived", importer, PROJECT))));
        save(everywhere("base", LIB));
        assertEquals(OperationStatus.OK, save(everywhere("derived", importer)).getStatus());
        assertEquals(OperationStatus.OK,
                save(everywhere("selfish", "export const x = 1; import(\"shared/selfish\");")).getStatus());
    }

    @Test
    public void test_a_procedure_may_import_only_modules_shared_with_its_project() throws Exception {
        save(sharedWith("base", LIB, OTHER));
        final var request = new SaveProcedureRequest(PROJECT, "user",
                "import { one } from \"shared/base\"; return one;");
        final var refused = ProcedureOperationHelper.executeSave(request, null);
        assertEquals(ErrorCode.PROCEDURE_IMPORT_NOT_FOUND, codeOf(refused));
        save(sharedWith("base", LIB, PROJECT, OTHER));
        assertEquals(OperationStatus.OK, ProcedureOperationHelper.executeSave(request, null).getStatus());
        fs.metadataFiles().deleteProcedure(PROJECT, "user");
        IocContainer.get(Cache.class).removeProcedure(PROJECT, "user");
    }

    @Test
    public void test_requests_are_validated_before_they_reach_the_helper() {
        assertFalse(RequestValidator.validate(everywhere("ab", LIB)).isValid());
        assertFalse(RequestValidator.validate(everywhere("valid", " ")).isValid());
        final var both = everywhere("text", LIB);
        both.setProjects(List.of(PROJECT));
        assertEquals(ErrorCode.INVALID_SHARED_MODULE, RequestValidator.validate(both).getErrorCode());
        final var neither = new SaveSharedModuleRequest("text", LIB);
        assertEquals(ErrorCode.INVALID_SHARED_MODULE, RequestValidator.validate(neither).getErrorCode());
        neither.setProjects(List.of());
        assertEquals(ErrorCode.INVALID_SHARED_MODULE, RequestValidator.validate(neither).getErrorCode());
        assertFalse(RequestValidator.validate(sharedWith("text", LIB, "admin")).isValid());
        assertFalse(RequestValidator.validate(sharedWith("text", LIB, "a/b")).isValid());
        assertTrue(RequestValidator.validate(sharedWith("text", LIB, PROJECT)).isValid());
        configuration.override(ConfigKey.MAX_PROJECTS, "1");
        try {
            assertEquals(ErrorCode.INVALID_SHARED_MODULE,
                    RequestValidator.validate(sharedWith("text", LIB, PROJECT, OTHER)).getErrorCode());
        } finally {
            configuration.override(ConfigKey.MAX_PROJECTS, ConfigKey.MAX_PROJECTS.defaultValue());
        }
        assertFalse(RequestValidator.validate(new DeleteSharedModuleRequest("..")).isValid());
        assertTrue(RequestValidator.validate(new ListSharedModulesRequest()).isValid());
        assertTrue(RequestValidator.validate(new ListSharedModulesRequest(PROJECT)).isValid());
        assertFalse(RequestValidator.validate(new ListSharedModulesRequest("x")).isValid());
    }

    @Test
    public void test_request_fields_round_trip() {
        final var save = new SaveSharedModuleRequest();
        save.setName("postgres");
        save.setScript(LIB);
        save.setDescription("driver");
        save.setAllProjects(false);
        save.setProjects(List.of(PROJECT));
        assertEquals("postgres", save.getName());
        assertEquals(LIB, save.getScript());
        assertEquals("driver", save.getDescription());
        assertFalse(save.isAllProjects());
        assertEquals(List.of(PROJECT), save.getProjects());
        final var delete = new DeleteSharedModuleRequest();
        delete.setName("postgres");
        assertEquals("postgres", delete.getName());
    }

    @Test
    public void test_process_rejects_other_operations() {
        assertThrows(IllegalArgumentException.class,
                () -> SharedModuleOperationHelper.process(new SaveProcedureRequest(PROJECT, "x", "1"), null));
    }
}
