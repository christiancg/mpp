package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Set;
import org.ccg.mpp.ejson.custom_types.JsonDateTime;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonNull;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ops.req.agg.BaseOperator;
import org.ccg.mpp.ops.req.agg.ConjunctionOperatorType;
import org.ccg.mpp.ops.req.agg.TextMatchMode;
import org.ccg.mpp.ops.req.agg.operators.ConjunctionOperator;
import org.ccg.mpp.ops.req.agg.operators.RegexFieldOperator;
import org.ccg.mpp.ops.req.agg.operators.TextFieldOperator;
import org.ccg.mpp.ops.req.agg.step.FilterAggregationStep;
import org.ccg.mpp.ops.req.agg.step.MapAggregationStep;
import org.ccg.mpp.ops.req.agg.step.map.RemoveFieldMapOperator;
import org.junit.jupiter.api.Test;

public class FilterRegexTextTest extends FilterResolutionSupport {
    private static RegexFieldOperator regex(String field, String pattern, String flags) {
        return new RegexFieldOperator(field, new JsonString(pattern), flags);
    }

    private static TextFieldOperator text(String field, String query, TextMatchMode mode) {
        return new TextFieldOperator(field, new JsonString(query), mode, false);
    }

    private void seedKinds() throws Exception {
        insert("k_string", "v", new JsonString("red shoe"));
        insert("k_array", "v", arrayOf(new JsonString("blue"), new JsonString("red shoe")));
        insert("k_split", "v", arrayOf(new JsonString("red"), new JsonString("shoe")));
        insert("k_number", "v", new JsonNumber(1));
        insert("k_bool", "v", JsonBoolean.of(true));
        insert("k_null", "v", JsonNull.INSTANCE);
        final var object = new JsonObject();
        object.add("inner", new JsonString("red shoe"));
        insert("k_object", "v", object);
        insert("k_custom", "v", new JsonDateTime("#datetime(2024-01-01T10:00)"));
        insert("k_absent", "v", null);
    }

    @Test
    public void test_strings_and_string_elements_of_arrays_match() throws Exception {
        seedKinds();

        assertEquals(Set.of("k_string", "k_array", "k_split"), matched(regex("v", "red", null)));
        assertEquals(Set.of("k_string", "k_array", "k_split"), matched(text("v", "red", null)));
    }

    @Test
    public void test_a_phrase_never_spans_two_array_elements() throws Exception {
        seedKinds();

        assertEquals(Set.of("k_string", "k_array"), matched(text("v", "red shoe", TextMatchMode.PHRASE)));
        assertEquals(Set.of("k_string", "k_array"), matched(text("v", "red shoe", TextMatchMode.ALL)));
    }

    @Test
    public void test_numbers_booleans_nulls_objects_customs_and_missing_fields_never_match() throws Exception {
        seedKinds();

        assertEquals(Set.of("k_string", "k_array", "k_split"), matched(regex("v", "", null)));
        assertEquals(Set.of("k_string", "k_array", "k_split"), matched(regex("v", "[^x]|^$", null)));
    }

    @Test
    public void test_regex_on_id_is_case_sensitive() throws Exception {
        insert("Abc", "v", new JsonString("x"));
        insert("abd", "v", new JsonString("x"));

        assertEquals(Set.of("abd"), matched(regex("_id", "^ab", null)));
        assertEquals(Set.of("Abc", "abd"), matched(regex("_id", "^ab", "i")));
        assertEquals(Set.of("Abc"), matched(text("_id", "abc", null)));
    }

    @Test
    public void test_inside_conjunctions() throws Exception {
        insert("c1", "name", new JsonString("Ann Smith"));
        insert("c2", "name", new JsonString("Bob Smith"));
        insert("c3", "name", new JsonString("Ann Jones"));
        final List<BaseOperator> legs = List.of(regex("name", "^ann", "i"), text("name", "smith", null));

        assertEquals(Set.of("c1"),
                Set.copyOf(ids(new FilterAggregationStep(conjunction(ConjunctionOperatorType.AND, legs)))));
        assertEquals(Set.of("c1", "c2", "c3"),
                Set.copyOf(ids(new FilterAggregationStep(conjunction(ConjunctionOperatorType.OR, legs)))));
        assertEquals(Set.of(),
                Set.copyOf(ids(new FilterAggregationStep(conjunction(ConjunctionOperatorType.NOR, legs)))));
    }

    @Test
    public void test_in_a_map_condition() throws Exception {
        insert("m1", "name", new JsonString("Ann"));
        insert("m2", "name", new JsonString("Bob"));
        final var map = new MapAggregationStep(List.of(new RemoveFieldMapOperator("name", regex("name", "^a", "i"))));

        final var stillNamed = rows(map).stream().filter(row -> row.has("name"))
                .map(row -> row.get("_id").asJsonString().getValue()).toList();
        assertEquals(List.of("m2"), stillNamed);
    }

    private static ConjunctionOperator conjunction(ConjunctionOperatorType type, List<BaseOperator> legs) {
        return new ConjunctionOperator(type, legs);
    }
}
