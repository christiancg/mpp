package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import org.ccg.mpp.bckg_ops.TriggerExecutor;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.bckg_ops.events.TriggerEvent;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.admin.AdminTriggerRunEntry;
import org.ccg.mpp.data.admin.TriggerRunStatus;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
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

public class TriggerRunRecoveryStagedTest {
    private static final Configuration configuration = Configuration.getInstance();
    private static final long ABSENT = AdminTriggerRunEntry.ABSENT_VERSION;
    private static final long ONE_ID_PER_CHUNK_MAX_DOCUMENT_BYTES = 2049L;

    private final TriggerExecutor triggerExecutor = IocContainer.get(TriggerExecutor.class);
    private final Cache cache = IocContainer.get(Cache.class);
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final CopyOnWriteArrayList<TriggerEvent> requeued = new CopyOnWriteArrayList<>();
    private static long defaultMaxDocumentBytes;

    @BeforeAll
    static void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        defaultMaxDocumentBytes = configuration.getMaxDocumentBytes();
    }

    @AfterAll
    static void tearDown() throws Exception {
        IocContainer.get(TriggerExecutor.class).stop();
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    @BeforeEach
    void reset() throws Exception {
        TestUtils.setPrivateField(configuration, "triggersEnabled", true);
        TestUtils.setPrivateField(configuration, "triggerRunLogEnabled", true);
        TestUtils.setPrivateField(configuration, "maxDocumentBytes", defaultMaxDocumentBytes);
        requeued.clear();
        triggerExecutor.stop();
        triggerExecutor.start(requeued::add);
        TriggerTestSupport.consumeAllPendingRuns();
    }

    private static JsonObject document(String id, String value) {
        final var object = new JsonObject();
        object.addProperty(Globals.PK_FIELD, id);
        object.addProperty("v", value);
        return object;
    }

    private void save(String id, String value) {
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocument(document(id, value));
        request.set_id(id);
        assertEquals(OperationStatus.OK, processor.processMessage(request).getStatus());
    }

    private void delete(String id) {
        final var request = new DeleteRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.set_id(id);
        assertEquals(OperationStatus.OK, processor.processMessage(request).getStatus());
    }

    private long versionOf(String id) throws Exception {
        final var primaryKeyIndex = cache.getPkIndexAndLoadIfNecessary(TestGlobals.PROJECT, TestGlobals.COLL);
        return primaryKeyIndex.get(Collections.binarySearch(primaryKeyIndex, id)).getVersion();
    }

    private static DbEntry entry(String id) {
        return DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, document(id, "captured"));
    }

    private static void stage(EventType type, boolean batchMode, List<DbEntry> entries, Map<String, Long> versions) {
        TriggerRunLog.recordStaged(new TriggerRunLog.TriggerRunDescriptor(TestGlobals.PROJECT, TestGlobals.COLL,
                "audit", "recalc", type, batchMode, "alice", 0, System.currentTimeMillis(), entries), versions);
    }

    private void recover() throws Exception {
        TriggerRunRecovery.recoverLocal(TriggerRunLog.pendingRunIds());
        Thread.sleep(100L);
    }

    private static List<String> idsOf(TriggerEvent event) {
        return event.getEntries().stream().map(DbEntry::get_id).toList();
    }

    @Test
    public void test_a_staged_save_whose_version_changed_is_confirmed_and_requeued() throws Exception {
        save("doc", "before");
        stage(EventType.UPDATED, false, List.of(entry("doc")), Map.of("doc", versionOf("doc")));
        save("doc", "after");

        recover();

        assertEquals(1, requeued.size());
        assertEquals(List.of("doc"), idsOf(requeued.getFirst()));
        final var confirmed = TriggerRunLog.pending().getFirst();
        assertEquals(TriggerRunStatus.PENDING, confirmed.getStatus());
        assertTrue(confirmed.getPriorVersions().isEmpty());
    }

    @Test
    public void test_a_staged_save_whose_version_is_unchanged_is_consumed() throws Exception {
        save("untouched", "same");
        stage(EventType.UPDATED, false, List.of(entry("untouched")), Map.of("untouched", versionOf("untouched")));

        recover();

        assertTrue(requeued.isEmpty(), "a write that never landed must not fire its trigger");
        assertTrue(TriggerRunLog.pending().isEmpty());
    }

    @Test
    public void test_a_staged_create_whose_id_is_absent_is_consumed() throws Exception {
        stage(EventType.CREATED, false, List.of(entry("ghost")), Map.of("ghost", ABSENT));

        recover();

        assertTrue(requeued.isEmpty());
        assertTrue(TriggerRunLog.pending().isEmpty());
    }

    @Test
    public void test_a_staged_delete_whose_id_is_gone_fires_deleted() throws Exception {
        save("doomed", "x");
        stage(EventType.DELETED, false, List.of(entry("doomed")), Map.of("doomed", versionOf("doomed")));
        delete("doomed");

        recover();

        assertEquals(1, requeued.size());
        assertEquals(EventType.DELETED, requeued.getFirst().getType());
        assertEquals(List.of("doomed"), idsOf(requeued.getFirst()));
    }

    @Test
    public void test_a_staged_delete_whose_id_was_recreated_still_fires_deleted() throws Exception {
        save("phoenix", "x");
        stage(EventType.DELETED, false, List.of(entry("phoenix")), Map.of("phoenix", versionOf("phoenix")));
        delete("phoenix");
        save("phoenix", "reborn");

        recover();

        assertEquals(1, requeued.size());
        assertEquals(EventType.DELETED, requeued.getFirst().getType());
    }

    @Test
    public void test_a_staged_batch_is_narrowed_to_its_landed_ids() throws Exception {
        stage(EventType.CREATED, true, List.of(entry("landed"), entry("lost")),
                Map.of("landed", ABSENT, "lost", ABSENT));
        save("landed", "x");

        recover();

        assertEquals(1, requeued.size());
        assertEquals(List.of("landed"), idsOf(requeued.getFirst()));
        assertEquals(List.of("landed"), TriggerRunLog.pending().getFirst().getIds());
    }

    private String stageOneChunkPerId(List<String> ids) throws Exception {
        final var versions = new HashMap<String, Long>();
        for (final var id : ids) {
            versions.put(id, versionOf(id));
        }
        TestUtils.setPrivateField(configuration, "maxDocumentBytes", ONE_ID_PER_CHUNK_MAX_DOCUMENT_BYTES);
        stage(EventType.UPDATED, true, ids.stream().map(TriggerRunRecoveryStagedTest::entry).toList(), versions);
        TestUtils.setPrivateField(configuration, "maxDocumentBytes", defaultMaxDocumentBytes);
        final var runId = TriggerRunLog.pending().getFirst().getTriggerRunId();
        assertEquals(ids.size(), TriggerRunLog.recordIdsFor(runId).size());
        return runId;
    }

    private static void confirmOnlyTheChunkHolding(String runId, String id) throws Exception {
        for (final var chunk : AdminOperationHelper.readTriggerRuns(TriggerRunLog.recordIdsFor(runId))) {
            if (chunk.getIds().contains(id)) {
                chunk.narrowTo(Set.of(id));
                AdminOperationHelper.saveTriggerRun(chunk);
            }
        }
    }

    private Set<String> requeuedIds() {
        return requeued.stream().flatMap(event -> idsOf(event).stream()).collect(Collectors.toSet());
    }

    @Test
    public void test_a_run_whose_first_chunk_was_confirmed_still_narrows_the_rest() throws Exception {
        save("first-landed", "before");
        save("second-lost", "before");
        final var runId = stageOneChunkPerId(List.of("first-landed", "second-lost"));
        save("first-landed", "after");
        confirmOnlyTheChunkHolding(runId, "first-landed");

        recover();

        assertEquals(Set.of("first-landed"), requeuedIds(), "a write that never landed must not fire its trigger");
    }

    @Test
    public void test_a_run_whose_later_chunk_was_confirmed_keeps_its_ids() throws Exception {
        save("early-landed", "before");
        save("late-landed", "before");
        final var runId = stageOneChunkPerId(List.of("early-landed", "late-landed"));
        save("early-landed", "after");
        save("late-landed", "after");
        confirmOnlyTheChunkHolding(runId, "late-landed");

        recover();

        assertEquals(Set.of("early-landed", "late-landed"), requeuedIds());
    }

    @Test
    public void test_a_run_with_no_landed_staged_ids_keeps_its_confirmed_chunks() throws Exception {
        save("never-landed", "before");
        save("confirmed-landed", "before");
        final var runId = stageOneChunkPerId(List.of("never-landed", "confirmed-landed"));
        save("confirmed-landed", "after");
        confirmOnlyTheChunkHolding(runId, "confirmed-landed");

        recover();

        assertEquals(Set.of("confirmed-landed"), requeuedIds());
        assertEquals(1, TriggerRunLog.recordIdsFor(runId).size(), "the unlanded staged chunk is deleted");
    }
}
