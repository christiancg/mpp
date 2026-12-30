package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.BeforeTriggerContext;
import org.ccg.mpp.ops.BeforeTriggerOutcome;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.req.CommitTransactionRequest;
import org.ccg.mpp.ops.req.DeleteSchemaRequest;
import org.ccg.mpp.ops.req.FindByIdRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.req.SaveSchemaRequest;
import org.ccg.mpp.ops.req.StartTransactionRequest;
import org.ccg.mpp.ops.req.validations.DataRequestValidator;
import org.ccg.mpp.ops.resp.FindByIdResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.utils.JsonUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class BeforeTriggerReplacementDepthTest {
    private static final int LEVELS_ABOVE_THE_NESTED_VALUE = 2;
    private static final int DEEPEST_ACCEPTED_WRAPS = Globals.MAX_REQUEST_NESTING_DEPTH - LEVELS_ABOVE_THE_NESTED_VALUE;

    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);
    private final EJson eJson = IocContainer.get(EJson.class);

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
        processor.processMessage(new DeleteSchemaRequest(TestGlobals.PROJECT, TestGlobals.COLL));
    }

    private static void installNestingTrigger(int wraps) throws Exception {
        BeforeTriggerTestSupport.installBeforeTrigger("nest", "nest",
                "export default (d) => { let o = {}; for (let i = 0; i < " + wraps
                        + "; i++) { o = { a: o }; } return { ...d, deep: o }; };",
                EventType.CREATED, EventType.UPDATED);
    }

    private static BeforeTriggerOutcome run(String id) {
        try (var triggers = BeforeTriggerContext.open(TestGlobals.PROJECT, TestGlobals.COLL, EventType.CREATED,
                BeforeTriggerTestSupport.ACTOR)) {
            return triggers.apply(BeforeTriggerTestSupport.document(id), id, OperationType.SAVE);
        }
    }

    private JsonObject find(String id) {
        final var request = new FindByIdRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.set_id(id);
        return processor.processMessage(request) instanceof FindByIdResponse found ? found.getDocument() : null;
    }

    @Test
    public void test_rejects_a_replacement_deeper_than_the_request_cap() throws Exception {
        installNestingTrigger(200);

        final var outcome = run("deep");

        assertTrue(outcome.isRejected());
        assertEquals(ErrorCode.BEFORE_TRIGGER_REJECTED.getCode(), outcome.rejection().getErrorCode());
        assertTrue(outcome.rejection().getMessage().contains(DataRequestValidator.NESTING_MESSAGE),
                outcome.rejection().getMessage());
    }

    @Test
    public void test_accepts_a_replacement_at_the_deepest_level_a_request_may_have() throws Exception {
        installNestingTrigger(DEEPEST_ACCEPTED_WRAPS);

        final var outcome = run("edge");

        assertFalse(outcome.isRejected());
        assertFalse(JsonUtils.nestingExceeds(outcome.document(), Globals.MAX_REQUEST_NESTING_DEPTH));
        assertTrue(JsonUtils.nestingExceeds(outcome.document(), Globals.MAX_REQUEST_NESTING_DEPTH - 1),
                "the accepted replacement must sit exactly at the cap, or this does not pin the boundary");
    }

    @Test
    public void test_one_level_past_the_cap_is_rejected() throws Exception {
        installNestingTrigger(DEEPEST_ACCEPTED_WRAPS + 1);

        assertTrue(run("past").isRejected());
    }

    @Test
    public void test_a_too_deep_replacement_is_refused_before_the_schema_runs() throws Exception {
        processor.processMessage(new SaveSchemaRequest(TestGlobals.PROJECT, TestGlobals.COLL,
                eJson.fromJson("{\"type\":\"object\",\"required\":[\"absent\"]}", JsonObject.class)));
        installNestingTrigger(200);

        final var message = run("schema").rejection().getMessage();

        assertTrue(message.contains(DataRequestValidator.NESTING_MESSAGE), message);
        assertFalse(message.contains("schema"), message);
    }

    @Test
    public void test_a_too_deep_replacement_is_refused_inside_a_transaction() throws Exception {
        installNestingTrigger(200);
        final var client = BeforeTriggerTestSupport.newClient();
        processor.processMessage(new StartTransactionRequest(), client);
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocument(BeforeTriggerTestSupport.document("tx-deep"));
        request.set_id("tx-deep");

        assertEquals(ErrorCode.BEFORE_TRIGGER_REJECTED.getCode(),
                processor.processMessage(request, client).getErrorCode());
        processor.processMessage(new CommitTransactionRequest(), client);
        assertNull(find("tx-deep"));
    }

    @Test
    public void test_a_too_deep_replacement_is_refused_standalone() throws Exception {
        installNestingTrigger(200);
        final var request = new SaveRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setDocument(BeforeTriggerTestSupport.document("solo-deep"));
        request.set_id("solo-deep");

        assertEquals(ErrorCode.BEFORE_TRIGGER_REJECTED.getCode(), processor.processMessage(request).getErrorCode());
        assertNull(find("solo-deep"));
    }
}
