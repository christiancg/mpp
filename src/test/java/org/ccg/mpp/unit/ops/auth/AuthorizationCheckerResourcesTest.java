package org.ccg.mpp.unit.ops.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.ccg.mpp.data.admin.AdminUserEntry;
import org.ccg.mpp.data.auth.PermissionLevel;
import org.ccg.mpp.data.auth.ScriptPermissionLevel;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.auth.AuthorizationChecker;
import org.ccg.mpp.ops.req.DeleteResourceRequest;
import org.ccg.mpp.ops.req.ListResourcesRequest;
import org.ccg.mpp.ops.req.OperationRequest;
import org.ccg.mpp.ops.req.SaveResourceRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

public class AuthorizationCheckerResourcesTest {
    private static final String PROJECT = TestGlobals.PROJECT;
    private static final String OWNER = "res_owner";

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        AdminOperationHelper.updateProjectOwners(PROJECT, List.of(OWNER));
    }

    @AfterAll
    static void tearDown() throws Exception {
        AdminOperationHelper.updateProjectOwners(PROJECT, List.of());
        TestUtils.standardTearDown();
    }

    private static AdminUserEntry userWith(String who) {
        return switch (who) {
            case "admin" -> new AdminUserEntry("admin", "h", true, Set.of(), new HashMap<>(), new HashMap<>());
            case "owner" -> new AdminUserEntry(OWNER, "h", false, Set.of(), new HashMap<>(), new HashMap<>());
            default ->
                new AdminUserEntry("user", "h", false, Set.of(), new HashMap<>(Map.of(PROJECT, PermissionLevel.READ)),
                        new HashMap<>(), new HashMap<>(Map.of(PROJECT, ScriptPermissionLevel.valueOf(who))));
        };
    }

    private static OperationRequest requestFor(String operation) {
        return switch (operation) {
            case "SAVE" -> new SaveResourceRequest(PROJECT, "flags", "config");
            case "DELETE" -> new DeleteResourceRequest(PROJECT, "flags");
            default -> {
                final var list = new ListResourcesRequest(PROJECT);
                list.setIncludeValues("LIST_VALUES".equals(operation));
                yield list;
            }
        };
    }

    @ParameterizedTest
    @CsvSource({"NONE,SAVE,false", "NONE,DELETE,false", "NONE,LIST,true", "NONE,LIST_VALUES,false", "RUN,SAVE,false",
            "RUN,DELETE,false", "RUN,LIST,true", "RUN,LIST_VALUES,false", "MANAGE,SAVE,true", "MANAGE,DELETE,true",
            "MANAGE,LIST,true", "MANAGE,LIST_VALUES,true", "owner,SAVE,true", "owner,DELETE,true",
            "owner,LIST_VALUES,true", "admin,SAVE,true", "admin,DELETE,true", "admin,LIST_VALUES,true"})
    public void test_resources_follow_the_script_management_levels(String who, String operation, boolean allowed) {
        final var result = AuthorizationChecker.check(requestFor(operation), userWith(who));

        assertEquals(allowed, result.isAllowed(), who + " " + operation);
    }

    @ParameterizedTest
    @CsvSource({"NONE", "RUN"})
    public void test_values_without_manage_are_refused_with_403_6(String level) {
        final var result = AuthorizationChecker.check(requestFor("LIST_VALUES"), userWith(level));

        assertEquals("403-6", result.getErrorCode().getCode());
    }
}
