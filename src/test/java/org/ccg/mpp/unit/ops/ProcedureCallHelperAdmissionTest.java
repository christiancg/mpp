package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.CompiledProcedureCache;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.ProcedureCallHelper;
import org.ccg.mpp.ops.ProcedureOperationHelper;
import org.ccg.mpp.ops.ScriptAdmission;
import org.ccg.mpp.ops.UserOperationHelper;
import org.ccg.mpp.ops.req.CallProcedureRequest;
import org.ccg.mpp.ops.req.CreateUserRequest;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ProcedureCallHelperAdmissionTest {
    private static final String ADMIN = "procadmission";
    private static final Configuration configuration = Configuration.getInstance();
    private static final ScriptAdmission admission = IocContainer.get(ScriptAdmission.class);
    private final Cache cache = IocContainer.get(Cache.class);
    private final FileSystem fs = IocContainer.get(FileSystem.class);

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        final var request = new CreateUserRequest();
        request.setUsername(ADMIN);
        request.setPassword("password123");
        request.setAdmin(true);
        request.setGlobalPermissions(new HashSet<>());
        request.setProjectPermissions(new HashMap<>());
        request.setCollectionPermissions(new HashMap<>());
        UserOperationHelper.processCreateUser(request);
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
        TestUtils.setPrivateField(configuration, "scriptInstructionBudget", 10_000_000L);
        TestUtils.setPrivateField(configuration, "scriptTimeoutMs", 5_000L);
        TestUtils.setPrivateField(configuration, "scriptMaxDepth", 200);
        TestUtils.setPrivateField(configuration, "scriptMaxSourceBytes", 262_144L);
        TestUtils.setPrivateField(configuration, "scriptMaxMemoryBytes", 67_108_864L);
        TestUtils.setPrivateField(configuration, "procedureCacheMaxEntries", 128);
        for (final var name : fs.metadataFiles().listProcedureNames(TestGlobals.PROJECT)) {
            fs.metadataFiles().deleteProcedure(TestGlobals.PROJECT, name);
        }
        cache.removeProceduresForProject(TestGlobals.PROJECT);
        IocContainer.get(CompiledProcedureCache.class).invalidateProject(TestGlobals.PROJECT);
    }

    @AfterEach
    void restoreAdmission() {
        admission.reconfigure(0, 0L);
    }

    private void store() throws Exception {
        assertEquals(OperationStatus.OK, ProcedureOperationHelper
                .executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, "answer", "return 42;"), ADMIN).getStatus());
    }

    private static OperationResponse call(String name) {
        return ProcedureCallHelper.execute(new CallProcedureRequest(TestGlobals.PROJECT, name, null), ADMIN, null);
    }

    @Test
    public void test_rejects_call_procedure_when_saturated() throws Exception {
        store();
        admission.reconfigure(1, 0L);
        assertTrue(admission.tryAcquire());
        try {
            final var response = call("answer");
            assertEquals(OperationStatus.ERROR, response.getStatus());
            assertEquals(ErrorCode.TOO_MANY_RUNNING_SCRIPTS.getCode(), response.getErrorCode());
            assertEquals(OperationType.CALL_PROCEDURE, response.getType());
        } finally {
            admission.release();
        }
    }

    @Test
    public void test_permit_released_after_a_call() throws Exception {
        store();
        admission.reconfigure(1, 0L);
        assertEquals(OperationStatus.OK, call("answer").getStatus());
        assertEquals(1, admission.available());
        assertEquals(OperationStatus.OK, call("answer").getStatus());
    }

    @Test
    public void test_unknown_procedure_does_not_consume_a_permit() {
        admission.reconfigure(1, 0L);
        assertTrue(admission.tryAcquire());
        try {
            assertEquals(ErrorCode.PROCEDURE_NOT_FOUND.getCode(), call("nosuch").getErrorCode());
        } finally {
            admission.release();
        }
        assertEquals(1, admission.available());
    }
}
