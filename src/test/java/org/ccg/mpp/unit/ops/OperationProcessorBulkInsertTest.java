package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.ccg.mpp.bckg_ops.TriggerExecutor;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.bckg_ops.events.TriggerEvent;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.TriggerDefinition;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.ProcedureOperationHelper;
import org.ccg.mpp.ops.SaveOperationHelper;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.RequestParser;
import org.ccg.mpp.ops.req.SaveProcedureRequest;
import org.ccg.mpp.ops.resp.BulkSaveResponse;
import org.ccg.mpp.ops.resp.FindByIdResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.TriggerTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class OperationProcessorBulkInsertTest {
    private static final String TARGET = "\"project\":\"" + TestGlobals.PROJECT + "\",\"collection\":\""
            + TestGlobals.COLL + "\"";
    private static final String EXISTS = ErrorCode.DOCUMENT_ALREADY_EXISTS.getCode();
    private static final long COLD_TRIGGER_TIMEOUT_MS = 30_000L;
    private static final long WAIT_MS = 10_000L;
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final TriggerExecutor triggerExecutor = IocContainer.get(TriggerExecutor.class);
    private final ResourceLocking locks = IocContainer.get(ResourceLocking.class);
    private final Cache cache = IocContainer.get(Cache.class);
    private final Configuration configuration = Configuration.getInstance();
    private final List<TriggerEvent> dispatched = new CopyOnWriteArrayList<>();

    @BeforeEach
    public void setUp() throws Exception {
        BeforeTriggerTestSupport.setUpAll();
        BeforeTriggerTestSupport.reset();
        TestUtils.setPrivateField(configuration, "beforeTriggerTimeoutMs", COLD_TRIGGER_TIMEOUT_MS);
        triggerExecutor.stop();
        TriggerTestSupport.consumeAllPendingRuns();
        triggerExecutor.start(dispatched::add);
        assertEquals(OperationStatus.OK, bulk(false, "{\"_id\":\"stored\",\"name\":\"first\"}").getStatus());
    }

    @AfterEach
    public void tearDown() throws Exception {
        triggerExecutor.stop();
        TriggerTestSupport.consumeAllPendingRuns();
        TriggerTestSupport.clearTriggersAndProcedures();
        BeforeTriggerTestSupport.tearDownAll();
    }

    private OperationResponse send(String json) {
        return processor.processMessage(RequestParser.parseRequest(json));
    }

    private static String message(boolean failOnUpdate, String documents) {
        return "{\"type\":\"BULK_SAVE\"," + TARGET + ",\"failOnUpdate\":" + failOnUpdate + ",\"documents\":["
                + documents + "]}";
    }

    private OperationResponse bulk(boolean failOnUpdate, String documents) {
        return send(message(failOnUpdate, documents));
    }

    private String nameOf(String id) {
        return send("{\"type\":\"FIND_BY_ID\"," + TARGET + ",\"_id\":\"" + id + "\"}") instanceof FindByIdResponse found
                ? found.getDocument().get("name").asJsonString().getValue()
                : null;
    }

    private void installAfterTrigger() throws Exception {
        assertEquals(OperationStatus.OK, ProcedureOperationHelper
                .executeSave(new SaveProcedureRequest(TestGlobals.PROJECT, "audit", "return 1;"), "alice").getStatus());
        cache.putTriggers(TestGlobals.PROJECT, TestGlobals.COLL,
                List.of(new TriggerDefinition("audit",
                        new LinkedHashSet<>(Set.of(EventType.CREATED, EventType.UPDATED)), "audit",
                        TriggerDefinition.MODE_DOCUMENT, TriggerDefinition.TIMING_AFTER, false, true, "alice", 1L, 1L,
                        1L, "alice")));
    }

    private int dispatchedCount() {
        assertTrue(triggerExecutor.drain(WAIT_MS), "the trigger queue never drained");
        triggerExecutor.start(dispatched::add);
        return dispatched.size();
    }

    @Test
    public void test_a_new_batch_is_inserted() {
        final var response = assertInstanceOf(BulkSaveResponse.class,
                bulk(true, "{\"_id\":\"b1\",\"name\":\"one\"},{\"name\":\"two\"}"));

        assertEquals(2, response.getInsertedIds().size());
        assertTrue(response.getUpdatedIds().isEmpty());
        assertEquals("one", nameOf("b1"));
        assertEquals("two", nameOf(response.getInsertedIds().getLast()));
    }

    @Test
    public void test_one_existing_id_refuses_the_whole_batch() {
        final var response = bulk(true, "{\"_id\":\"b1\",\"name\":\"one\"},{\"_id\":\"stored\",\"name\":\"second\"}");

        assertEquals(OperationStatus.ERROR, response.getStatus());
        assertEquals(EXISTS, response.getErrorCode());
        assertEquals(ErrorCode.DOCUMENT_ALREADY_EXISTS.getDefaultMessage() + ": stored", response.getMessage());
        assertNull(nameOf("b1"));
        assertEquals("first", nameOf("stored"));
    }

    @Test
    public void test_without_the_flag_the_batch_overwrites() {
        final var response = assertInstanceOf(BulkSaveResponse.class,
                bulk(false, "{\"_id\":\"stored\",\"name\":\"second\"}"));

        assertEquals(List.of("stored"), response.getUpdatedIds());
        assertEquals("second", nameOf("stored"));
    }

    @Test
    public void test_a_refused_batch_runs_no_before_trigger() throws Exception {
        BeforeTriggerTestSupport.installBeforeTrigger("veto", "veto",
                "export default (d) => { throw new Error('triggered'); };", EventType.CREATED, EventType.UPDATED);

        assertEquals(EXISTS, bulk(true, "{\"_id\":\"b1\"},{\"_id\":\"stored\"}").getErrorCode());
        final var triggered = bulk(true, "{\"_id\":\"b1\"}");
        assertTrue(triggered.getMessage().contains("triggered"), triggered.getMessage());
    }

    @Test
    public void test_a_refused_batch_fires_no_trigger() throws Exception {
        installAfterTrigger();

        assertEquals(EXISTS, bulk(true, "{\"_id\":\"b1\"},{\"_id\":\"stored\"}").getErrorCode());
        assertEquals(0, dispatchedCount());
        assertEquals(OperationStatus.OK, bulk(true, "{\"_id\":\"b1\"}").getStatus());
        assertEquals(1, dispatchedCount());
    }

    @Test
    public void test_the_same_new_id_twice_is_still_a_duplicate() {
        assertEquals(ErrorCode.DUPLICATE_ID.getCode(), bulk(true, "{\"_id\":\"b1\"},{\"_id\":\"b1\"}").getErrorCode());
        assertNull(nameOf("b1"));
    }

    @Test
    public void test_existence_is_checked_before_the_schema() {
        assertEquals(OperationStatus.OK,
                send("{\"type\":\"SAVE_SCHEMA\"," + TARGET
                        + ",\"schema\":{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"}}}}")
                        .getStatus());

        assertEquals(EXISTS, bulk(true, "{\"_id\":\"stored\",\"name\":5}").getErrorCode());
        assertEquals(ErrorCode.SCHEMA_VALIDATION_FAILED.getCode(),
                bulk(true, "{\"_id\":\"b1\",\"name\":5}").getErrorCode());
    }

    @Test
    public void test_two_concurrent_inserts_of_the_same_ids_have_one_winner() throws Exception {
        final var documents = "{\"_id\":\"b1\",\"name\":\"one\"},{\"_id\":\"b2\",\"name\":\"two\"}";
        final var first = CompletableFuture.supplyAsync(() -> bulk(true, documents));
        final var second = CompletableFuture.supplyAsync(() -> bulk(true, documents));

        final var statuses = List.of(first.get(WAIT_MS, TimeUnit.MILLISECONDS).getStatus(),
                second.get(WAIT_MS, TimeUnit.MILLISECONDS).getStatus());

        assertEquals(1, statuses.stream().filter(OperationStatus.OK::equals).count());
        assertEquals(1, statuses.stream().filter(OperationStatus.ERROR::equals).count());
    }

    @Test
    public void test_the_write_helper_ignores_the_flag_so_a_replica_can_apply_it() throws Exception {
        final var request = assertInstanceOf(BulkSaveRequest.class,
                RequestParser.parseRequest(message(true, "{\"_id\":\"stored\",\"name\":\"second\"}")));
        locks.lock(TestGlobals.PROJECT, TestGlobals.COLL);
        try {
            SaveOperationHelper.executeBulkSave(request);
        } finally {
            locks.release(TestGlobals.PROJECT, TestGlobals.COLL);
        }

        assertEquals("second", nameOf("stored"));
    }
}
