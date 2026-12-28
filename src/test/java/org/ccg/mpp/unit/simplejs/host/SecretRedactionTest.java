package org.ccg.mpp.unit.simplejs.host;

import static org.ccg.mpp.test.ResourceFixtures.save;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.ccg.mpp.bckg_ops.BackgroundTaskManager;
import org.ccg.mpp.bckg_ops.events.ScriptRunHistoryEvent;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ProcedureCallHelper;
import org.ccg.mpp.ops.ProcedureOperationHelper;
import org.ccg.mpp.ops.ScriptRunHistory;
import org.ccg.mpp.ops.ScriptRunKind;
import org.ccg.mpp.ops.ScriptRunRegistry;
import org.ccg.mpp.ops.debug.DebugTargets;
import org.ccg.mpp.ops.req.CallProcedureRequest;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.ops.resp.CallProcedureResponse;
import org.ccg.mpp.ops.resp.SaveResourceResponse;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.ConsoleCapture;
import org.ccg.mpp.simplejs.host.EnforcingProjectAccess;
import org.ccg.mpp.simplejs.host.ProjectHostBindings;
import org.ccg.mpp.simplejs.host.ScriptResult;
import org.ccg.mpp.simplejs.host.SecretRedaction;
import org.ccg.mpp.test.ResourceFixtures;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class SecretRedactionTest {
    private static final String PROJECT = TestGlobals.PROJECT;
    private static final String KEY_MASK = "[secret:stripeKey]";
    private static final Configuration configuration = Configuration.getInstance();
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final ScriptRunRegistry registry = IocContainer.get(ScriptRunRegistry.class);

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        ResourceFixtures.installKey();
    }

    @AfterAll
    static void tearDown() throws Exception {
        for (final var key : List.of(ConfigKey.SCRIPT_RUN_HISTORY_INCLUDE_LOGS, ConfigKey.SCRIPT_RUN_HISTORY_ENABLED,
                ConfigKey.SCRIPT_RUN_HISTORY_KINDS)) {
            configuration.override(key, key.defaultValue());
        }
        ResourceFixtures.clear(PROJECT);
        ResourceFixtures.restoreKey();
        IocContainer.get(Cache.class).removeProceduresForProject(PROJECT);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        ResourceFixtures.clear(PROJECT);
        assertInstanceOf(SaveResourceResponse.class, save(PROJECT, "stripeKey", "secret", "\"sk_live_12345\""));
        assertInstanceOf(SaveResourceResponse.class, save(PROJECT, "dbLogin", "secret",
                "{\"user\":\"abc\",\"password\":\"hunter22\",\"pins\":[\"98765\"]}"));
    }

    private static ScriptResult run(String script, List<String> hostLines) {
        final var access = new EnforcingProjectAccess(ResourceFixtures.ADMIN, null, PROJECT);
        final var run = registry.register(ScriptRunKind.RUN_SCRIPT, PROJECT, null, ResourceFixtures.ADMIN, null);
        try {
            return new SimpleJs().run(script, ProjectHostBindings.of(null, access, null,
                    DebugTargets.teeConsole(run, hostLines::add), ProjectHostBindings.limitsFromConfiguration(), null));
        } finally {
            registry.unregister(run.runId());
        }
    }

    @Test
    public void test_a_recorded_secret_is_masked_and_short_strings_are_left_alone() {
        final var redaction = new SecretRedaction();
        final var untouched = List.of("nothing here");
        assertTrue(redaction.isEmpty());
        assertSame(untouched, redaction.apply(untouched));

        redaction.record("absent", (JsonBaseElement) null);
        assertTrue(redaction.isEmpty());
        redaction.record("short", "abc");
        redaction.record("token", "abcd");
        redaction.record("longer", "abcdef");

        assertFalse(redaction.isEmpty());
        assertEquals("x [secret:longer] [secret:token] abc", redaction.apply("x abcdef abcd abc"));
        assertEquals(List.of("[secret:token]"), redaction.apply(List.of("abcd")));
        assertNull(redaction.apply((String) null));
        redaction.record("again", "abcd");
        assertEquals("[secret:token]", redaction.apply("abcd"));
    }

    @Test
    public void test_console_lines_are_masked_in_the_result_and_in_the_host_sink() {
        final var hostLines = Collections.synchronizedList(new ArrayList<String>());
        final var result = run("""
                import resources from 'resources';
                console.log('key=' + resources.get('stripeKey'));
                const login = resources.get('dbLogin');
                console.log(login);
                const parsed = JSON.parse(login);
                console.log('password=' + parsed.password);
                console.log(JSON.stringify(parsed));
                console.log(JSON.stringify([parsed.user, parsed.password, parsed.pins]));
                return 1;
                """, hostLines);

        assertFalse(result.isError(), result::getErrorMessage);
        final var expected = List.of("key=" + KEY_MASK, "[secret:dbLogin]", "password=[secret:dbLogin]",
                "[secret:dbLogin]", "[\"abc\",\"[secret:dbLogin]\",[\"[secret:dbLogin]\"]]");
        assertEquals(expected, result.getLogs());
        assertEquals(expected, hostLines);
    }

    @Test
    public void test_a_number_secret_is_masked_once_it_is_read_as_text() {
        assertInstanceOf(SaveResourceResponse.class, save(PROJECT, "pin", "secret", "98761234"));
        final var result = run("""
                import resources from 'resources';
                const pin = resources.get('pin');
                console.log('pin=' + pin + ' as number ' + Number(pin));
                return 1;
                """, new ArrayList<>());

        assertFalse(result.isError(), result::getErrorMessage);
        assertEquals(List.of("pin=[secret:pin] as number [secret:pin]"), result.getLogs());
    }

    @Test
    public void test_a_line_logged_before_the_secret_was_read_is_not_rewritten() {
        final var hostLines = new ArrayList<String>();
        final var result = run("""
                import resources from 'resources';
                console.log('sk_live_12345 is not a secret yet');
                resources.get('stripeKey');
                console.log('sk_live_12345 is one now');
                return 1;
                """, hostLines);

        assertEquals(List.of("sk_live_12345 is not a secret yet", KEY_MASK + " is one now"), result.getLogs());
    }

    @Test
    public void test_the_error_message_and_stack_are_masked() {
        final var result = run("""
                import resources from 'resources';
                const key = resources.get('stripeKey');
                const holder = { [key]() { throw new Error('rejected ' + key); } };
                holder[key]();
                """, new ArrayList<>());

        assertTrue(result.isError());
        assertEquals("rejected " + KEY_MASK, result.getErrorMessage());
        assertNotNull(result.getErrorStack());
        final var stack = String.join("\n", result.getErrorStack());
        assertFalse(stack.contains("sk_live_12345"), stack);
        assertTrue(stack.contains(KEY_MASK), stack);
    }

    @Test
    public void test_the_capture_masks_before_it_clips_a_line() {
        final var redaction = new SecretRedaction();
        redaction.record("stripeKey", "sk_live_12345");
        final var capture = new ConsoleCapture(10, 12, redaction);
        capture.accept("ab sk_live_12345");

        assertEquals(List.of("ab [secret:s"), capture.lines());
    }

    @Test
    public void test_the_run_history_row_carries_the_mask() throws Exception {
        configuration.override(ConfigKey.SCRIPT_RUN_HISTORY_INCLUDE_LOGS, "true");
        configuration.override(ConfigKey.SCRIPT_RUN_HISTORY_ENABLED, "true");
        configuration.override(ConfigKey.SCRIPT_RUN_HISTORY_KINDS, ConfigKey.SCRIPT_RUN_HISTORY_KINDS.defaultValue());
        ProcedureOperationHelper.executeSave(new SaveProcedureRequest(PROJECT, "leakyCall", """
                import resources from 'resources';
                console.log('using ' + resources.get('stripeKey'));
                throw new Error('declined for ' + resources.get('stripeKey'));
                """), ResourceFixtures.ADMIN);
        final var response = ProcedureCallHelper.execute(new CallProcedureRequest(PROJECT, "leakyCall", null),
                ResourceFixtures.ADMIN, null);
        final var call = assertInstanceOf(CallProcedureResponse.class, response, response.getMessage());
        assertFalse(response.getMessage().contains("sk_live_12345"), response.getMessage());

        final var row = awaitRow(call.getRunId());
        final var text = new EJson().toJson(row);
        assertFalse(text.contains("sk_live_12345"), text);
        assertEquals("declined for " + KEY_MASK, row.get("errorMessage").asJsonString().getValue(), text);
        assertEquals("using " + KEY_MASK, row.get("logs").asJsonArray().get(0).asJsonString().getValue(), text);
    }

    @SuppressWarnings("BusyWait")
    private static JsonObject awaitRow(String runId) throws Exception {
        final var deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            for (final var queued : TestUtils.queuedBackgroundEvents(IocContainer.get(BackgroundTaskManager.class))) {
                if (queued instanceof ScriptRunHistoryEvent history && runId.equals(history.getRecord().runId())) {
                    ScriptRunHistory.write(history.getRecord());
                }
            }
            final var entries = cache.getWholeCollection(PROJECT, Globals.SCRIPT_RUNS_COLLECTION_NAME);
            final var entry = entries == null ? null : entries.get(runId);
            if (entry != null) {
                return entry.getData();
            }
            Thread.sleep(20);
        }
        throw new AssertionError("no history row for " + runId);
    }
}
