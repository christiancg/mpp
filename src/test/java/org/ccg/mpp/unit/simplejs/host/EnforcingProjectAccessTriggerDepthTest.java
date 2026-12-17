package org.ccg.mpp.unit.simplejs.host;

import static org.ccg.mpp.test.FieldChangeRequests.document;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.HashSet;
import java.util.function.Consumer;
import org.ccg.mpp.cluster.ClusterConfig;
import org.ccg.mpp.cluster.ClusterRouter;
import org.ccg.mpp.ops.UserOperationHelper;
import org.ccg.mpp.ops.req.CreateUserRequest;
import org.ccg.mpp.ops.req.RequestParser;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.host.EnforcingProjectAccess;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

public class EnforcingProjectAccessTriggerDepthTest {
    private static final String WRITER = "triggerdepthadmin";
    private static final int DEPTH = 2;
    private static final String CONDITION = "{'fieldOperatorType':'EQUALS','field':'tag','value':'a'}";

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        final var request = new CreateUserRequest();
        request.setUsername(WRITER);
        request.setPassword("password123");
        request.setAdmin(true);
        request.setGlobalPermissions(new HashSet<>());
        request.setProjectPermissions(new HashMap<>());
        request.setCollectionPermissions(new HashMap<>());
        UserOperationHelper.processCreateUser(request);
    }

    @AfterAll
    static void tearDown() throws Exception {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static int forwardedDepth(Consumer<EnforcingProjectAccess> write) throws Exception {
        final var router = mock(ClusterRouter.class);
        final var forwarded = ArgumentCaptor.forClass(String.class);
        when(router.forward(any(), forwarded.capture(), anyBoolean(), any(), any()))
                .thenReturn("{\"type\":\"SAVE\",\"status\":\"ERROR\",\"message\":\"refused by the owner\"}");
        final var config = mock(ClusterConfig.class);
        when(config.isEnabled()).thenReturn(true);
        final var access = new EnforcingProjectAccess(WRITER, null, null, DEPTH);
        final var dispatch = TestUtils.getPrivateField(access, "requests", Object.class);
        TestUtils.setPrivateField(dispatch, "clusterConfig", config);
        TestUtils.setPrivateField(dispatch, "clusterRouter", router);

        assertThrows(JsThrowException.class, () -> write.accept(access));

        return RequestParser.parseRequest(forwarded.getValue()).getTriggerDepth();
    }

    @Test
    public void test_a_forwarded_update_keeps_the_trigger_depth() throws Exception {
        assertEquals(DEPTH, forwardedDepth(access -> access.update(TestGlobals.PROJECT, TestGlobals.COLL,
                document(CONDITION), document("{'unset':['b']}"))));
    }

    @Test
    public void test_a_forwarded_update_by_id_keeps_the_trigger_depth() throws Exception {
        assertEquals(DEPTH, forwardedDepth(
                access -> access.updateById(TestGlobals.PROJECT, TestGlobals.COLL, "a", document("{'unset':['b']}"))));
    }

    @Test
    public void test_a_forwarded_update_where_keeps_the_trigger_depth() throws Exception {
        assertEquals(DEPTH, forwardedDepth(access -> access.updateWhere(TestGlobals.PROJECT, TestGlobals.COLL,
                document(CONDITION), document("{'b':1}"))));
    }

    @Test
    public void test_a_forwarded_delete_where_keeps_the_trigger_depth() throws Exception {
        assertEquals(DEPTH, forwardedDepth(
                access -> access.deleteWhere(TestGlobals.PROJECT, TestGlobals.COLL, document(CONDITION))));
    }
}
