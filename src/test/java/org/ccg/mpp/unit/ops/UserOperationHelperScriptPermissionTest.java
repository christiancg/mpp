package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashMap;
import java.util.HashSet;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.data.auth.ScriptPermissionLevel;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.UserOperationHelper;
import org.ccg.mpp.ops.admin.RestampedRecords;
import org.ccg.mpp.ops.req.ChangePermissionsRequest;
import org.ccg.mpp.ops.req.CreateUserRequest;
import org.ccg.mpp.ops.req.RequestParser;
import org.ccg.mpp.ops.req.validations.RequestValidator;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class UserOperationHelperScriptPermissionTest {
    private final Cache cache = IocContainer.get(Cache.class);

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
    }

    @AfterAll
    static void tearDown() throws Exception {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static CreateUserRequest createRequest() {
        final var request = new CreateUserRequest();
        request.setUsername("promoted");
        request.setPassword("password123");
        request.setAdmin(false);
        request.setGlobalPermissions(new HashSet<>());
        request.setProjectPermissions(new HashMap<>());
        request.setCollectionPermissions(new HashMap<>());
        return request;
    }

    // Backward compatibility over the wire: an existing client sending a boolean keeps working
    @Test
    public void test_create_user_accepts_boolean_script_permissions() {
        final var parsed = (CreateUserRequest) RequestParser
                .parseRequest("{\"type\":\"CREATE_USER\",\"username\":\"legacyclient\",\"password\":\"password123\","
                        + "\"scriptPermissions\":{\"myProject\":true}}");
        assertTrue(RequestValidator.validate(parsed).isValid());
        assertEquals(OperationStatus.OK, UserOperationHelper.processCreateUser(parsed).getStatus());
        final var stored = cache.getAdminUserEntry("legacyclient");
        assertTrue(stored.canRunScripts("myProject"));
        assertFalse(stored.canManageScripts("myProject"));
    }

    @Test
    public void test_create_user_accepts_level_strings() {
        final var parsed = (CreateUserRequest) RequestParser
                .parseRequest("{\"type\":\"CREATE_USER\",\"username\":\"levelclient\",\"password\":\"password123\","
                        + "\"scriptPermissions\":{\"myProject\":\"MANAGE\"}}");
        assertTrue(RequestValidator.validate(parsed).isValid());
        assertEquals(OperationStatus.OK, UserOperationHelper.processCreateUser(parsed).getStatus());
        assertTrue(cache.getAdminUserEntry("levelclient").canManageScripts("myProject"));
    }

    @Test
    public void test_invalid_level_string_is_a_validation_error() {
        final var parsed = RequestParser
                .parseRequest("{\"type\":\"CREATE_USER\",\"username\":\"typoclient\",\"password\":\"password123\","
                        + "\"scriptPermissions\":{\"myProject\":\"MANAGER\"}}");
        final var validation = RequestValidator.validate(parsed);
        assertFalse(validation.isValid());
        assertTrue(validation.getErrorMessage().contains("MANAGE"), validation.getErrorMessage());
    }

    @Test
    public void test_change_permissions_can_promote_and_demote() {
        final var create = createRequest();
        final var initial = new HashMap<String, ScriptPermissionLevel>();
        initial.put("myProject", ScriptPermissionLevel.RUN);
        create.setScriptPermissions(initial);
        UserOperationHelper.processCreateUser(create);
        assertFalse(cache.getAdminUserEntry("promoted").canManageScripts("myProject"));

        final var promote = new ChangePermissionsRequest();
        promote.setUsername("promoted");
        promote.setAdmin(false);
        promote.setGlobalPermissions(new HashSet<>());
        promote.setProjectPermissions(new HashMap<>());
        promote.setCollectionPermissions(new HashMap<>());
        final var manage = new HashMap<String, ScriptPermissionLevel>();
        manage.put("myProject", ScriptPermissionLevel.MANAGE);
        promote.setScriptPermissions(manage);
        assertEquals(OperationStatus.OK,
                UserOperationHelper.processChangePermissions(promote, new RestampedRecords()).getStatus());
        assertTrue(cache.getAdminUserEntry("promoted").canManageScripts("myProject"));

        final var demote = new ChangePermissionsRequest();
        demote.setUsername("promoted");
        demote.setAdmin(false);
        demote.setGlobalPermissions(new HashSet<>());
        demote.setProjectPermissions(new HashMap<>());
        demote.setCollectionPermissions(new HashMap<>());
        final var none = new HashMap<String, ScriptPermissionLevel>();
        none.put("myProject", ScriptPermissionLevel.NONE);
        demote.setScriptPermissions(none);
        assertEquals(OperationStatus.OK,
                UserOperationHelper.processChangePermissions(demote, new RestampedRecords()).getStatus());
        assertFalse(cache.getAdminUserEntry("promoted").canRunScripts("myProject"));
    }

    @Test
    public void test_reserved_project_in_script_permissions_is_rejected() {
        final var parsed = RequestParser
                .parseRequest("{\"type\":\"CREATE_USER\",\"username\":\"reservedclient\",\"password\":\"password123\","
                        + "\"scriptPermissions\":{\"admin\":\"MANAGE\"}}");
        assertFalse(RequestValidator.validate(parsed).isValid());
        assertNull(ErrorCode.byCode("nonexistent"));
    }
}
