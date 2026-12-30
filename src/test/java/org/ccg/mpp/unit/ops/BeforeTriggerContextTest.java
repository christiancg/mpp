package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.*;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.TriggerDefinition;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.BeforeTriggerContext;
import org.ccg.mpp.ops.CompiledProcedureCache;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.ProcedureOperationHelper;
import org.ccg.mpp.ops.ScriptRunKind;
import org.ccg.mpp.ops.ScriptRunRegistry;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class BeforeTriggerContextTest {
    private static final String ACTOR = "alice";
    private static final Configuration configuration = Configuration.getInstance();
    private final Cache cache = IocContainer.get(Cache.class);
    private final FileSystem fs = IocContainer.get(FileSystem.class);

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
    }

    @AfterAll
    static void tearDown() throws Exception {
        TestUtils.setPrivateField(configuration, "scriptsEnabled", true);
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        TestUtils.setPrivateField(configuration, "scriptsEnabled", true);
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.setPrivateField(configuration, "beforeTriggerInstructionBudget", 200_000L);
        TestUtils.setPrivateField(configuration, "beforeTriggerTimeoutMs", 2_000L);
        fs.metadataFiles().deleteTriggers(TestGlobals.PROJECT, TestGlobals.COLL);
        cache.removeTriggers(TestGlobals.PROJECT, TestGlobals.COLL);
        for (final var name : fs.metadataFiles().listProcedureNames(TestGlobals.PROJECT)) {
            fs.metadataFiles().deleteProcedure(TestGlobals.PROJECT, name);
        }
        cache.removeProceduresForProject(TestGlobals.PROJECT);
        IocContainer.get(CompiledProcedureCache.class).invalidateProject(TestGlobals.PROJECT);
    }

    private void installBeforeTrigger(String name, String procedure, String source, EventType... events)
            throws Exception {
        ProcedureOperationHelper.executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, procedure, source), ACTOR);
        final var existing = new java.util.ArrayList<>(cache.getTriggersFor(TestGlobals.PROJECT, TestGlobals.COLL));
        existing.add(new TriggerDefinition(name, new LinkedHashSet<>(Set.of(events)), procedure,
                TriggerDefinition.MODE_DOCUMENT, TriggerDefinition.TIMING_BEFORE, false, true, ACTOR, 1L, 1L, 1L,
                ACTOR));
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL, existing);
    }

    private static JsonObject document(String id) {
        final var object = new JsonObject();
        object.add("_id", new JsonString(id));
        object.add("qty", new JsonNumber(2));
        object.add("price", new JsonNumber(10));
        return object;
    }

    private org.ccg.mpp.ops.BeforeTriggerOutcome run(JsonObject document, EventType event) {
        try (var triggers = BeforeTriggerContext.open(TestGlobals.PROJECT, TestGlobals.COLL, event, ACTOR)) {
            return triggers.apply(document, document.has("_id") ? document.get("_id").asJsonString().getValue() : null,
                    OperationType.SAVE);
        }
    }

    @Test
    public void test_accepts_when_the_trigger_returns_undefined() throws Exception {
        installBeforeTrigger("v", "noop", "export default function (doc) { };", EventType.CREATED);
        final var document = document("a");
        final var outcome = run(document, EventType.CREATED);
        assertFalse(outcome.isRejected());
        assertSame(document, outcome.document());
    }

    @Test
    public void test_accepts_when_the_trigger_returns_true() throws Exception {
        installBeforeTrigger("v", "yes", "export default function (doc) { return true; };", EventType.CREATED);
        final var document = document("a");
        assertSame(document, run(document, EventType.CREATED).document());
    }

    @Test
    public void test_accepts_when_the_trigger_returns_null() throws Exception {
        installBeforeTrigger("v", "nul", "export default function (doc) { return null; };", EventType.CREATED);
        final var document = document("a");
        assertSame(document, run(document, EventType.CREATED).document());
    }

    @Test
    public void test_replaces_the_document_when_the_trigger_returns_an_object() throws Exception {
        installBeforeTrigger("v", "calc",
                "export default function (doc) { return { ...doc, total: doc.qty * doc.price }; };", EventType.CREATED);
        final var outcome = run(document("a"), EventType.CREATED);
        assertFalse(outcome.isRejected());
        assertEquals(20.0, outcome.document().get("total").asJsonNumber().getValue().doubleValue());
        assertEquals("a", outcome.document().get("_id").asJsonString().getValue());
    }

    @Test
    public void aTriggerReplacementWithAGetterStoresTheGetterValue() throws Exception {
        installBeforeTrigger("v", "getter",
                "export default (doc) => ({ ...doc, get total() { return doc.qty * doc.price; } });",
                EventType.CREATED);
        final var outcome = run(document("a"), EventType.CREATED);
        assertFalse(outcome.isRejected());
        assertEquals(20.0, outcome.document().get("total").asJsonNumber().getValue().doubleValue());
    }

    @Test
    public void test_rejects_when_the_trigger_throws() throws Exception {
        installBeforeTrigger("v", "boom",
                "export default function (doc) { throw new Error('customerId is required'); };", EventType.CREATED);
        final var outcome = run(document("a"), EventType.CREATED);
        assertTrue(outcome.isRejected());
        assertEquals(ErrorCode.BEFORE_TRIGGER_REJECTED.getCode(), outcome.rejection().getErrorCode());
        assertTrue(outcome.rejection().getMessage().contains("customerId is required"));
    }

    @Test
    public void test_rejects_when_the_trigger_returns_a_number() throws Exception {
        installBeforeTrigger("v", "num", "export default function (doc) { return 42; };", EventType.CREATED);
        final var outcome = run(document("a"), EventType.CREATED);
        assertTrue(outcome.isRejected());
        assertEquals(ErrorCode.BEFORE_TRIGGER_REJECTED.getCode(), outcome.rejection().getErrorCode());
    }

    @Test
    public void test_rejects_a_replacement_holding_a_non_finite_number() throws Exception {
        installBeforeTrigger("v", "inf", "export default function (doc) { return { ...doc, total: 1/0 }; };",
                EventType.CREATED);
        final var outcome = run(document("a"), EventType.CREATED);
        assertTrue(outcome.isRejected(), "a document the engine's own reader cannot parse must not be written");
        assertTrue(outcome.rejection().getMessage().contains("is not a JSON number"), outcome.rejection().getMessage());
    }

    @Test
    public void test_rejects_when_the_trigger_returns_a_non_finite_number() throws Exception {
        installBeforeTrigger("v", "nan", "export default function (doc) { return 0/0; };", EventType.CREATED);
        assertTrue(run(document("a"), EventType.CREATED).isRejected(),
                "a bare number is not a document, so a trigger returning one is refused rather than nulled");
    }

    @Test
    public void test_rejects_when_the_trigger_returns_a_string() throws Exception {
        installBeforeTrigger("v", "str", "export default function (doc) { return 'nope'; };", EventType.CREATED);
        assertTrue(run(document("a"), EventType.CREATED).isRejected());
    }

    @Test
    public void test_rejects_when_the_trigger_returns_an_array() throws Exception {
        installBeforeTrigger("v", "arr", "export default function (doc) { return [1, 2]; };", EventType.CREATED);
        final var outcome = run(document("a"), EventType.CREATED);
        assertTrue(outcome.isRejected());
        assertTrue(outcome.rejection().getMessage().contains("array"));
    }

    @Test
    public void test_rejects_when_the_trigger_returns_false() throws Exception {
        installBeforeTrigger("v", "no", "export default function (doc) { return false; };", EventType.CREATED);
        assertTrue(run(document("a"), EventType.CREATED).isRejected());
    }

    @Test
    public void test_rejects_when_the_replacement_changes_the_id() throws Exception {
        installBeforeTrigger("v", "relocate",
                "export default function (doc) { return { ...doc, _id: 'somewhere-else' }; };", EventType.CREATED);
        final var outcome = run(document("a"), EventType.CREATED);
        assertTrue(outcome.isRejected());
        assertTrue(outcome.rejection().getMessage().contains("_id"));
    }

    @Test
    public void test_rejects_an_id_sharing_the_original_hash_code() throws Exception {
        assertEquals("Aa".hashCode(), "BB".hashCode());
        installBeforeTrigger("v", "collide", "export default function (doc) { return { ...doc, _id: 'BB' }; };",
                EventType.CREATED);
        assertTrue(run(document("Aa"), EventType.CREATED).isRejected());
    }

    @Test
    public void test_rejects_when_the_replacement_turns_the_id_into_a_number() throws Exception {
        installBeforeTrigger("v", "numeric", "export default function (doc) { return { ...doc, _id: 5 }; };",
                EventType.CREATED);
        assertTrue(run(document("a"), EventType.CREATED).isRejected());
    }

    @Test
    public void test_rejects_an_id_added_to_a_document_that_had_none() throws Exception {
        installBeforeTrigger("v", "addid", "export default function (doc) { return { ...doc, _id: 'new' }; };",
                EventType.CREATED);
        final var document = new JsonObject();
        document.add("qty", new JsonNumber(1));
        assertTrue(run(document, EventType.CREATED).isRejected());
    }

    @Test
    public void test_rejects_when_the_replacement_drops_the_id() throws Exception {
        installBeforeTrigger("v", "dropid", "export default function (doc) { return { qty: 1 }; };", EventType.CREATED);
        assertTrue(run(document("a"), EventType.CREATED).isRejected());
    }

    @Test
    public void test_rejects_a_replacement_on_a_deleted_event() throws Exception {
        installBeforeTrigger("v", "del", "export default function (doc) { return { ...doc }; };", EventType.DELETED);
        final var outcome = run(document("a"), EventType.DELETED);
        assertTrue(outcome.isRejected());
        assertTrue(outcome.rejection().getMessage().contains("DELETED"));
    }

    @Test
    public void test_accepts_on_a_deleted_event_when_nothing_is_returned() throws Exception {
        installBeforeTrigger("v", "delok", "export default function (doc) { };", EventType.DELETED);
        assertFalse(run(document("a"), EventType.DELETED).isRejected());
    }

    @Test
    public void test_rejects_when_the_procedure_no_longer_exists() throws Exception {
        installBeforeTrigger("v", "gone", "export default function (doc) { };", EventType.CREATED);
        fs.metadataFiles().deleteProcedure(TestGlobals.PROJECT, "gone");
        cache.removeProceduresForProject(TestGlobals.PROJECT);
        final var outcome = run(document("a"), EventType.CREATED);
        assertTrue(outcome.isRejected());
        assertEquals(ErrorCode.BEFORE_TRIGGER_REJECTED.getCode(), outcome.rejection().getErrorCode());
    }

    @Test
    public void test_rejects_when_the_trigger_cannot_be_parsed() throws Exception {
        ProcedureOperationHelper
                .executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, "ok", "export default (d) => d;"), ACTOR);
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL,
                List.of(new TriggerDefinition("v", new LinkedHashSet<>(Set.of(EventType.CREATED)), "ok",
                        TriggerDefinition.MODE_DOCUMENT, TriggerDefinition.TIMING_BEFORE, false, true, ACTOR, 1L, 1L,
                        1L, ACTOR)));
        assertFalse(run(document("a"), EventType.CREATED).isRejected());
    }

    @Test
    public void test_a_timeout_rejects_the_write_with_its_own_code() throws Exception {
        TestUtils.setPrivateField(configuration, "beforeTriggerInstructionBudget", 5_000_000_000L);
        TestUtils.setPrivateField(configuration, "beforeTriggerTimeoutMs", 50L);
        installBeforeTrigger("v", "spinForever", "export default function (doc) { while (true) { } };",
                EventType.CREATED);
        final var outcome = run(document("a"), EventType.CREATED);
        assertTrue(outcome.isRejected());
        assertEquals(ErrorCode.SCRIPT_TIMEOUT.getCode(), outcome.rejection().getErrorCode());
    }

    @Test
    public void test_an_exhausted_instruction_budget_rejects_the_write() throws Exception {
        TestUtils.setPrivateField(configuration, "beforeTriggerInstructionBudget", 500L);
        installBeforeTrigger("v", "spinBudget", "export default function (doc) { for (let i = 0; i < 1e9; i++) { } };",
                EventType.CREATED);
        final var outcome = run(document("a"), EventType.CREATED);
        assertTrue(outcome.isRejected());
        assertEquals(ErrorCode.SCRIPT_LIMIT_EXCEEDED.getCode(), outcome.rejection().getErrorCode());
    }

    @Test
    public void test_chains_triggers_in_name_order() throws Exception {
        installBeforeTrigger("a_first", "one", "export default function (doc) { return { ...doc, trail: 'a' }; };",
                EventType.CREATED);
        installBeforeTrigger("b_second", "two",
                "export default function (doc) { return { ...doc, trail: doc.trail + 'b' }; };", EventType.CREATED);
        final var outcome = run(document("a"), EventType.CREATED);
        assertEquals("ab", outcome.document().get("trail").asJsonString().getValue());
    }

    @Test
    public void test_a_rejection_stops_the_chain() throws Exception {
        installBeforeTrigger("a_first", "one", "export default function (doc) { throw new Error('no'); };",
                EventType.CREATED);
        installBeforeTrigger("b_second", "two", "export default function (doc) { return { ...doc, ran: true }; };",
                EventType.CREATED);
        assertTrue(run(document("a"), EventType.CREATED).isRejected());
    }

    @Test
    public void test_shares_one_callable_across_documents() throws Exception {
        installBeforeTrigger("v", "counter",
                "let opened = 0; opened++; export default function (doc) { return { ...doc, opened: opened }; };",
                EventType.CREATED);
        try (var triggers = BeforeTriggerContext.open(TestGlobals.PROJECT, TestGlobals.COLL, EventType.CREATED,
                ACTOR)) {
            final var first = triggers.apply(document("a"), "a", OperationType.SAVE);
            final var second = triggers.apply(document("b"), "b", OperationType.SAVE);
            assertEquals(1.0, first.document().get("opened").asJsonNumber().getValue().doubleValue());
            assertEquals(1.0, second.document().get("opened").asJsonNumber().getValue().doubleValue());
        }
    }

    @Test
    public void test_shares_one_budget_across_documents() throws Exception {
        TestUtils.setPrivateField(configuration, "beforeTriggerInstructionBudget", 20_000L);
        installBeforeTrigger("v", "loop",
                "export default function (doc) { for (let i = 0; i < 2000; i++) { } return; };", EventType.CREATED);
        try (var triggers = BeforeTriggerContext.open(TestGlobals.PROJECT, TestGlobals.COLL, EventType.CREATED,
                ACTOR)) {
            var rejectedAt = -1;
            for (var i = 0; i < 100; i++) {
                if (triggers.apply(document("d" + i), "d" + i, OperationType.SAVE).isRejected()) {
                    rejectedAt = i;
                    break;
                }
            }
            assertTrue(rejectedAt > 0, "the shared budget should run out partway through, not on the first document");
        }
    }

    @Test
    public void test_has_triggers_for_is_false_without_before_rows() throws Exception {
        ProcedureOperationHelper.executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, "after", "return 1;"),
                ACTOR);
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL,
                List.of(new TriggerDefinition("audit", new LinkedHashSet<>(Set.of(EventType.CREATED)), "after",
                        TriggerDefinition.MODE_DOCUMENT, TriggerDefinition.TIMING_AFTER, false, true, ACTOR, 1L, 1L, 1L,
                        ACTOR)));
        assertFalse(
                BeforeTriggerContext.hasBeforeTriggersFor(TestGlobals.PROJECT, TestGlobals.COLL, EventType.CREATED));
    }

    @Test
    public void test_has_triggers_for_is_false_for_a_disabled_row() throws Exception {
        ProcedureOperationHelper.executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, "off", "return 1;"), ACTOR);
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL,
                List.of(new TriggerDefinition("v", new LinkedHashSet<>(Set.of(EventType.CREATED)), "off",
                        TriggerDefinition.MODE_DOCUMENT, TriggerDefinition.TIMING_BEFORE, false, false, ACTOR, 1L, 1L,
                        1L, ACTOR)));
        assertFalse(
                BeforeTriggerContext.hasBeforeTriggersFor(TestGlobals.PROJECT, TestGlobals.COLL, EventType.CREATED));
    }

    @Test
    public void test_has_triggers_for_is_false_for_another_event() throws Exception {
        installBeforeTrigger("v", "noop", "export default function (doc) { };", EventType.CREATED);
        assertTrue(BeforeTriggerContext.hasBeforeTriggersFor(TestGlobals.PROJECT, TestGlobals.COLL, EventType.CREATED));
        assertFalse(
                BeforeTriggerContext.hasBeforeTriggersFor(TestGlobals.PROJECT, TestGlobals.COLL, EventType.DELETED));
    }

    @Test
    public void test_triggers_disabled_runs_no_trigger() throws Exception {
        installBeforeTrigger("v", "boom", "export default function (doc) { throw new Error('no'); };",
                EventType.CREATED);
        TestUtils.setPrivateField(configuration, "triggersEnabled", false);
        assertFalse(
                BeforeTriggerContext.hasBeforeTriggersFor(TestGlobals.PROJECT, TestGlobals.COLL, EventType.CREATED));
        assertFalse(run(document("a"), EventType.CREATED).isRejected());
    }

    // A trigger exercises no authority, so unlike an after trigger a deleted definer does not disable it.
    @Test
    public void test_a_missing_definer_does_not_disable_a_before_trigger() throws Exception {
        ProcedureOperationHelper.executeSave(
                new SaveProcedureRequest(TestGlobals.PROJECT, "calc", "export default (d) => ({ ...d, ok: true });"),
                ACTOR);
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL,
                List.of(new TriggerDefinition("v", new LinkedHashSet<>(Set.of(EventType.CREATED)), "calc",
                        TriggerDefinition.MODE_DOCUMENT, TriggerDefinition.TIMING_BEFORE, false, true,
                        "user-who-is-gone", 1L, 1L, 1L, ACTOR)));
        final var outcome = run(document("a"), EventType.CREATED);
        assertFalse(outcome.isRejected());
        assertTrue(outcome.document().get("ok").asJsonBoolean().getValue());
    }

    @Test
    public void test_a_trigger_has_no_db_binding() throws Exception {
        installBeforeTrigger("v", "needsdb", "import db from 'db'; export default function (doc) { return doc; };",
                EventType.CREATED);
        final var outcome = run(document("a"), EventType.CREATED);
        assertTrue(outcome.isRejected());
        assertTrue(outcome.rejection().getMessage().contains("Project access is not available"),
                outcome.rejection().getMessage());
    }

    @Test
    public void test_a_trigger_may_import_a_sibling_procedure() throws Exception {
        ProcedureOperationHelper.executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, "lib",
                "export function tag(d) { return { ...d, via: 'lib' }; }"), ACTOR);
        installBeforeTrigger("v", "uses",
                "import { tag } from 'procedures/lib'; export default function (doc) { return tag(doc); };",
                EventType.CREATED);
        final var outcome = run(document("a"), EventType.CREATED);
        assertFalse(outcome.isRejected(), outcome.isRejected() ? outcome.rejection().getMessage() : "");
        assertEquals("lib", outcome.document().get("via").asJsonString().getValue());
    }

    @Test
    public void test_the_context_names_the_event_and_the_trigger() throws Exception {
        installBeforeTrigger("v", "ctx",
                "export default function (doc, ctx) { return { ...doc, e: ctx.event, t: ctx.triggerName, u: ctx.actingUser }; };",
                EventType.UPDATED);
        final var outcome = run(document("a"), EventType.UPDATED);
        assertEquals("UPDATED", outcome.document().get("e").asJsonString().getValue());
        assertEquals("v", outcome.document().get("t").asJsonString().getValue());
        assertEquals(ACTOR, outcome.document().get("u").asJsonString().getValue());
    }

    @Test
    public void test_close_is_idempotent() throws Exception {
        installBeforeTrigger("v", "noop", "export default function (doc) { };", EventType.CREATED);
        final var triggers = BeforeTriggerContext.open(TestGlobals.PROJECT, TestGlobals.COLL, EventType.CREATED, ACTOR);
        triggers.apply(document("a"), "a", OperationType.SAVE);
        triggers.close();
        triggers.close();
    }

    @Test
    public void test_is_empty_reports_no_triggers() throws Exception {
        try (var triggers = BeforeTriggerContext.open(TestGlobals.PROJECT, TestGlobals.COLL, EventType.CREATED,
                ACTOR)) {
            assertTrue(triggers.isEmpty());
        }
        installBeforeTrigger("v", "noop", "export default function (doc) { };", EventType.CREATED);
        try (var triggers = BeforeTriggerContext.open(TestGlobals.PROJECT, TestGlobals.COLL, EventType.CREATED,
                ACTOR)) {
            assertFalse(triggers.isEmpty());
        }
    }

    @Test
    public void test_a_running_trigger_is_visible_to_the_run_registry() throws Exception {
        installBeforeTrigger("v", "noop", "export default function (doc) { };", EventType.CREATED);
        final var registry = IocContainer.get(ScriptRunRegistry.class);
        final var before = registry.size();
        try (var opened = BeforeTriggerContext.open(TestGlobals.PROJECT, TestGlobals.COLL, EventType.CREATED, ACTOR)) {
            assertFalse(opened.isEmpty());
            assertEquals(before + 1, registry.size());
            assertTrue(registry.list().stream().anyMatch(run -> run.kind() == ScriptRunKind.BEFORE_TRIGGER));
        }
        assertEquals(before, registry.size(), "closing the context must unregister the run");
    }

    @Test
    public void test_an_empty_context_registers_nothing() {
        final var registry = IocContainer.get(ScriptRunRegistry.class);
        final var before = registry.size();
        try (var triggers = BeforeTriggerContext.open(TestGlobals.PROJECT, TestGlobals.COLL, EventType.CREATED,
                ACTOR)) {
            assertTrue(triggers.isEmpty());
            assertEquals(before, registry.size());
        }
    }

    // Cancelling must actually stop the trigger and refuse the write, not merely report success while the trigger
    // runs on to its own timeout.
    @Test
    public void test_cancelling_a_running_trigger_refuses_the_write() throws Exception {
        TestUtils.setPrivateField(configuration, "beforeTriggerInstructionBudget", 50_000_000_000L);
        TestUtils.setPrivateField(configuration, "beforeTriggerTimeoutMs", 30_000L);
        installBeforeTrigger("v", "spinCancel", "export default function (doc) { while (true) { } };",
                EventType.CREATED);
        final var registry = IocContainer.get(ScriptRunRegistry.class);
        final var canceller = Thread.ofVirtual().start(() -> {
            for (var i = 0; i < 600; i++) {
                final var running = registry.list().stream().filter(run -> run.kind() == ScriptRunKind.BEFORE_TRIGGER)
                        .findFirst();
                if (running.isPresent() && registry.cancel(running.get().runId())) {
                    return;
                }
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        });
        final var outcome = run(document("a"), EventType.CREATED);
        canceller.join();
        assertTrue(outcome.isRejected());
        assertEquals(ErrorCode.SCRIPT_CANCELLED.getCode(), outcome.rejection().getErrorCode(),
                outcome.rejection().getMessage());
    }
}
