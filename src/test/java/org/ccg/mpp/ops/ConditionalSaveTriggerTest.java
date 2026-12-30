package org.ccg.mpp.ops;

import static org.ccg.mpp.test.FieldChangeRequests.increment;
import static org.ccg.mpp.test.FieldChangeRequests.request;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import org.ccg.mpp.bckg_ops.TriggerExecutor;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.bckg_ops.events.TriggerEvent;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.TriggerDefinition;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fs.RecordingForcer;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.req.agg.FieldOperatorType;
import org.ccg.mpp.ops.req.agg.operators.FieldOperator;
import org.ccg.mpp.ops.resp.ConditionalSaveResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.test.RequiresDirectorySync;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.TriggerTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class ConditionalSaveTriggerTest {
    private static final String ACTOR = "alice";
    private static final String RUNS_WAL = Globals.ADMIN_TRIGGER_RUNS_COLLECTION_NAME + Globals.WAL_FILE_EXTENSION;
    private static final long WAIT_MS = 10_000L;
    private static final long COLD_TRIGGER_TIMEOUT_MS = 30_000L;
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final Cache cache = IocContainer.get(Cache.class);
    private final TriggerExecutor triggerExecutor = IocContainer.get(TriggerExecutor.class);
    private final Configuration configuration = Configuration.getInstance();
    private final List<TriggerEvent> dispatched = new CopyOnWriteArrayList<>();

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.setPrivateField(configuration, "triggerRunLogEnabled", true);
        TestUtils.setPrivateField(configuration, "beforeTriggerTimeoutMs", COLD_TRIGGER_TIMEOUT_MS);
        triggerExecutor.stop();
        TriggerTestSupport.consumeAllPendingRuns();
        triggerExecutor.start(dispatched::add);
        final var request = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        final var documents = new ArrayList<JsonObject>();
        for (var i = 0; i < 6; i++) {
            final var document = new JsonObject();
            document.add(Globals.PK_FIELD, new JsonString("t" + i));
            document.add("n", new JsonNumber(i));
            documents.add(document);
        }
        request.setDocuments(documents);
        assertEquals(OperationStatus.OK, processor.processMessage(request).getStatus());
    }

    @AfterEach
    public void tearDown() throws Exception {
        triggerExecutor.stop();
        TriggerTestSupport.consumeAllPendingRuns();
        TriggerTestSupport.clearTriggersAndProcedures();
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.setPrivateField(configuration, "beforeTriggerTimeoutMs",
                ConfigKey.BEFORE_TRIGGER_TIMEOUT_MS.defaultValue());
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private void installUpdatedTrigger(String mode) throws Exception {
        final var procedure = ProcedureOperationHelper
                .executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, "audit", "return 1;"), ACTOR);
        assertEquals(OperationStatus.OK, procedure.getStatus(), procedure.getMessage());
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL,
                List.of(new TriggerDefinition("audit", new LinkedHashSet<>(Set.of(EventType.UPDATED)), "audit", mode,
                        TriggerDefinition.TIMING_AFTER, false, true, ACTOR, 1L, 1L, 1L, ACTOR)));
    }

    private OperationResponse saveWhereNBelow(int bound) {
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setCondition(new FieldOperator(FieldOperatorType.SMALLER_THAN, "n", new JsonNumber(bound)));
        final var patch = new JsonObject();
        patch.add("status", new JsonString("seen"));
        request.setDocument(patch);
        return processor.processMessage(request);
    }

    private List<TriggerEvent> awaitDispatches() {
        assertTrue(triggerExecutor.drain(WAIT_MS), "the trigger queue never drained");
        triggerExecutor.start(dispatched::add);
        return dispatched;
    }

    private static Set<String> idsOf(List<TriggerEvent> events) {
        final var ids = new TreeSet<String>();
        for (final var event : events) {
            event.getEntries().stream().map(DbEntry::get_id).forEach(ids::add);
        }
        return ids;
    }

    @Test
    public void test_an_updated_trigger_fires_once_per_matched_document() throws Exception {
        installUpdatedTrigger(TriggerDefinition.MODE_DOCUMENT);

        assertEquals(3L, assertInstanceOf(ConditionalSaveResponse.class, saveWhereNBelow(3)).getUpdatedCount());

        final var events = awaitDispatches();
        assertEquals(3, events.size());
        assertEquals(Set.of("t0", "t1", "t2"), idsOf(events));
        assertTrue(events.stream().allMatch(event -> event.getType() == EventType.UPDATED));
    }

    @Test
    public void test_a_batch_trigger_fires_once_for_the_whole_conditional_save() throws Exception {
        installUpdatedTrigger(TriggerDefinition.MODE_BATCH);

        assertEquals(4L, assertInstanceOf(ConditionalSaveResponse.class, saveWhereNBelow(4)).getUpdatedCount());

        final var events = awaitDispatches();
        assertEquals(1, events.size());
        assertEquals(Set.of("t0", "t1", "t2", "t3"), idsOf(events));
    }

    @Test
    @RequiresDirectorySync
    public void test_the_staged_runs_are_one_forced_record() throws Exception {
        installUpdatedTrigger(TriggerDefinition.MODE_DOCUMENT);
        final long runForces;
        try (var recorder = RecordingForcer.install(true)) {
            assertEquals(OperationStatus.OK, saveWhereNBelow(5).getStatus());
            runForces = recorder.forcedNames().stream().filter(RUNS_WAL::equals).count();
        }

        assertEquals(1L, runForces, "five document-mode runs staged in one forced trigger_runs record");
        assertEquals(5, awaitDispatches().size());
    }

    @Test
    public void test_a_conditional_save_matching_nothing_fires_nothing() throws Exception {
        installUpdatedTrigger(TriggerDefinition.MODE_DOCUMENT);

        assertEquals(0L, assertInstanceOf(ConditionalSaveResponse.class, saveWhereNBelow(0)).getUpdatedCount());

        assertEquals(List.of(), awaitDispatches());
        assertEquals(List.of(), TriggerRunLog.pending());
    }

    @Test
    public void test_a_set_by_id_fires_the_updated_trigger() throws Exception {
        installUpdatedTrigger(TriggerDefinition.MODE_DOCUMENT);

        final var response = processor.processMessage(request("'_id':'t2'," + increment("n", 40)));

        assertEquals(1L, assertInstanceOf(ConditionalSaveResponse.class, response).getUpdatedCount());
        final var events = awaitDispatches();
        assertEquals(Set.of("t2"), idsOf(events));
        assertEquals(42, cache.getWholeCollection(TestGlobals.PROJECT, TestGlobals.COLL).get("t2").getData().get("n")
                .asJsonNumber().doubleValue());
    }

    @Test
    public void test_a_before_trigger_can_change_or_reject_a_set() throws Exception {
        final var procedure = ProcedureOperationHelper.executeSave(new SaveProcedureRequest(TestGlobals.PROJECT,
                "guard", "export default (d) => { if (d.n > 10) { throw new Error('too many'); }"
                        + " return { ...d, triggered: d.n }; };"),
                ACTOR);
        assertEquals(OperationStatus.OK, procedure.getStatus(), procedure.getMessage());
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL,
                List.of(new TriggerDefinition("guard", new LinkedHashSet<>(Set.of(EventType.UPDATED)), "guard",
                        TriggerDefinition.MODE_DOCUMENT, TriggerDefinition.TIMING_BEFORE, false, true, ACTOR, 1L, 1L,
                        1L, ACTOR)));

        final var accepted = processor.processMessage(request("'_id':'t2'," + increment("n", 1)));
        assertEquals(OperationStatus.OK, accepted.getStatus(), accepted.getMessage());
        final var rejected = processor.processMessage(request("'_id':'t2'," + increment("n", 50)));

        assertEquals(ErrorCode.BEFORE_TRIGGER_REJECTED.getCode(), rejected.getErrorCode());
        assertEquals(OperationType.SAVE, rejected.getType());
        final var stored = cache.getWholeCollection(TestGlobals.PROJECT, TestGlobals.COLL).get("t2").getData();
        assertEquals(3, stored.get("n").asJsonNumber().doubleValue());
        assertEquals(3, stored.get("triggered").asJsonNumber().doubleValue());
    }
}
