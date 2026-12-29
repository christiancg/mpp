package org.ccg.mpp.unit.simplejs.host;

import static org.ccg.mpp.test.SharedModuleFixtures.everywhere;
import static org.ccg.mpp.test.SharedModuleFixtures.save;
import static org.ccg.mpp.test.SharedModuleFixtures.sharedWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.admin.AdminProjectEntry;
import org.ccg.mpp.data.admin.AdminUserEntry;
import org.ccg.mpp.data.auth.PermissionLevel;
import org.ccg.mpp.data.auth.ScriptPermissionLevel;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.BeforeTriggerHostBindings;
import org.ccg.mpp.simplejs.host.EnforcingProjectAccess;
import org.ccg.mpp.simplejs.host.HostModule;
import org.ccg.mpp.simplejs.host.HostModuleRegistry;
import org.ccg.mpp.simplejs.host.ProjectHostBindings;
import org.ccg.mpp.simplejs.host.ProjectModuleResolver;
import org.ccg.mpp.simplejs.host.ScriptResult;
import org.ccg.mpp.simplejs.host.SharedModuleResolver;
import org.ccg.mpp.test.SharedModuleFixtures;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

public class SharedModuleImportTest {
    private static final String PROJECT = TestGlobals.PROJECT;
    private static final String OTHER = "smi_other_project";
    private static final String RUNNER = "smi_runner";
    private static final String MANAGER = "smi_manager";
    private static final String LIB = "export function double(n) { return n * 2; }";
    private static final Configuration configuration = Configuration.getInstance();

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        AdminOperationHelper.saveProjectEntry(new AdminProjectEntry(OTHER));
        saveUser(RUNNER, ScriptPermissionLevel.RUN);
        saveUser(MANAGER, ScriptPermissionLevel.MANAGE);
    }

    @AfterAll
    static void tearDown() throws Exception {
        SharedModuleFixtures.clear();
        TestUtils.setPrivateField(configuration, "scriptProcedureImportEnabled", true);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        SharedModuleFixtures.clear();
        TestUtils.setPrivateField(configuration, "scriptProcedureImportEnabled", true);
        save(sharedWith("mathlib", LIB, PROJECT));
    }

    private static void saveUser(String name, ScriptPermissionLevel level) throws Exception {
        AdminOperationHelper.saveUserEntry(new AdminUserEntry(name, "unused", false, new HashSet<>(),
                new HashMap<>(Map.of(PROJECT, PermissionLevel.READ_WRITE)), new HashMap<>(),
                new HashMap<>(Map.of(PROJECT, level))));
    }

    private static ScriptResult execute(String username, String project, String script) {
        final var access = new EnforcingProjectAccess(username, null, project);
        return new SimpleJs().run(script,
                ProjectHostBindings.of(null, access, null, ProjectHostBindings.limitsFromConfiguration(), null));
    }

    private static String run(String username, String project, String script) {
        return execute(username, project, script).getValue().asJsonString().getValue();
    }

    private static String runAsManager(String script) {
        return run(MANAGER, PROJECT, script);
    }

    @Test
    public void test_a_script_imports_a_module_shared_with_its_project() {
        assertEquals("42", runAsManager("import { double } from 'shared/mathlib'; return String(double(21));"));
    }

    @Test
    public void test_a_module_not_shared_with_the_project_cannot_be_found() {
        final var message = run(MANAGER, OTHER,
                "try { await import('shared/mathlib'); return 'found'; }" + " catch (e) { return e.message; }");
        assertEquals("Cannot find module 'shared/mathlib'", message);
    }

    @Test
    public void test_a_module_shared_with_every_project_reaches_any_project() {
        save(everywhere("textlib", "export const shout = (s) => s.toUpperCase();"));
        assertEquals("HI", run(MANAGER, OTHER, "import { shout } from 'shared/textlib'; return shout('hi');"));
    }

    @Test
    public void test_shared_modules_import_each_other_and_run_once_per_run() {
        save(everywhere("counter", "export const box = { n: 0 }; box.n++;"));
        save(sharedWith("chain", "import { box } from 'shared/counter'; export const seen = box;", PROJECT));
        assertEquals("1", runAsManager("""
                import { box } from 'shared/counter';
                import { seen } from 'shared/chain';
                return String(seen === box ? box.n : -1);
                """));
    }

    @Test
    public void test_a_disabled_module_and_the_import_switch_hide_it() throws Exception {
        final var script = "try { await import('shared/mathlib'); return 'found'; } catch (e) { return e.message; }";
        final var disabled = sharedWith("mathlib", LIB, PROJECT);
        disabled.setEnabled(false);
        save(disabled);
        assertEquals("Cannot find module 'shared/mathlib'", runAsManager(script));
        save(sharedWith("mathlib", LIB, PROJECT));
        assertEquals("found", runAsManager(script));
        TestUtils.setPrivateField(configuration, "scriptProcedureImportEnabled", false);
        assertEquals("Cannot find module 'shared/mathlib'", runAsManager(script));
    }

    @Test
    public void test_an_unreadable_module_fails_the_import_without_reading_as_missing() throws Exception {
        IocContainer.get(FileSystem.class).metadataFiles().writeSharedModule("broken", "not json at all");
        final var result = execute(MANAGER, PROJECT,
                "try { await import('shared/broken'); return 'found'; } catch (e) { return e.message; }");
        assertTrue(result.isError());
        assertEquals("InternalError", result.getErrorName());
        assertFalse(result.getErrorMessage().contains("Cannot find module"), result.getErrorMessage());
    }

    @Test
    public void test_a_resaved_module_is_seen_by_the_next_run() {
        assertEquals("42", runAsManager("import { double } from 'shared/mathlib'; return String(double(21));"));
        save(sharedWith("mathlib", "export function double(n) { return n * 3; }", PROJECT));
        assertEquals("63", runAsManager("import { double } from 'shared/mathlib'; return String(double(21));"));
    }

    @Test
    public void test_the_source_is_hidden_from_a_caller_without_manage() {
        final var show = "import { double } from 'shared/mathlib'; return String(double);";
        assertTrue(runAsManager(show).contains("n * 2"));
        final var hidden = run(RUNNER, PROJECT, show);
        assertFalse(hidden.contains("n * 2"), hidden);
        assertTrue(hidden.contains("[native code]"), hidden);
    }

    @Test
    public void test_trigger_bindings_resolve_shared_modules_too() {
        final var bindings = BeforeTriggerHostBindings.live(PROJECT,
                BeforeTriggerHostBindings.limitsFromConfiguration(), null);
        assertNotNull(bindings.moduleResolver().resolve("shared/mathlib", "main"));
    }

    @Test
    public void test_the_resolver_refuses_bad_names_other_projects_and_unscoped_runs() {
        final var resolver = new SharedModuleResolver(PROJECT, true);
        final var resolved = resolver.resolve("shared/mathlib", "main");
        assertNotNull(resolved);
        assertTrue(resolved.moduleId().startsWith("shared:mathlib|"));
        assertEquals("shared/mathlib", resolved.displayName());
        assertNotNull(resolved.compiled());
        assertFalse(resolved.sourceHidden());
        final var hidden = Objects
                .requireNonNull(new SharedModuleResolver(PROJECT, false).resolve("shared/mathlib", "main"));
        assertTrue(hidden.sourceHidden());
        assertNull(hidden.compiled());
        for (final var specifier : new String[]{"shared/..", "shared/", "shared/a/b", "shared/ab",
                "shared/" + "x".repeat(65), "shared/missing", "procedures/mathlib"}) {
            assertNull(resolver.resolve(specifier, "main"), specifier);
        }
        assertNull(new SharedModuleResolver(OTHER, true).resolve("shared/mathlib", "main"));
        assertNull(new SharedModuleResolver(null, true).resolve("shared/mathlib", "main"));
        final var composite = new ProjectModuleResolver(PROJECT, true);
        assertNotNull(composite.resolve("shared/mathlib", "main"));
        assertNull(composite.resolve("procedures/mathlib", "main"));
    }

    @Test
    public void test_a_host_module_cannot_claim_the_shared_prefix() {
        final var module = Mockito.mock(HostModule.class);
        Mockito.when(module.specifier()).thenReturn("shared/thing");
        final var builder = HostModuleRegistry.builder();
        assertThrows(IllegalArgumentException.class, () -> builder.register(module));
    }
}
