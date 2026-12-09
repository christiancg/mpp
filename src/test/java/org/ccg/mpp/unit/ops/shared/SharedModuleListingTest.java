package org.ccg.mpp.unit.ops.shared;

import static org.ccg.mpp.test.SharedModuleFixtures.everywhere;
import static org.ccg.mpp.test.SharedModuleFixtures.save;
import static org.ccg.mpp.test.SharedModuleFixtures.sharedWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.data.admin.AdminProjectEntry;
import org.ccg.mpp.data.admin.AdminUserEntry;
import org.ccg.mpp.data.auth.PermissionLevel;
import org.ccg.mpp.data.auth.ScriptPermissionLevel;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.SharedModuleOperationHelper;
import org.ccg.mpp.ops.auth.AuthorizationChecker;
import org.ccg.mpp.ops.req.DeleteSharedModuleRequest;
import org.ccg.mpp.ops.req.ListSharedModulesRequest;
import org.ccg.mpp.ops.resp.ListSharedModulesResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.test.SharedModuleFixtures;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class SharedModuleListingTest {
    private static final String PROJECT = TestGlobals.PROJECT;
    private static final String OTHER = "sml_other_project";
    private static final String SECRET = "sml_secret_project";
    private static final String ADMIN = "sml_admin";
    private static final String READER = "sml_reader";
    private static final String MANAGER = "sml_manager";
    private static final String STRANGER = "sml_stranger";
    private static final String LIB = "export const one = 1;";

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        final var fs = IocContainer.get(FileSystem.class);
        for (final var project : List.of(OTHER, SECRET)) {
            AdminOperationHelper.saveProjectEntry(new AdminProjectEntry(project));
            fs.createProjectFolder(project);
        }
        AdminOperationHelper.saveUserEntry(user(ADMIN, true, Map.of(), Map.of()));
        AdminOperationHelper.saveUserEntry(user(READER, false, Map.of(PROJECT, PermissionLevel.READ), Map.of()));
        AdminOperationHelper.saveUserEntry(
                user(MANAGER, false, Map.of(OTHER, PermissionLevel.READ), Map.of(OTHER, ScriptPermissionLevel.MANAGE)));
        AdminOperationHelper.saveUserEntry(user(STRANGER, false, Map.of(), Map.of()));
        SharedModuleFixtures.clear();
        save(sharedWith("postgres", LIB, PROJECT, OTHER, SECRET));
        save(sharedWith("secret", LIB, SECRET));
        save(everywhere("text", LIB));
    }

    @AfterAll
    static void tearDown() throws Exception {
        SharedModuleFixtures.clear();
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static AdminUserEntry user(String name, boolean admin, Map<String, PermissionLevel> projects,
            Map<String, ScriptPermissionLevel> scripts) {
        return new AdminUserEntry(name, "h", admin, Set.of(), new HashMap<>(projects), new HashMap<>(),
                new HashMap<>(scripts));
    }

    private static OperationResponse list(String actingUser, String projectName, boolean includeSource) {
        final var request = projectName == null
                ? new ListSharedModulesRequest()
                : new ListSharedModulesRequest(projectName);
        request.setIncludeSource(includeSource);
        return SharedModuleOperationHelper.process(request, actingUser);
    }

    private static List<JsonObject> modules(OperationResponse response) {
        return ((ListSharedModulesResponse) response).getSharedModules();
    }

    private static List<String> names(OperationResponse response) {
        return modules(response).stream().map(module -> module.get("name").asJsonString().getValue()).toList();
    }

    private static JsonObject named(OperationResponse response, String name) {
        return modules(response).stream().filter(module -> name.equals(module.get("name").asJsonString().getValue()))
                .findFirst().orElseThrow();
    }

    private static List<String> projectsOf(JsonObject module) {
        return module.get("projects").asJsonArray().asList().stream().map(element -> element.asJsonString().getValue())
                .toList();
    }

    @Test
    public void test_an_admin_lists_everything_with_every_project_and_the_source_on_request() {
        final var response = list(ADMIN, null, true);
        assertEquals(List.of("postgres", "secret", "text"), names(response));
        assertEquals(3, projectsOf(named(response, "postgres")).size());
        assertTrue(named(response, "secret").has("source"));
        assertTrue(named(list(ADMIN, null, false), "secret").has("sourceHash"));
        assertFalse(named(list(ADMIN, null, false), "secret").has("source"));
        assertEquals(List.of("postgres", "secret", "text"), names(list(null, null, false)));
    }

    @Test
    public void test_a_reader_sees_only_what_reaches_their_projects_and_only_those_project_names() {
        final var response = list(READER, null, false);
        assertEquals(List.of("postgres", "text"), names(response));
        assertEquals(List.of(PROJECT), projectsOf(named(response, "postgres")));
        assertFalse(named(response, "postgres").has("sourceHash"));
        assertEquals(List.of("postgres", "text"), names(list(READER, PROJECT, false)));
    }

    @Test
    public void test_a_reader_cannot_ask_for_the_source_or_an_invisible_project() {
        assertEquals(ErrorCode.SOURCE_REQUIRES_MANAGE.getCode(), list(READER, PROJECT, true).getErrorCode());
        assertEquals(ErrorCode.SOURCE_REQUIRES_MANAGE.getCode(), list(READER, null, true).getErrorCode());
        assertEquals(ErrorCode.NO_PERMISSIONS.getCode(), list(READER, SECRET, false).getErrorCode());
        assertEquals(ErrorCode.PROJECT_NOT_FOUND.getCode(), list(READER, "sml_missing", false).getErrorCode());
    }

    @Test
    public void test_a_manager_reads_the_source_of_modules_shared_with_the_project_they_manage() {
        final var response = list(MANAGER, OTHER, true);
        assertEquals(List.of("postgres", "text"), names(response));
        assertTrue(named(response, "postgres").has("source"));
        assertEquals(List.of(OTHER), projectsOf(named(response, "postgres")));
        assertTrue(named(list(MANAGER, null, false), "postgres").has("sourceHash"));
        assertTrue(named(list(MANAGER, null, false), "text").has("sourceHash"));
    }

    @Test
    public void test_a_user_with_no_grants_sees_only_modules_shared_with_every_project() {
        final var response = list(STRANGER, null, false);
        assertEquals(List.of("text"), names(response));
        assertEquals(List.of(), projectsOf(named(response, "text")));
        assertFalse(named(response, "text").has("sourceHash"));
    }

    @Test
    public void test_a_disabled_module_is_still_listed_and_says_so() {
        final var dormant = sharedWith("dormant", LIB, PROJECT);
        dormant.setEnabled(false);
        save(dormant);
        try {
            assertEquals(JsonBoolean.FALSE, named(list(ADMIN, null, false), "dormant").get("enabled"));
            assertEquals(JsonBoolean.FALSE, named(list(READER, PROJECT, false), "dormant").get("enabled"));
            assertEquals(JsonBoolean.TRUE, named(list(READER, PROJECT, false), "postgres").get("enabled"));
        } finally {
            SharedModuleOperationHelper.process(new DeleteSharedModuleRequest("dormant"), null);
        }
    }

    @Test
    public void test_only_admins_save_and_delete_but_anyone_lists() {
        final var reader = IocContainer.get(Cache.class).getAdminUserEntry(READER);
        final var admin = IocContainer.get(Cache.class).getAdminUserEntry(ADMIN);
        assertFalse(AuthorizationChecker.check(everywhere("x_module", LIB), reader).isAllowed());
        assertFalse(AuthorizationChecker.check(new DeleteSharedModuleRequest("x_module"), reader).isAllowed());
        assertTrue(AuthorizationChecker.check(new ListSharedModulesRequest(), reader).isAllowed());
        assertTrue(AuthorizationChecker.check(new ListSharedModulesRequest(SECRET), reader).isAllowed());
        assertTrue(AuthorizationChecker.check(everywhere("x_module", LIB), admin).isAllowed());
        assertTrue(AuthorizationChecker.isAdminOnly(OperationType.SAVE_SHARED_MODULE));
        assertFalse(AuthorizationChecker.isAdminOnly(OperationType.LIST_SHARED_MODULES));
    }
}
