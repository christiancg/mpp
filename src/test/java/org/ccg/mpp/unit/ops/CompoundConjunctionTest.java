package org.ccg.mpp.unit.ops;

import static org.ccg.mpp.test.UniqueIndexFixture.assertAccepted;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonNull;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.OperationProcessor;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.req.AggregateRequest;
import org.ccg.mpp.ops.req.agg.BaseOperator;
import org.ccg.mpp.ops.req.agg.ConjunctionOperatorType;
import org.ccg.mpp.ops.req.agg.FieldOperatorType;
import org.ccg.mpp.ops.req.agg.operators.ConjunctionOperator;
import org.ccg.mpp.ops.req.agg.operators.FieldOperator;
import org.ccg.mpp.ops.req.agg.step.FilterAggregationStep;
import org.ccg.mpp.ops.resp.AggregateAnalyzeResponse;
import org.ccg.mpp.ops.resp.AggregateResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.test.UniqueIndexFixture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class CompoundConjunctionTest {
    private final UniqueIndexFixture fixture = new UniqueIndexFixture();
    private final OperationProcessor processor = IocContainer.get(OperationProcessor.class);

    @BeforeEach
    public void setUp() throws Exception {
        TestUtils.standardInitialSetup();
        TestUtils.createTestProjectAndCollection();
        assertAccepted(fixture.createIndex("tenant,n", false));
        assertAccepted(fixture.save("{\"_id\":\"a\",\"tenant\":\"t1\",\"n\":1,\"c\":\"red\"}"));
        assertAccepted(fixture.save("{\"_id\":\"b\",\"tenant\":\"t2\",\"n\":1,\"c\":\"red\"}"));
        assertAccepted(fixture.save("{\"_id\":\"c\",\"tenant\":\"t1\",\"n\":2,\"c\":\"blue\"}"));
        assertAccepted(fixture.save("{\"_id\":\"d\",\"tenant\":\"t1\",\"n\":null}"));
    }

    @AfterEach
    public void tearDown() throws Exception {
        TestUtils.releaseAllLocks();
        TestUtils.standardTearDown();
    }

    private static FieldOperator equalTo(String field, JsonBaseElement value) {
        return new FieldOperator(FieldOperatorType.EQUALS, field, value);
    }

    private static FieldOperator tenant(String value) {
        return equalTo("tenant", new JsonString(value));
    }

    private static FieldOperator number(double value) {
        return equalTo("n", new JsonNumber(value));
    }

    private OperationResponse run(boolean analyze, BaseOperator... legs) {
        final var request = new AggregateRequest(TestGlobals.PROJECT, TestGlobals.COLL);
        request.setAnalyze(analyze);
        request.setAggregationSteps(List
                .of(new FilterAggregationStep(new ConjunctionOperator(ConjunctionOperatorType.AND, List.of(legs)))));
        return processor.processMessage(request);
    }

    private Set<String> idsOf(BaseOperator... legs) {
        final var response = run(false, legs);
        if (response.getStatus() == OperationStatus.NOT_FOUND) {
            return Set.of();
        }
        return ((AggregateResponse) response).getResults().stream()
                .map(document -> document.get(Globals.PK_FIELD).asJsonString().getValue())
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private void assertAnswers(Set<String> expectedIds, boolean usesCompound, BaseOperator... legs) {
        assertEquals(expectedIds, idsOf(legs));
        final var analyzed = run(true, legs);
        if (analyzed instanceof AggregateAnalyzeResponse analysis) {
            assertEquals(usesCompound, analysis.getAnalyzeResult().getIndexesUsed().contains("tenant,n"));
        } else {
            assertEquals(OperationStatus.NOT_FOUND, analyzed.getStatus());
        }
    }

    @Test
    public void everyEqualityLegPresentUsesTheCompoundIndex() throws Exception {
        assertAnswers(Set.of("a"), false, tenant("T1"), number(1));
        fixture.runBackgroundMaintenance();
        assertAnswers(Set.of("a"), true, number(1), tenant("t1"));
        assertAnswers(Set.of(), true, tenant("t2"), number(2));
    }

    @Test
    public void anotherLegStillFilters() throws Exception {
        fixture.runBackgroundMaintenance();
        assertAnswers(Set.of(), true, tenant("t1"), number(1), equalTo("c", new JsonString("blue")));
        assertAnswers(Set.of("a"), true, tenant("t1"), number(1), equalTo("c", new JsonString("red")));
    }

    @Test
    public void aPendingMoveIsSeenOnBothSides() throws Exception {
        fixture.runBackgroundMaintenance();
        assertAccepted(fixture.save("{\"_id\":\"a\",\"tenant\":\"t9\",\"n\":1}"));

        assertAnswers(Set.of(), true, tenant("t1"), number(1));
        assertAnswers(Set.of("a"), true, tenant("t9"), number(1));
    }

    @Test
    public void aRangeLegOrANullLegDoesNotUseIt() throws Exception {
        fixture.runBackgroundMaintenance();
        assertAnswers(Set.of("a", "c"), false, tenant("t1"),
                new FieldOperator(FieldOperatorType.GREATER_THAN, "n", new JsonNumber(0)));
        assertAnswers(Set.of("d"), false, tenant("t1"), equalTo("n", JsonNull.INSTANCE));
    }

    @Test
    public void aCommonKeyStillNarrowsWithTheOtherLegs() throws Exception {
        assertAccepted(fixture.createIndex("c", false));
        for (var i = 0; i < 40; i++) {
            assertAccepted(fixture.save("{\"_id\":\"m" + i + "\",\"tenant\":\"many\",\"n\":5,\"c\":\"k" + i + "\"}"));
        }
        fixture.runBackgroundMaintenance();

        assertAnswers(Set.of("m7"), true, tenant("many"), number(5), equalTo("c", new JsonString("k7")));
    }
}
