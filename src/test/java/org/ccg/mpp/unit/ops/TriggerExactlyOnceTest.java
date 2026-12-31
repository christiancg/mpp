package org.ccg.mpp.unit.ops;

import static org.ccg.mpp.test.TriggerTestSupport.statusOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import org.ccg.mpp.bckg_ops.TriggerExecutor;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.bckg_ops.events.TriggerEvent;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.ProcedureDefinition;
import org.ccg.mpp.data.TriggerDefinition;
import org.ccg.mpp.data.admin.AdminCollectionEntry;
import org.ccg.mpp.data.admin.TriggerRunStatus;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.TriggerDispatcher;
import org.ccg.mpp.ops.TriggerRunLog;
import org.ccg.mpp.ops.TriggerRunRecovery;
import org.ccg.mpp.ops.req.DeleteRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.TriggerTestSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class TriggerExactlyOnceTest {
    private static final Configuration configuration = Configuration.getInstance();
    private static final String COUNTER_COLL = "counters";
    private static final String DEFINER = "trigger-owner";

    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final Cache cache = IocContainer.get(Cache.class);
    private final TriggerExecutor triggerExecutor = IocContainer.get(TriggerExecutor.class);
    private final FileSystem fs = IocContainer.get(FileSystem.class);
    private final EJson eJson = IocContainer.get(EJson.class);
    private final CopyOnWriteArrayList<TriggerEvent> captured = new CopyOnWriteArrayList<>();

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        IocContainer.get(FileSystem.class).createCollectionFile(TestGlobals.PROJECT, COUNTER_COLL);
        AdminOperationHelper.createPageCollections(TestGlobals.PROJECT, COUNTER_COLL);
        AdminOperationHelper.saveCollectionEntry(new AdminCollectionEntry(TestGlobals.PROJECT, COUNTER_COLL));
        TriggerTestSupport.createDefiner(DEFINER);
    }

    @AfterAll
    static void tearDown() throws Exception {
        IocContainer.get(TriggerExecutor.class).stop();
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.setPrivateField(configuration, "triggerRunLogEnabled", true);
        TestUtils.setPrivateField(configuration, "triggerMaxAttempts", 3);
        TestUtils.setPrivateField(configuration, "triggerRetryBackoffMs", 1000L);
        TestUtils.setPrivateField(configuration, "triggerRetryMaxBackoffMs", 60000L);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.setPrivateField(configuration, "triggerRunLogEnabled", true);
        captured.clear();
        final var clearCounter = new DeleteRequest(TestGlobals.PROJECT, COUNTER_COLL);
        clearCounter.set_id("total");
        processor.processMessage(clearCounter);
        triggerExecutor.stop();
        // Captures the queued events instead of running them, so a test can inspect the durable record while
        // the run is still pending and then drive the dispatcher itself.
        triggerExecutor.start(captured::add);
        drainPendingRuns();
    }

    private void drainPendingRuns() throws Exception {
        TriggerTestSupport.consumeAllPendingRuns();
    }

    // Both CREATED and UPDATED: a save that carries an _id is an upsert, which the write path reports as an
    // update, so a CREATED-only trigger would never fire for the saves these tests make.
    private void installTrigger(String procedureName) {
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL,
                List.of(new TriggerDefinition("audit",
                        new LinkedHashSet<>(Set.of(EventType.CREATED, EventType.UPDATED)), procedureName,
                        TriggerDefinition.MODE_DOCUMENT, false, true, DEFINER, 1L, 1L, 1L, DEFINER)));
    }

    private void installProcedure(String name, String source) throws Exception {
        final var definition = new ProcedureDefinition(name, source, 1L, null, true, 1L, 1L, DEFINER);
        fs.metadataFiles().writeProcedure(TestGlobals.PROJECT, name, eJson.toJson(definition.toJsonObject()));
        cache.putProcedure(TestGlobals.PROJECT, definition);
    }

    private static JsonObject document(String id) {
        final var object = new JsonObject();
        object.add("_id", new JsonString(id));
        object.addProperty("value", 1L);
        return object;
    }

    private void save(String id) {
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocument(document(id));
        request.set_id(id);
        processor.processMessage(request);
    }

    private TriggerEvent settleOne() {
        for (var i = 0; i < 200 && captured.isEmpty(); i++) {
            sleep(5);
        }
        return captured.isEmpty() ? null : captured.getFirst();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private long counterValue() throws Exception {
        final var entries = cache.getEntriesByIds(TestGlobals.PROJECT, COUNTER_COLL, Set.of("total"));
        if (entries.isEmpty()) {
            return 0L;
        }
        return entries.getFirst().getData().get("count").asJsonNumber().asInteger().longValue();
    }

    @Test
    public void test_a_fired_trigger_leaves_a_durable_record() {
        installTrigger("noop");
        save("d1");

        final var event = settleOne();
        assertNotNull(event, "the trigger should have been queued");
        assertNotNull(event.getTriggerRunId(), "a queued trigger should carry the id of its durable record");
        assertFalse(TriggerRunLog.recordIdsFor(event.getTriggerRunId()).isEmpty(),
                "the pending run should still be on disk while the run has not applied");
    }

    @Test
    public void test_counter_trigger_applied_once_across_crash_replay() throws Exception {
        installProcedure("increment", """
                import db from "db";
                const existing = db.findById(db.name, "counters", "total");
                const next = existing === null ? 1 : existing.count + 1;
                db.save(db.name, "counters", { _id: "total", count: next });
                """);
        installTrigger("increment");
        save("d2");

        final var event = settleOne();
        assertNotNull(event);
        final var runId = event.getTriggerRunId();
        assertNotNull(runId);

        TriggerDispatcher.dispatch(event);
        assertEquals(1L, counterValue());
        assertTrue(TriggerRunLog.recordIdsFor(runId).isEmpty(),
                "a run that applied must leave no record behind to replay");

        captured.clear();
        TriggerRunRecovery.recoverLocal(TriggerRunLog.pendingRunIds());
        sleep(50);
        assertTrue(captured.isEmpty(), "an applied run must not be re-queued at startup");
        assertEquals(1L, counterValue(), "the counter must not advance twice");
    }

    @Test
    public void test_a_run_that_never_applied_is_replayed() throws Exception {
        installProcedure("noop2", "export default 1;");
        installTrigger("noop2");
        save("d3");

        final var event = settleOne();
        assertNotNull(event);
        assertFalse(TriggerRunLog.recordIdsFor(event.getTriggerRunId()).isEmpty());

        captured.clear();
        TriggerRunRecovery.recoverLocal(TriggerRunLog.pendingRunIds());
        sleep(50);
        assertEquals(1, captured.size(), "a pending run must be re-queued at startup");
        assertEquals(event.getTriggerRunId(), captured.getFirst().getTriggerRunId());
    }

    // triggerMaxAttempts=1 the first failure is already the last, so the run is dead-lettered: its record is
    // kept as evidence for an operator but is never replayed, which is the property that matters.
    @Test
    public void test_script_error_dead_letters_the_record_without_effects() throws Exception {
        TestUtils.setPrivateField(configuration, "triggerMaxAttempts", 1);
        installProcedure("boom", """
                import db from "db";
                db.save(db.name, "counters", { _id: "total", count: 99 });
                throw new Error("nope");
                """);
        installTrigger("boom");
        save("d4");

        final var event = settleOne();
        assertNotNull(event);
        TriggerDispatcher.dispatch(event);

        assertEquals(TriggerRunStatus.DEAD_LETTERED, statusOf(event.getTriggerRunId()),
                "a failed run must be dead-lettered rather than replay forever");
        assertEquals(0L, counterValue(), "a failed run's writes must roll back");

        captured.clear();
        TriggerRunRecovery.recoverLocal(TriggerRunLog.pendingRunIds());
        sleep(50);
        assertTrue(captured.isEmpty(), "a dead-lettered run must not be replayed by startup recovery");
    }

    @Test
    public void test_script_error_retries_then_dead_letters() throws Exception {
        TestUtils.setPrivateField(configuration, "triggerMaxAttempts", 2);
        TestUtils.setPrivateField(configuration, "triggerRetryBackoffMs", 0L);
        installProcedure("boom2", """
                import db from "db";
                db.save(db.name, "counters", { _id: "total", count: 99 });
                throw new Error("nope");
                """);
        installTrigger("boom2");
        save("d4b");

        final var event = settleOne();
        assertNotNull(event);
        TriggerDispatcher.dispatch(event);

        assertFalse(TriggerRunLog.recordIdsFor(event.getTriggerRunId()).isEmpty(),
                "a run with an attempt left keeps its record so the retry can replay it");
        assertEquals(TriggerRunStatus.PENDING, statusOf(event.getTriggerRunId()));

        captured.clear();
        TriggerDispatcher.dispatch(new TriggerEvent(event.getType(), event.getProjectName(), event.getCollName(),
                event.getTriggerName(), event.getProcedureName(), event.isBatchMode(), event.getEntries(),
                event.getActingUser(), event.getDepth(), event.getTriggerRunId(), 2));

        assertEquals(TriggerRunStatus.DEAD_LETTERED, statusOf(event.getTriggerRunId()),
                "the last attempt must dead-letter rather than retry forever");
        assertEquals(0L, counterValue(), "a failed run's writes must roll back");

        captured.clear();
        TriggerRunRecovery.recoverLocal(TriggerRunLog.pendingRunIds());
        sleep(50);
        assertTrue(captured.isEmpty(), "a dead-lettered run must not be replayed by startup recovery");
    }

    @Test
    public void test_a_missing_procedure_consumes_the_record() {
        installTrigger("absent");
        save("d5");

        final var event = settleOne();
        assertNotNull(event);
        TriggerDispatcher.dispatch(event);

        assertTrue(TriggerRunLog.recordIdsFor(event.getTriggerRunId()).isEmpty());
    }

    @Test
    public void test_depth_beyond_the_max_consumes_the_record() throws Exception {
        installProcedure("noop3", "export default 1;");
        installTrigger("noop3");
        save("d6");
        final var queued = settleOne();
        assertNotNull(queued);

        final var deep = new TriggerEvent(EventType.UPDATED, TestGlobals.PROJECT, TestGlobals.COLL, "audit", "noop3",
                false, List.of(), DEFINER, configuration.getTriggerMaxDepth(), queued.getTriggerRunId());
        TriggerDispatcher.dispatch(deep);

        assertTrue(TriggerRunLog.recordIdsFor(queued.getTriggerRunId()).isEmpty());
    }

    @Test
    public void test_disabled_run_log_records_nothing() throws Exception {
        TestUtils.setPrivateField(configuration, "triggerRunLogEnabled", false);
        installTrigger("noop");
        save("d7");

        final var event = settleOne();
        assertNotNull(event);
        assertNull(event.getTriggerRunId(), "with the log off a run carries no record id");
        assertTrue(TriggerRunLog.pending().isEmpty());
    }

    @Test
    public void test_garbage_collect_keeps_this_nodes_records_past_retention() throws Exception {
        installTrigger("noop");
        save("d8");
        assertNotNull(settleOne());
        assertFalse(TriggerRunLog.pending().isEmpty());

        TriggerRunLog.garbageCollect(-1L);

        assertFalse(TriggerRunLog.pending().isEmpty(),
                "a run this node recorded is not stranded: its own recovery replays it");
    }

    @Test
    public void test_recovery_is_skipped_when_triggers_are_disabled() throws Exception {
        installTrigger("noop");
        save("d9");
        assertNotNull(settleOne());
        captured.clear();

        TestUtils.setPrivateField(configuration, "triggersEnabled", false);
        TriggerRunRecovery.recoverLocal(TriggerRunLog.pendingRunIds());
        sleep(50);

        assertTrue(captured.isEmpty());
    }
}
