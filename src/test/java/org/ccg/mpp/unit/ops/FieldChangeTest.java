package org.ccg.mpp.unit.ops;

import static org.ccg.mpp.test.FieldChangeRequests.document;
import static org.ccg.mpp.test.FieldChangeRequests.request;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.AggregateLimitException;
import org.ccg.mpp.ops.DocumentChange;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.PipelineContext;
import org.ccg.mpp.ops.UpdateRefusedException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

public class FieldChangeTest {
    private static final String STORED = "{'_id':'p','n':10,'m':4,'neg':-3,'text':'hi','flag':true,'none':null,"
            + "'list':[1,2,3],'deep':{'n':5,'keep':'k'},'big':'9007199254740993'}";

    private static JsonObject applied(String stored, String changes) {
        final var original = document(stored);
        try (var context = PipelineContext.fromConfiguration(null)) {
            final var changed = DocumentChange.of(request("'_id':'p'," + changes)).apply(original, context);
            assertEquals(document(stored), original, "the stored document must never change");
            assertNotSame(original, changed);
            return changed;
        }
    }

    private static JsonObject set(String entries) {
        return applied(STORED, "'set':[" + entries + "]");
    }

    private static String entry(String field, String operator) {
        return "{'fieldName':'" + field + "','operator':" + operator + "}";
    }

    private static double computed(String operator) {
        return set(entry("out", operator)).get("out").asJsonNumber().doubleValue();
    }

    private static String refusal(String changes) {
        return assertThrows(UpdateRefusedException.class, () -> applied(STORED, changes)).getMessage();
    }

    private static String refusedOperator(String operator) {
        return refusal("'set':[" + entry("out", operator) + "]");
    }

    @Test
    public void test_literals_are_added_and_replaced() {
        final var changed = set("{'fieldName':'n','value':1},{'fieldName':'new','value':{'a':[1]}},"
                + "{'fieldName':'text','value':null}");

        assertEquals(document("{'_id':'p','n':1,'m':4,'neg':-3,'text':null,'flag':true,'none':null,'list':[1,2,3],"
                + "'deep':{'n':5,'keep':'k'},'big':'9007199254740993','new':{'a':[1]}}"), changed);
    }

    @Test
    public void test_nested_paths_keep_their_siblings_and_create_their_parents() {
        final var changed = set("{'fieldName':'deep.n','value':6},{'fieldName':'x.y.z','value':1},"
                + "{'fieldName':'none.a','value':2}");

        assertEquals(document("{'n':6,'keep':'k'}"), changed.get("deep"));
        assertEquals(document("{'y':{'z':1}}"), changed.get("x"));
        assertEquals(document("{'a':2}"), changed.get("none"));
    }

    @Test
    public void test_unset_removes_fields_and_ignores_missing_ones() {
        final var changed = applied("{'_id':'p','a':1,'b':{'c':1},'d':2}", "'unset':['a','b.c','missing','d.e','x.y']");

        assertEquals(document("{'_id':'p','b':{},'d':2}"), changed);
    }

    @Test
    public void test_every_expression_reads_the_document_as_it_was() {
        final var changed = applied("{'_id':'p','a':1,'b':2}",
                "'set':[{'fieldName':'a','fromField':'b'}," + "{'fieldName':'b','fromField':'a'},"
                        + entry("sum", "{'type':'SUM','operands':['a','b','c']}") + "],'unset':['c']");

        assertEquals(document("{'_id':'p','a':2,'b':1,'sum':3}"), changed);
    }

