package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.bckg_ops.events.TriggerEvent;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.ProcedureDefinition;
import org.ccg.mpp.data.TriggerDefinition;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ScriptRunHistory;
import org.ccg.mpp.ops.ScriptRunRecord;
import org.ccg.mpp.ops.TriggerDispatcher;
import org.ccg.mpp.ops.TriggerRunLog;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.TriggerTestSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class TriggerRunMetricsTest {
    private static final Configuration configuration = Configuration.getInstance();
    private static final String DEFINER = "metrics-owner";
    private static final String READ_AND_WRITE = """
            import db from "db";
            db.findById(db.name, "%1$s", "doc1");
            db.bulkSave(db.name, "%1$s", [{ _id: "written" }]);
            """.formatted(TestGlobals.COLL);
    private static final String READ_ONLY = """
            import db from "db";
            db.findById(db.name, "%s", "doc1");
            """.formatted(TestGlobals.COLL);
    private static final String READ_THEN_THROW = READ_ONLY + "throw new Error('stop');";

    private final Cache cache = IocContainer.get(Cache.class);
    private final FileSystem fs = IocContainer.get(FileSystem.class);
    private final EJson eJson = IocContainer.get(EJson.class);

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.setPrivateField(configuration, "triggerRunLogEnabled", true);
        TriggerTestSupport.createDefiner(DEFINER);
    }

    @AfterAll
    static void tearDown() throws Exception {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private ScriptRunRecord runOf(String procedureName, String source, boolean logged) throws Exception {
        final var procedure = new ProcedureDefinition(procedureName, source, 1L, null, true, 1L, 1L, DEFINER);
        fs.metadataFiles().writeProcedure(TestGlobals.PROJECT, procedureName, eJson.toJson(procedure.toJsonObject()));
        cache.putProcedure(TestGlobals.PROJECT, procedure);
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL,
                List.of(new TriggerDefinition("metered", new LinkedHashSet<>(Set.of(EventType.CREATED)), procedureName,
                        TriggerDefinition.MODE_DOCUMENT, false, true, DEFINER, 1L, 1L, 1L, DEFINER)));
        final var entries = List.of(TriggerTestSupport.entry("doc1"));
        final var now = System.currentTimeMillis();
        final var triggerRunId = logged
                ? TriggerRunLog.record(new TriggerRunLog.TriggerRunDescriptor(TestGlobals.PROJECT, TestGlobals.COLL,
                        "metered", procedureName, EventType.CREATED, false, DEFINER, 0, now, entries))
                : null;
        final var event = new TriggerEvent(EventType.CREATED, TestGlobals.PROJECT, TestGlobals.COLL, "metered",
                procedureName, false, entries, DEFINER, 0, triggerRunId);
        final var recorded = new ArrayList<ScriptRunRecord>();
        try (var history = mockStatic(ScriptRunHistory.class)) {
            history.when(() -> ScriptRunHistory.record(any())).thenAnswer(call -> recorded.add(call.getArgument(0)));
            TriggerDispatcher.dispatch(event);
        }
        assertEquals(1, recorded.size());
        return recorded.getFirst();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    public void test_a_trigger_run_counts_the_operations_of_its_procedure(boolean logged) throws Exception {
        final var run = runOf("read_and_write", READ_AND_WRITE, logged);

        assertEquals(ScriptRunRecord.OUTCOME_OK, run.outcome(), run.errorMessage());
        assertEquals(2L, run.metrics().dbOperations());
        assertTrue(run.metrics().instructions() > 0L);
    }

    @Test
    public void test_a_run_that_writes_nothing_does_not_count_its_rollback() throws Exception {
        assertEquals(1L, runOf("read_only", READ_ONLY, true).metrics().dbOperations());
    }

    @Test
    public void test_a_failed_run_counts_the_operations_before_the_failure() throws Exception {
        final var run = runOf("read_then_throw", READ_THEN_THROW, true);

        assertEquals("Error", run.errorName());
        assertEquals(1L, run.metrics().dbOperations());
    }

    @Test
    public void test_a_trigger_run_reports_how_long_its_procedure_took() throws Exception {
        final var run = runOf("slow", "await new Promise((resolve) => setTimeout(resolve, 40));", true);

        assertEquals(ScriptRunRecord.OUTCOME_OK, run.outcome(), run.errorMessage());
        assertTrue(run.metrics().durationMs() >= 30L, "durationMs=" + run.metrics().durationMs());
    }
}
