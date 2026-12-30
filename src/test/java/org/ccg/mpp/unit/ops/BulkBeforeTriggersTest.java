package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

import java.util.List;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.BeforeTriggerContext;
import org.ccg.mpp.ops.BeforeTriggerHelper;
import org.ccg.mpp.ops.BulkBeforeTriggers;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.SchemaValidationHelper;
import org.ccg.mpp.ops.ScriptRunRegistry;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.test.TestGlobals;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class BulkBeforeTriggersTest {
    private final ScriptRunRegistry runRegistry = IocContainer.get(ScriptRunRegistry.class);

    @BeforeAll
    static void setUp() throws Exception {
        BeforeTriggerTestSupport.setUpAll();
    }

    @AfterAll
    static void tearDown() throws Exception {
        BeforeTriggerTestSupport.tearDownAll();
    }

    @BeforeEach
    void reset() throws Exception {
        BeforeTriggerTestSupport.reset();
    }

    @Test
    public void test_no_triggers_accepts_the_document_unchanged() {
        final var document = BeforeTriggerTestSupport.document("h1");
        try (var triggers = BulkBeforeTriggers.open(TestGlobals.PROJECT, TestGlobals.COLL,
                BeforeTriggerTestSupport.ACTOR, SchemaValidationHelper.newBudget())) {
            final var created = triggers.apply(false, document, "h1", OperationType.BULK_SAVE);
            final var updated = triggers.apply(true, document, "h1", OperationType.BULK_SAVE);
            assertFalse(created.isRejected());
            assertSame(document, created.document());
            assertSame(document, updated.document());
        }
    }

    @Test
    public void test_apply_routes_by_insert_or_update() throws Exception {
        BeforeTriggerTestSupport.installBeforeTrigger("onCreate", "oncreate",
                "export default (d) => ({ ...d, via: 'create' });", EventType.CREATED);
        BeforeTriggerTestSupport.installBeforeTrigger("onUpdate", "onupdate",
                "export default (d) => ({ ...d, via: 'update' });", EventType.UPDATED);
        try (var triggers = BulkBeforeTriggers.open(TestGlobals.PROJECT, TestGlobals.COLL,
                BeforeTriggerTestSupport.ACTOR, SchemaValidationHelper.newBudget())) {
            final var created = triggers.apply(false, BeforeTriggerTestSupport.document("h2"), "h2",
                    OperationType.BULK_SAVE);
            final var updated = triggers.apply(true, BeforeTriggerTestSupport.document("h3"), "h3",
                    OperationType.BULK_SAVE);
            assertEquals("create", created.document().get("via").asJsonString().getValue());
            assertEquals("update", updated.document().get("via").asJsonString().getValue());
        }
    }

    @Test
    public void test_bulk_save_routes_stored_ids_to_update_triggers_and_new_ids_to_create_triggers() throws Exception {
        final var seed = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        seed.set_id("stored");
        seed.setDocument(BeforeTriggerTestSupport.document("stored"));
        assertEquals(OperationStatus.OK, IocContainer.get(OperationProcessor.class).processMessage(seed).getStatus());
        BeforeTriggerTestSupport.installBeforeTrigger("onCreate", "oncreate",
                "export default (d) => ({ ...d, via: 'create' });", EventType.CREATED);
        BeforeTriggerTestSupport.installBeforeTrigger("onUpdate", "onupdate",
                "export default (d) => ({ ...d, via: 'update' });", EventType.UPDATED);
        final var bulk = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        bulk.setDocuments(List.of(BeforeTriggerTestSupport.document("fresh-a"),
                BeforeTriggerTestSupport.document("stored"), BeforeTriggerTestSupport.document("fresh-z")));
        final var locks = IocContainer.get(ResourceLocking.class);
        locks.lock(TestGlobals.PROJECT, TestGlobals.COLL);
        try {
            assertNull(BeforeTriggerHelper.beforeBulkSave(bulk, BeforeTriggerTestSupport.ACTOR));
        } finally {
            locks.release(TestGlobals.PROJECT, TestGlobals.COLL);
        }

        assertEquals(List.of("create", "update", "create"),
                bulk.getDocuments().stream().map(object -> object.get("via").asJsonString().getValue()).toList());
    }

    @Test
    public void test_close_unregisters_both_runs() throws Exception {
        BeforeTriggerTestSupport.installBeforeTrigger("both", "both", "export default (d) => d;", EventType.CREATED,
                EventType.UPDATED);
        final var before = runRegistry.size();
        final var triggers = BulkBeforeTriggers.open(TestGlobals.PROJECT, TestGlobals.COLL,
                BeforeTriggerTestSupport.ACTOR, SchemaValidationHelper.newBudget());
        assertEquals(before + 2, runRegistry.size());

        triggers.close();

        assertEquals(before, runRegistry.size());
    }

    @Test
    @SuppressWarnings("resource")
    public void test_a_failed_open_closes_the_context_it_already_opened() throws Exception {
        BeforeTriggerTestSupport.installBeforeTrigger("both", "both", "export default (d) => d;", EventType.CREATED,
                EventType.UPDATED);
        final var before = runRegistry.size();
        try (var contexts = mockStatic(BeforeTriggerContext.class, CALLS_REAL_METHODS)) {
            contexts.when(
                    () -> BeforeTriggerContext.open(anyString(), anyString(), eq(EventType.UPDATED), any(), any()))
                    .thenThrow(new IllegalStateException("unreadable triggers"));

            assertThrows(IllegalStateException.class, () -> BulkBeforeTriggers.open(TestGlobals.PROJECT,
                    TestGlobals.COLL, BeforeTriggerTestSupport.ACTOR, SchemaValidationHelper.newBudget()));
        }
        assertEquals(before, runRegistry.size());
    }
}