    @Test
    public void test_a_copied_object_is_detached_from_the_stored_one() {
        final var stored = document(STORED);
        try (var context = PipelineContext.fromConfiguration(null)) {
            final var changed = DocumentChange.of(request("'_id':'p','set':[{'fieldName':'copy','fromField':'deep'}]"))
                    .apply(stored, context);

            assertEquals(stored.get("deep"), changed.get("copy"));
            assertNotSame(stored.get("deep"), changed.get("copy"));
            assertNotSame(stored.get("deep"), changed.get("deep"));
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            SUM      | ['n','m',1]      | 15
            SUBS     | ['n','m',1]      | 5
            MULTIPLY | ['n','m']        | 40
            DIVIDE   | ['n','m']        | 2.5
            POW      | ['m',2]          | 16
            ROOT     | ['m',2]          | 2
            MAX      | ['n','m',7]      | 10
            MIN      | ['n','m',7]      | 4
            AVG      | ['n','m']        | 7
            SUM      | ['missing',2]    | 2
            SUBS     | ['missing',2]    | -2
            SUBS     | [5,'missing']    | 5
            MULTIPLY | ['missing',2]    | 0
            SUM      | ['deep.n','x.y'] | 5
            SUM      | ['text.a',1]     | 1
            MIN      | ['missing',9]    | 9
            MAX      | ['missing',-9]   | -9
            AVG      | ['missing',4,6]  | 5
            """)
    public void test_arithmetic(String type, String operands, double expected) {
        assertEquals(expected, computed("{'type':'" + type + "','operands':" + operands + "}"));
    }

    @Test
    public void test_decimal_sums_are_plain_doubles() {
        assertEquals(0.1 + 0.2, computed("{'type':'SUM','operands':[0.1,0.2]}"));
    }

    @Test
    public void test_abs_size_concat_and_cast() {
        assertEquals(3, computed("{'type':'ABS','operand':'neg'}"));
        assertEquals(0, computed("{'type':'ABS','operand':'missing'}"));
        assertEquals(3, computed("{'type':'SIZE','operand':'list'}"));
        assertEquals("hi!",
                set(entry("out", "{'type':'CONCAT','operands':['text','-!']}")).get("out").asJsonString().getValue());
        assertEquals("10", set(entry("out", "{'type':'CAST','fieldName':'n','toType':'STRING'}")).get("out")
                .asJsonString().getValue());
        assertTrue(set(entry("out", "{'type':'SIZE','operand':'n'}")).get("out").isJsonNull());
    }

    @Test
    public void test_a_script_computes_from_the_document_and_cannot_change_it() {
        final var changed = set(entry("out",
                "{'type':'SCRIPT','script':'export default d => { d.m = 99; d.deep.n = 99; return d.n * 2; }'}"));

        assertEquals(20, changed.get("out").asJsonNumber().doubleValue());
        assertEquals(4, changed.get("m").asJsonNumber().doubleValue());
        assertEquals(document("{'n':5,'keep':'k'}"), changed.get("deep"));
    }

    @Test
    public void test_a_script_answering_undefined_leaves_the_field_alone() {
        final var nothing = "{'type':'SCRIPT','script':'export default d => undefined'}";

        assertEquals(document(STORED), set(entry("n", nothing) + "," + entry("out", nothing)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"text", "flag", "none", "list", "deep", "big"})
    public void test_a_value_that_is_not_a_number_is_refused(String field) {
        for (final var type : new String[]{"SUM", "MIN", "AVG"}) {
            assertEquals("p, can't set out: " + field + " is not a number",
                    refusedOperator("{'type':'" + type + "','operands':['" + field + "',1]}"));
        }
        assertEquals("p, can't set out: " + field + " is not a number",
                refusedOperator("{'type':'ABS','operand':'" + field + "'}"));
    }

    @Test
    public void test_results_that_are_not_finite_are_refused() {
        assertEquals("p, can't set out: the result of DIVIDE is not a finite number",
                refusedOperator("{'type':'DIVIDE','operands':['n','missing']}"));
        assertEquals("p, can't set out: the result of MULTIPLY is not a finite number",
                refusedOperator("{'type':'MULTIPLY','operands':[1e308,'n']}"));
        assertEquals("p, can't set out: the result of AVG is not a finite number",
                refusedOperator("{'type':'AVG','operands':[1e308,1e308]}"));
        assertEquals("p, can't set out: the result of ROOT is not a finite number",
                refusedOperator("{'type':'ROOT','operands':['neg',2]}"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"MIN", "MAX", "AVG"})
    public void test_an_extreme_of_nothing_is_refused(String type) {
        assertEquals("p, can't set out: no operand of " + type + " has a value",
                refusedOperator("{'type':'" + type + "','operands':['missing','x.y']}"));
    }

    @Test
    public void test_copying_a_missing_field_is_refused_and_a_null_one_is_copied() {
        assertEquals("p, can't set out: the document has no field missing",
                refusal("'set':[{'fieldName':'out','fromField':'missing'}]"));
        assertTrue(set("{'fieldName':'out','fromField':'none'}").get("out").isJsonNull());
    }

    @ParameterizedTest
    @CsvSource({"n.a,n", "text.a,text", "list.0,list", "deep.n.a.b,deep.n", "flag.x,flag"})
    public void test_setting_under_a_value_that_is_not_an_object_is_refused(String target, String parent) {
        assertEquals("p, can't set " + target + ": " + parent + " is not an object",
                refusal("'set':[{'fieldName':'" + target + "','value':1}]"));
    }

    @Test
    public void test_a_result_nested_past_the_limit_is_refused() {
        final var path = String.join(".", Collections.nCopies(Globals.MAX_REQUEST_NESTING_DEPTH, "s"));

        assertEquals("p, the result nests deeper than " + Globals.MAX_REQUEST_NESTING_DEPTH + " levels",
                refusal("'set':[{'fieldName':'" + path + "','fromField':'deep'}]"));
    }

    @Test
    public void test_a_text_result_past_max_document_size_stops_early() {
        final var stored = "{'_id':'p','t':'" + "x".repeat(1 << 20) + "'}";
        final var operands = String.join(",", Collections.nCopies(64, "'t'"));

        final var limit = assertThrows(AggregateLimitException.class, () -> applied(stored,
                "'set':[" + entry("out", "{'type':'CONCAT','operands':[" + operands + "]}") + "]"));

        assertEquals(ErrorCode.MAP_RESULT_TOO_LARGE, limit.getErrorCode());
    }

    @Test
    public void test_a_conditional_object_still_merges_top_level_fields() {
        final var request = request(
                "'condition':{'fieldOperatorType':'EQUALS','field':'n','value':10}," + "'object':{'deep':{'fresh':1}}");
        try (var context = PipelineContext.fromConfiguration(null)) {
            final var changed = DocumentChange.of(request).apply(document(STORED), context);

            assertEquals(document("{'fresh':1}"), changed.get("deep"));
            assertFalse(request.changesFields());
        }
    }
}
