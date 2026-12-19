package org.ccg.mpp.unit.ops;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.ccg.mpp.bckg_ops.PendingIndexWrites;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.req.agg.TextMatchMode;
import org.ccg.mpp.ops.req.agg.operators.FieldOperator;
import org.ccg.mpp.ops.req.agg.operators.RegexFieldOperator;
import org.ccg.mpp.ops.req.agg.operators.TextFieldOperator;
import org.ccg.mpp.ops.req.agg.step.FilterAggregationStep;
import org.ccg.mpp.test.TestGlobals;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.Test;

public class TextSearchIndexScanAgreementTest extends FilterResolutionSupport {
    private static final String NAME = "name";
    private static final List<String> NAMES = List.of("Ann", "ann", "ANNA", "aNNa", "Annie Hall", "Bob", "bob smith",
            "Café crème", "cafe creme", "concatenate", "red shoe", "Red Shoes", "shoe red", "Kelvin", "Kelvin", "ſun",
            "Sun", "Straße", "STRASSE", "", "123 Main", "x.y", "ΐ", "ΐ");

    private void seed() throws Exception {
        for (var i = 0; i < NAMES.size(); i++) {
            insert("d" + i, NAME, new JsonString(NAMES.get(i)));
        }
        insert("d_absent", NAME, null);
    }

    private static Map<String, FieldOperator> queries() {
        final var queries = new LinkedHashMap<String, FieldOperator>();
        for (final var pattern : List.of("^ann", "^Ann", "^a", "nn", "^Ann$", "e$", "^ca", "^Caf", "^kelvin", "^sun",
                "^stra", "^straße", "^x\\.", "^\\d+", "", "^", "^Annie?", "^ΐ", "^ΐ", "s(h)oe")) {
            for (final var flags : List.of("", "i")) {
                queries.put("REGEX " + pattern + " /" + flags,
                        new RegexFieldOperator(NAME, new JsonString(pattern), flags));
            }
        }
        for (final var query : List.of("red shoe", "shoe", "cafe", "CRÈME", "cat", "ann", "sho", "main 123")) {
            for (final var mode : TextMatchMode.values()) {
                for (final var prefix : List.of(false, true)) {
                    queries.put("TEXT " + query + " " + mode + " prefix " + prefix,
                            new TextFieldOperator(NAME, new JsonString(query), mode, prefix));
                }
            }
        }
        return queries;
    }

    private static List<String> idsOf(FieldOperator operator) throws Exception {
        return ids(new FilterAggregationStep(operator));
    }

    private Map<String, List<String>> scanAll() throws Exception {
        final var scanned = new LinkedHashMap<String, List<String>>();
        for (final var query : queries().entrySet()) {
            scanned.put(query.getKey(), idsOf(query.getValue()));
        }
        return scanned;
    }

    @Test
    public void test_every_regex_and_text_query_agrees_between_index_and_scan() throws Exception {
        seed();
        final var scanned = scanAll();

        indexField(NAME);

        for (final var query : queries().entrySet()) {
            assertEquals(scanned.get(query.getKey()), idsOf(query.getValue()),
                    "index and scan disagree for: " + query.getKey());
        }
        assertEquals(List.of("d0", "d1", "d2", "d3", "d4"), scanned.get("REGEX ^ann /i"),
                "the case-insensitive prefix finds every case variant");
        assertEquals(List.of("d1"), scanned.get("REGEX ^ann /"));
        assertEquals(List.of("d17"), scanned.get("REGEX ^straße /i"), "simple case folding never turns ß into ss");
    }

    @Test
    public void test_the_index_answers_regex_and_text() throws Exception {
        seed();
        indexField(NAME);

        for (final var query : queries().values()) {
            assertNotNull(
                    cache.getIdsFromIndex(TestGlobals.PROJECT, TestGlobals.COLL, NAME, query,
                            query.getValue().asJsonString().getValue()),
                    "the index declined " + query.getFieldOperatorType());
        }
    }

    @Test
    public void test_a_field_mixing_strings_and_arrays_declines_and_still_agrees() throws Exception {
        seed();
        insert("d_array", NAME, arrayOf(new JsonString("ann"), new JsonString("red shoe")));
        final var scanned = scanAll();

        indexField(NAME);

        final var operator = new RegexFieldOperator(NAME, new JsonString("^ann"), "i");
        assertNull(cache.getIdsFromIndex(TestGlobals.PROJECT, TestGlobals.COLL, NAME, operator, "^ann"));
        for (final var query : queries().entrySet()) {
            assertEquals(scanned.get(query.getKey()), idsOf(query.getValue()),
                    "index and scan disagree for: " + query.getKey());
        }
        assertFalse(scanned.get("REGEX ^ann /i").isEmpty());
    }

    @Test
    public void test_a_pending_write_is_retested_against_its_current_value() throws Exception {
        seed();
        indexField(NAME);
        final var moved = new JsonObject();
        moved.add(Globals.PK_FIELD, new JsonString("d5"));
        moved.add(NAME, new JsonString("Annabel"));
        TestUtils.cacheEntry(cache, TestGlobals.PROJECT, TestGlobals.COLL,
                DbEntry.fromJsonObject(TestGlobals.PROJECT, TestGlobals.COLL, moved));
        final var pending = IocContainer.get(PendingIndexWrites.class);
        pending.mark(TestGlobals.PROJECT, TestGlobals.COLL, List.of("d5"));
        try {
            assertEquals(Set.of("d0", "d1", "d2", "d3", "d4", "d5"),
                    Set.copyOf(idsOf(new RegexFieldOperator(NAME, new JsonString("^ann"), "i"))));
            assertEquals(List.of("d6"), idsOf(new TextFieldOperator(NAME, new JsonString("bob"), null, false)));
        } finally {
            pending.clearCollection(TestGlobals.PROJECT, TestGlobals.COLL);
        }
    }
}
