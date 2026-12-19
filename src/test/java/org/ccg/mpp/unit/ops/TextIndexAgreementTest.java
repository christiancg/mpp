package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.ccg.mpp.bckg_ops.PendingIndexWrites;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.filter.StringMatcher;
import org.ccg.mpp.ops.filter.TextQuery;
import org.ccg.mpp.ops.req.agg.BaseAggregationStep;
import org.ccg.mpp.ops.req.agg.FieldOperatorType;
import org.ccg.mpp.ops.req.agg.TextMatchMode;
import org.ccg.mpp.ops.req.agg.operators.FieldOperator;
import org.ccg.mpp.ops.req.agg.operators.TextFieldOperator;
import org.ccg.mpp.ops.req.agg.step.CountAggregationStep;
import org.ccg.mpp.ops.req.agg.step.DistinctAggregationStep;
import org.ccg.mpp.ops.req.agg.step.FilterAggregationStep;
import org.ccg.mpp.ops.req.agg.step.GroupByAggregationStep;
import org.ccg.mpp.ops.req.agg.step.SortAggregationStep;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.ccg.mpp.utils.TextIndexName;
import org.junit.jupiter.api.Test;

public class TextIndexAgreementTest extends FilterResolutionSupport {
    private static final String NAME = "name";
    private static final String TEXT_INDEX = TextIndexName.of(NAME);
    private static final List<String> NAMES = List.of("Ann", "ann", "Annie Hall", "Bob", "bob smith", "Café crème",
            "cafe creme", "concatenate", "red shoe", "Red Shoes", "shoe red", "Straße", "STRASSE", "", "123 Main",
            "x.y", "the quick brown fox", "quick, quick!");

    private void seed() throws Exception {
        for (var i = 0; i < NAMES.size(); i++) {
            insert("d" + i, NAME, new JsonString(NAMES.get(i)));
        }
        insert("d_absent", NAME, null);
        insert("d_number", NAME, new JsonNumber(7));
        insert("d_array", NAME, arrayOf(new JsonString("lazy dog"), new JsonString("quick cat"), new JsonNumber(1)));
    }

    private static Map<String, FieldOperator> queries() {
        final var queries = new LinkedHashMap<String, FieldOperator>();
        for (final var query : List.of("red shoe", "shoe", "cafe", "CRÈME", "cat", "ann", "sho", "main 123", "quick",
                "quick dog", "lazy dog", "dog lazy", "fox quick", "nothing", "strasse", "straße", "q")) {
            for (final var mode : TextMatchMode.values()) {
                for (final var prefix : List.of(false, true)) {
                    queries.put("TEXT " + query + " " + mode + " prefix " + prefix,
                            new TextFieldOperator(NAME, new JsonString(query), mode, prefix));
                }
            }
        }
        return queries;
    }

    private static List<BaseAggregationStep[]> otherReads() {
        return List.of(new BaseAggregationStep[]{filter(FieldOperatorType.EQUALS, NAME, new JsonString("Ann"))},
                new BaseAggregationStep[]{filter(FieldOperatorType.GREATER_THAN, NAME, new JsonString("b"))},
                new BaseAggregationStep[]{filter(FieldOperatorType.NOT_EQUALS, NAME, new JsonString("Ann"))},
                new BaseAggregationStep[]{new SortAggregationStep(NAME, true)},
                new BaseAggregationStep[]{new GroupByAggregationStep(NAME), new CountAggregationStep()},
                new BaseAggregationStep[]{new DistinctAggregationStep(NAME)},
                new BaseAggregationStep[]{filter(FieldOperatorType.EQUALS, NAME, new JsonString("bob smith")),
                        new CountAggregationStep()});
    }

    private static Map<String, List<String>> answers() throws Exception {
        final var answered = new LinkedHashMap<String, List<String>>();
        for (final var query : queries().entrySet()) {
            answered.put(query.getKey(), ids(new FilterAggregationStep(query.getValue())));
        }
        return answered;
    }

    private static List<List<String>> otherAnswers() {
        return otherReads().stream().map(steps -> {
            try {
                return rowsJson(steps);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }).toList();
    }

    @Test
    public void test_every_text_query_agrees_between_the_text_index_and_the_scan() throws Exception {
        seed();
        final var scanned = answers();

        indexField(TEXT_INDEX);

        assertEquals(scanned, answers());
        assertEquals(List.of("d16", "d17", "d_array"), scanned.get("TEXT quick ALL prefix false"));
        assertEquals(List.of(), scanned.get("TEXT quick dog ALL prefix false"), "ALL never joins two array elements");
        assertEquals(List.of("d_array"),
                scanned.get("TEXT quick dog ANY prefix false").stream().filter("d_array"::equals).toList());
    }

    @Test
    public void test_the_text_index_answers_every_text_query() throws Exception {
        seed();
        indexField(TEXT_INDEX);

        for (final var query : queries().values()) {
            assertNotNull(cache.getIdsFromTextIndex(TestGlobals.PROJECT, TestGlobals.COLL, TEXT_INDEX,
                    (TextQuery) StringMatcher.of(query)), "the text index declined " + query);
        }
    }

    @Test
    public void test_both_indexes_on_one_field_still_agree() throws Exception {
        seed();
        final var scanned = answers();
        final var others = otherAnswers();

        indexField(NAME);
        indexField(TEXT_INDEX);

        assertEquals(scanned, answers());
        assertEquals(others, otherAnswers());
    }

    @Test
    public void test_a_text_index_alone_is_invisible_to_every_other_reader() throws Exception {
        seed();
        final var others = otherAnswers();

        indexField(TEXT_INDEX);

        assertTrue(cache.hasNoIndex(TestGlobals.PROJECT, TestGlobals.COLL, NAME));
        assertTrue(cache.hasNoIndex(TestGlobals.PROJECT, TestGlobals.COLL, TEXT_INDEX));
        assertEquals(others, otherAnswers());
    }

    @Test
    public void test_a_count_of_an_all_query_reads_the_documents() throws Exception {
        seed();
        indexField(TEXT_INDEX);

        final var acrossElements = new TextFieldOperator(NAME, new JsonString("quick dog"), TextMatchMode.ALL, false);
        assertEquals(0, countOf(new FilterAggregationStep(acrossElements)));
        final var anyWord = new TextFieldOperator(NAME, new JsonString("quick dog"), TextMatchMode.ANY, false);
        assertEquals(3, countOf(new FilterAggregationStep(anyWord)));
    }

    @Test
    public void test_a_pending_write_is_retested_against_its_current_value() throws Exception {
        seed();
        indexField(TEXT_INDEX);
        TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL, movedD3(new JsonString("quick")));
        final var pending = IocContainer.get(PendingIndexWrites.class);
        pending.mark(TestGlobals.PROJECT, TestGlobals.COLL, List.of("d3"));
        try {
            assertEquals(Set.of("d3", "d16", "d17", "d_array"), Set.copyOf(
                    ids(new FilterAggregationStep(new TextFieldOperator(NAME, new JsonString("quick"), null, false)))));
            assertEquals(List.of("d4"),
                    ids(new FilterAggregationStep(new TextFieldOperator(NAME, new JsonString("bob"), null, false))));
        } finally {
            pending.clearCollection(TestGlobals.PROJECT, TestGlobals.COLL);
        }
    }

    private static DbEntry movedD3(JsonBaseElement value) {
        final var object = new JsonObject();
        object.add(Globals.PK_FIELD, new JsonString("d3"));
        object.add(NAME, value);
        return DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, object);
    }
}
