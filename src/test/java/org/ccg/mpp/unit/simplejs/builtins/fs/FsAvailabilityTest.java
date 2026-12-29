package org.ccg.mpp.unit.simplejs.builtins.fs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.bckg_ops.events.TriggerEvent;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.MiddlewarePhase;
import org.ccg.mpp.data.TriggerDefinition;
import org.ccg.mpp.data.admin.AdminUserEntry;
import org.ccg.mpp.data.auth.PermissionLevel;
import org.ccg.mpp.data.auth.ScriptPermissionLevel;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.ProcedureOperationHelper;
import org.ccg.mpp.ops.ScriptOperationHelper;
import org.ccg.mpp.ops.TriggerDispatcher;
import org.ccg.mpp.ops.req.RunScriptRequest;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.ops.resp.RunScriptResponse;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.BeforeTriggerHostBindings;
import org.ccg.mpp.simplejs.host.CapturingHostBindings;
import org.ccg.mpp.simplejs.host.ConsoleCapture;
import org.ccg.mpp.simplejs.host.DecidingHostBindings;
import org.ccg.mpp.simplejs.host.EnforcingProjectAccess;
import org.ccg.mpp.simplejs.host.MiddlewareDecision;
import org.ccg.mpp.simplejs.host.PipelineHostBindings;
import org.ccg.mpp.simplejs.host.ProjectHostBindings;
import org.ccg.mpp.simplejs.host.ScriptResult;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.TriggerTestSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class FsAvailabilityTest {
    private static final SimpleJs simpleJs = IocContainer.get(SimpleJs.class);
    private static final Configuration configuration = Configuration.getInstance();
    private static final String UNAVAILABLE = "File access is not available here";
    private static final String IMPORT_FS = "import fs from 'fs'; return 'imported';";
    private static final String OWNER = "fsowner";
    private static final String DEFINER = "fsdefiner";

    @BeforeAll
    static void setUp() throws Exception {
        FsTestSupport.setUpServer();
        TriggerTestSupport.createDefiner(OWNER);
        AdminOperationHelper.saveUserEntry(new AdminUserEntry(DEFINER, "hash", false, new HashSet<>(),
                new HashMap<>(java.util.Map.of(TestGlobals.PROJECT, PermissionLevel.READ_WRITE)), new HashMap<>(),
                new HashMap<>(java.util.Map.of(TestGlobals.PROJECT, ScriptPermissionLevel.RUN))));
    }

    @AfterAll
    static void tearDown() throws Exception {
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        FsTestSupport.tearDownServer();
    }

    @BeforeEach
    void start() throws Exception {
        FsTestSupport.startFiles();
    }

    @AfterEach
    void stop() throws Exception {
        TriggerTestSupport.clearTriggersAndProcedures();
        FsTestSupport.stopFiles();
    }

    private static void assertUnavailable(ScriptResult result) {
        assertTrue(result.isError(), "fs must not load here");
        assertEquals(UNAVAILABLE, result.getErrorMessage());
    }

    @Test
    public void test_a_before_trigger_and_a_pipeline_script_have_no_fs() {
        assertUnavailable(simpleJs.run(IMPORT_FS,
                BeforeTriggerHostBindings.live(TestGlobals.PROJECT, FsTestSupport.limits(), null)));
        assertUnavailable(simpleJs.run("import fs from 'node:fs/promises'; return 1;",
                PipelineHostBindings.of(FsTestSupport.limits())));
    }

    @Test
    public void test_an_unscoped_run_has_no_fs() {
        final var project = new EnforcingProjectAccess(FsTestSupport.WRITER, null);
        assertNull(project.files());
        assertUnavailable(
                simpleJs.run(IMPORT_FS, ProjectHostBindings.of(new JsonObject(), project, project.files(), _ -> {
                }, FsTestSupport.limits(), null)));
    }

    @Test
    public void test_the_decorating_bindings_hand_the_files_through() {
        final var project = new EnforcingProjectAccess(FsTestSupport.WRITER, null, TestGlobals.PROJECT);
        final var files = project.files();
        assertSame(files, project.files());
        final var bindings = ProjectHostBindings.of(new JsonObject(), project, files, _ -> {
        }, FsTestSupport.limits(), null);
        assertSame(files, DecidingHostBindings
                .forMiddleware(bindings, new MiddlewareDecision(MiddlewarePhase.INGRESS, Set.of())).files());
        assertSame(files, new CapturingHostBindings(bindings, new ConsoleCapture(10, 100)).files());
    }

    @Test
    public void test_every_alias_loads_on_a_project_surface() {
        assertEquals("[true,true,true]", FsTestSupport.json(FsTestSupport.run("import a from 'fs';"
                + " import b from 'node:fs'; import c from 'node:fs/promises'; return [a === b, c === a.promises,"
                + " typeof a.readFileSync === 'function'];")));
    }

    @Test
    public void test_run_script_reaches_the_files() {
        final var response = (RunScriptResponse) ScriptOperationHelper
                .execute(
                        new RunScriptRequest(TestGlobals.PROJECT,
                                "import fs from 'fs'; fs.writeFileSync('/run.txt', 'ran');"
                                        + " return fs.readFileSync('/run.txt', 'utf8');",
                                null),
                        FsTestSupport.WRITER, null);
        assertEquals("ran", response.getResult().asJsonString().getValue(), response.getMessage());
    }

    @Test
    public void test_a_trigger_reaches_the_files() throws Exception {
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        ProcedureOperationHelper.executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, "fsjob",
                "import fs from 'fs'; import args from 'args'; fs.writeFileSync('/trigger-' + args.document._id,"
                        + " 'fired'); return 'ok';"),
                OWNER);
        final var trigger = new TriggerDefinition("fsaudit", new LinkedHashSet<>(Set.of(EventType.CREATED)), "fsjob",
                TriggerDefinition.MODE_DOCUMENT, false, true, DEFINER, 1L, 1L, 1L, DEFINER);
        IocContainer.get(Cache.class).putTriggers(TestGlobals.PROJECT, TestGlobals.COLL, List.of(trigger));
        TriggerDispatcher.dispatch(new TriggerEvent(EventType.CREATED, TestGlobals.PROJECT, TestGlobals.COLL, "fsaudit",
                "fsjob", false, List.of(TriggerTestSupport.entry("doc1")), OWNER, 0, null));
        final var check = FsTestSupport.run("import fs from 'fs'; return fs.readFileSync('/trigger-doc1', 'utf8');");
        assertFalse(check.isError(), check.getErrorMessage());
        assertEquals("fired", check.getValue().asJsonString().getValue());
    }
}
