package org.ccg.mpp.unit.ops;

import static org.ccg.mpp.test.FieldChangeRequests.compare;
import static org.ccg.mpp.test.FieldChangeRequests.increment;
import static org.ccg.mpp.test.FieldChangeRequests.saveMessage;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.util.ArrayList;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.req.FindByIdRequest;
import org.ccg.mpp.ops.req.RequestParser;
import org.ccg.mpp.ops.resp.ConditionalSaveResponse;
import org.ccg.mpp.ops.resp.FindByIdResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class SaveFieldChangeConcurrencyTest {
    private static final int WRITERS = 16;
    private static final int UPDATES_EACH = 100;
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);

    @BeforeEach
    void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
    }

    @AfterEach
    void tearDown() throws Exception {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private long updatedByAll(String members) throws Exception {
        final Callable<Long> writer = () -> {
            var updated = 0L;
            for (var i = 0; i < UPDATES_EACH; i++) {
                final var response = processor.processMessage(RequestParser.parseRequest(saveMessage(members)));
                updated += assertInstanceOf(ConditionalSaveResponse.class, response, response.getMessage())
                        .getUpdatedCount();
            }
            return updated;
        };
        final var writers = new ArrayList<Callable<Long>>();
        for (var i = 0; i < WRITERS; i++) {
            writers.add(writer);
        }
        var total = 0L;
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (final var result : executor.invokeAll(writers)) {
                total += result.get();
            }
        }
        return total;
    }

    private void seed(int stock) {
        assertEquals(OperationStatus.OK, processor
                .processMessage(
                        RequestParser.parseRequest(saveMessage("'document':{'_id':'hot','stock':" + stock + "}")))
                .getStatus());
    }

    private double stock() {
        final var request = new FindByIdRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.set_id("hot");
        return assertInstanceOf(FindByIdResponse.class, processor.processMessage(request)).getDocument().get("stock")
                .asJsonNumber().doubleValue();
    }

    @Test
    public void test_concurrent_increments_are_never_lost() throws Exception {
        seed(0);

        assertEquals(WRITERS * UPDATES_EACH, updatedByAll("'_id':'hot'," + increment("stock", 1)));

        assertEquals(WRITERS * UPDATES_EACH, stock());
    }

    @Test
    public void test_a_guarded_decrement_never_goes_below_zero() throws Exception {
        seed(250);

        assertEquals(250,
                updatedByAll("'condition':{'conjunctionType':'AND','operators':[" + compare("_id", "EQUALS", "'hot'")
                        + "," + compare("stock", "GREATER_THAN", "0") + "]}," + increment("stock", -1)));

        assertEquals(0, stock());
    }
}
