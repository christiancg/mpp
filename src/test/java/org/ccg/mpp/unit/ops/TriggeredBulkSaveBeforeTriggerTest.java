package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.ccg.mpp.bckg_ops.TriggerExecutor;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.TriggerDefinition;
import org.ccg.mpp.data.admin.AdminTriggerRunEntry;
import org.ccg.mpp.data.admin.TriggerRunStatus;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.fs.RecordingForcer;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.TriggerRunLog;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.test.RequiresDirectorySync;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TriggerTestSupport;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class TriggeredBulkSaveBeforeTriggerTest {
    private static final String RUNS_LOG = Globals.ADMIN_TRIGGER_RUNS_COLLECTION_NAME + Globals.WAL_FILE_EXTENSION;
    private static final String REFUSING_TRIGGER = "export default function (doc) {"
            + " if (doc._id === 'trigger-refused') { throw new Error('refused by the trigger'); } return doc; };";
    private final Cache cache = IocContainer.get(Cache.class);
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);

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
        IocContainer.get(TriggerExecutor.class).stop();
        TriggerTestSupport.consumeAllPendingRuns();
        BeforeTriggerTestSupport.installBeforeTrigger("gate", "gate", REFUSING_TRIGGER, EventType.CREATED,
                EventType.UPDATED);
        final var triggers = new ArrayList<>(cache.getTriggersFor(TestGlobals.PROJECT, TestGlobals.COLL));
        triggers.add(new TriggerDefinition("audit", new LinkedHashSet<>(Set.of(EventType.CREATED)), "recalc",
                TriggerDefinition.MODE_DOCUMENT, false, true, BeforeTriggerTestSupport.ACTOR, 1L, 1L, 1L,
                BeforeTriggerTestSupport.ACTOR));
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL, triggers);
    }

    private static BulkSaveRequest bulkOf(String... ids) {
        final var objects = new ArrayList<JsonObject>();
        for (final var id : ids) {
            objects.add(BeforeTriggerTestSupport.document(id));
        }
        final var request = new BulkSaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocuments(objects);
        return request;
    }

    private boolean stored(String id) throws Exception {
        return !cache.getEntriesByIds(TestGlobals.PROJECT, TestGlobals.COLL, Set.of(id)).isEmpty();
    }

    @Test
    public void test_a_trigger_refusing_one_document_stages_no_trigger_run_for_any() throws Exception {
        final var bulk = bulkOf("trigger-fine-a", "trigger-refused", "trigger-fine-b");

        try (var recorder = RecordingForcer.install(true)) {
            final var response = processor.processMessage(bulk);

            assertEquals(OperationStatus.ERROR, response.getStatus());
            assertEquals(ErrorCode.BEFORE_TRIGGER_REJECTED.getCode(), response.getErrorCode());
            assertTrue(recorder.forcedNames().stream().noneMatch(RUNS_LOG::equals),
                    "a refused bulk must not stage anything");
        }
        assertTrue(TriggerRunLog.pending().isEmpty());
        assertFalse(stored("trigger-fine-a") || stored("trigger-fine-b"), "the refusal covers the whole bulk");
    }

    @Test
    @RequiresDirectorySync
    public void test_a_trigger_accepting_every_document_stages_one_run_each_in_one_record() throws Exception {
        final var bulk = bulkOf("trigger-ok-a", "trigger-ok-b", "trigger-ok-c");

        try (var recorder = RecordingForcer.install(true)) {
            assertEquals(OperationStatus.OK, processor.processMessage(bulk).getStatus());

            assertEquals(1L, recorder.forcedNames().stream().filter(RUNS_LOG::equals).count());
        }
        final var records = TriggerRunLog.pending();
        assertEquals(List.of("trigger-ok-a", "trigger-ok-b", "trigger-ok-c"),
                records.stream().flatMap(record -> record.getIds().stream()).sorted().toList());
        assertTrue(records.stream().map(AdminTriggerRunEntry::getStatus).allMatch(TriggerRunStatus.STAGED::equals));
    }
}
