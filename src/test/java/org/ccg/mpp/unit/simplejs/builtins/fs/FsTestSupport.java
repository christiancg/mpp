package org.ccg.mpp.unit.simplejs.builtins.fs;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import org.ccg.mpp.data.auth.PermissionLevel;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.UserOperationHelper;
import org.ccg.mpp.ops.req.CreateUserRequest;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.EnforcingProjectAccess;
import org.ccg.mpp.simplejs.host.ProjectHostBindings;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.ScriptResult;
import org.ccg.mpp.test.ProjectFilesFixture;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;

public final class FsTestSupport {
    public static final String WRITER = "fswriter";
    public static final String READER = "fsreader";
    public static final String PROJECT = TestGlobals.PROJECT;
    private static final SimpleJs simpleJs = IocContainer.get(SimpleJs.class);
    private static final EJson eJson = IocContainer.get(EJson.class);

    private FsTestSupport() {
    }

    public static void setUpServer() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        TestUtils.createAdmin(WRITER);
        createReader(Map.of(PROJECT, PermissionLevel.READ));
    }

    public static void tearDownServer() throws Exception {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    public static void startFiles() throws Exception {
        ProjectFilesFixture.start();
    }

    public static void stopFiles() {
        ProjectFilesFixture.stop();
    }

    private static void createReader(Map<String, PermissionLevel> projects) {
        final var request = new CreateUserRequest();
        request.setUsername(READER);
        request.setPassword("password123");
        request.setAdmin(false);
        request.setGlobalPermissions(new HashSet<>());
        request.setProjectPermissions(new HashMap<>(projects));
        request.setCollectionPermissions(new HashMap<>());
        UserOperationHelper.processCreateUser(request);
    }

    public static ResourceLimits limits() {
        return new ResourceLimits(-1, 30_000L, 200, 64L * 1024 * 1024);
    }

    public static ScriptResult run(String source) {
        return runAs(WRITER, source, limits());
    }

    public static ScriptResult runAs(String user, String source, ResourceLimits limits) {
        final var project = new EnforcingProjectAccess(user, null, PROJECT);
        return simpleJs.run(source, ProjectHostBindings.of(new JsonObject(), project, project.files(), _ -> {
        }, limits, null));
    }

    public static String eval(String body) {
        return json(run("import fs from 'fs';\n" + body));
    }

    public static String json(ScriptResult result) {
        if (result.isError()) {
            throw new AssertionError(result.getErrorName() + ": " + result.getErrorMessage());
        }
        return eJson.toJson(result.getValue());
    }
}
