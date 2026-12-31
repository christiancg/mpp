package org.ccg.mpp.ops;

import static org.ccg.mpp.test.TriggerTestSupport.entry;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.bckg_ops.events.TriggerEvent;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.TriggerDefinition;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.simplejs.host.ScriptResult;
import org.ccg.mpp.simplejs.host.ScriptRunMetrics;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.TriggerTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

public class RunHistoryDurationTest {
    private static final String OWNER = "durationowner";
    private static final long BOOKKEEPING_MS = 60L;
    private static final long SCRIPT_MS = 7L;
    private static final Configuration configuration = Configuration.getInstance();
    private final Cache cache = IocContainer.get(Cache.class);
    private final List<ScriptRunRecord> recorded = new ArrayList<>();

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.setPrivateField(configuration, "scriptsEnabled", true);
        TestUtils.setPrivateField(configuration, "triggerRunLogEnabled", true);
        TestUtils.setPrivateField(configuration, "triggerMaxAttempts", 3);
        TriggerTestSupport.createDefiner(OWNER);
        ProcedureOperationHelper
                .executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, "audit", "throw new Error('boom');"), OWNER);
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL,
                List.of(new TriggerDefinition("audit", new LinkedHashSet<>(Set.of(EventType.DELETED)), "audit",
                        TriggerDefinition.MODE_DOCUMENT, false, true, OWNER, 1L, 1L, 1L, OWNER)));
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static String pendingRun() {
        return TriggerRunLog.record(new TriggerRunLog.TriggerRunDescriptor(TestGlobals.PROJECT, TestGlobals.COLL,
                "audit", "audit", EventType.DELETED, false, OWNER, 0, System.currentTimeMillis(),
                List.of(entry("doc1", "captured"))));
    }

    private void captureRows(MockedStatic<ScriptRunHistory> history) {
        history.when(() -> ScriptRunHistory.record(any())).thenAnswer(call -> {
            recorded.add(call.getArgument(0));
            return null;
        });
    }

    private void dispatchWithSlowBookkeeping(int attempt) {
        final var event = new TriggerEvent(EventType.DELETED, TestGlobals.PROJECT, TestGlobals.COLL, "audit", "audit",
                false, List.of(entry("doc1", "captured")), OWNER, 0, pendingRun(), attempt);
        try (var history = mockStatic(ScriptRunHistory.class);
                var runLog = mockStatic(TriggerRunLog.class, CALLS_REAL_METHODS)) {
            captureRows(history);
            runLog.when(() -> TriggerRunLog.markAttempt(anyString(), any(), anyInt(), any(), anyLong()))
                    .thenAnswer(_ -> {
                        Thread.sleep(BOOKKEEPING_MS);
                        return null;
                    });
            TriggerDispatcher.dispatch(event);
        }
    }

    private void assertTheRowHoldsTheScriptsOwnDuration(String outcome) {
        assertEquals(1, recorded.size());
        final var row = recorded.getFirst();
        assertEquals(outcome, row.outcome());
        assertEquals(row.metrics().durationMs(), row.durationMs());
    }

    @Test
    public void test_a_retried_trigger_run_does_not_count_the_retry_bookkeeping() {
        dispatchWithSlowBookkeeping(1);
        assertTheRowHoldsTheScriptsOwnDuration(ScriptRunRecord.OUTCOME_ERROR);
    }

    @Test
    public void test_a_dead_lettered_trigger_run_does_not_count_the_bookkeeping() {
        dispatchWithSlowBookkeeping(configuration.getTriggerMaxAttempts());
        assertTheRowHoldsTheScriptsOwnDuration(ScriptRunRecord.OUTCOME_DEAD_LETTERED);
    }

    @Test
    public void test_an_entrypoint_run_records_the_duration_its_log_line_prints() {
        final var result = ScriptResult.error("Error", "boom", List.of(), false)
                .withMetrics(ScriptRunMetrics.EMPTY.withHostCounters(0L, SCRIPT_MS));
        try (var history = mockStatic(ScriptRunHistory.class)) {
            captureRows(history);
            ChainRunHistory.record(ScriptRunKind.ENTRYPOINT, TestGlobals.PROJECT, "hello", "hello", OWNER,
                    System.currentTimeMillis() - 5_000L, new ScriptOperationHelper.RunOutcome("run-1", result, 0L));
        }
        assertEquals(1, recorded.size());
        assertEquals(SCRIPT_MS, recorded.getFirst().durationMs());
    }
}
