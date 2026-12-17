package org.ccg.mpp.unit.ops.req.validations;

import static org.ccg.mpp.test.FieldChangeRequests.request;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.req.validations.RequestValidator;
import org.ccg.mpp.ops.req.validations.ValidationResult;
import org.ccg.mpp.test.TestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

public class FieldChangeValidatorTest {
    private static final String CONDITION = "'condition':{'fieldOperatorType':'EQUALS','field':'n','value':1}";
    private static final String SET_A = "'set':[{'fieldName':'a','value':1}]";
    private final Configuration configuration = Configuration.getInstance();

    @AfterEach
    void restore() throws Exception {
        TestUtils.setPrivateField(configuration, "maxFilterOperands", ConfigKey.MAX_FILTER_OPERANDS.defaultValue());
        TestUtils.setPrivateField(configuration, "scriptsEnabled", true);
    }

    private static ValidationResult validate(String members) {
        return RequestValidator.validate(request(members));
    }

    private static void assertRefused(String members, String message) {
        final var result = validate(members);
        assertFalse(result.isValid(), members);
        assertTrue(result.getErrorMessage().contains(message), result.getErrorMessage());
    }

    private static String setPath(String path) {
        return "'_id':'a','set':[{'fieldName':'" + path + "','value':1}]";
    }

    private static String setOperator(String operator) {
        return "'_id':'a','set':[{'fieldName':'x','operator':" + operator + "}]";
    }

    @Test
    public void test_an_id_or_a_condition_with_set_unset_or_both_is_valid() {
        for (final var target : List.of("'_id':'a'", CONDITION)) {
            for (final var change : List.of(SET_A, "'unset':['b']", SET_A + ",'unset':['b.c','d']")) {
                assertTrue(validate(target + "," + change).isValid());
            }
        }
    }

    @Test
    public void test_the_shape_of_the_request() {
        assertRefused(SET_A, "requires an _id or a condition");
        assertRefused("'_id':'a'," + CONDITION + "," + SET_A, "either an _id or a condition");
        assertRefused("'_id':'not an id'," + SET_A, "_id must be");
        assertRefused("'_id':''," + SET_A, "_id must be");
        assertRefused("'_id':'a','object':{'b':1}," + SET_A, "either an object or set and unset");
        assertRefused("'_id':'a','failOnUpdate':true," + SET_A, "failOnUpdate");
        assertRefused("'_id':'a','set':[]", "at least one field");
        assertRefused("'_id':'a','set':[],'unset':[]", "at least one field");
        assertRefused("'_id':'a'", "requires an object");
    }

    @Test
    public void test_a_bad_condition_is_refused() {
        assertRefused("'condition':{'fieldOperatorType':'IN','field':'n','value':1}," + SET_A, "requires an array");
    }

    @Test
    public void test_an_entry_needs_exactly_one_source_and_a_name() {
        assertRefused("'_id':'a','set':[{'fieldName':'x'}]", "exactly one of value, fromField or operator");
        assertRefused("'_id':'a','set':[{'fieldName':'x','value':1,'fromField':'y'}]", "exactly one of");
        assertRefused("'_id':'a','set':[{'value':1}]", "non-blank");
        assertRefused("'_id':'a','set':[{'fieldName':'x','fromField':''}]", "non-blank");
        assertRefused("'_id':'a','unset':['']", "non-blank");
        assertRefused("'_id':'a','unset':[null]", "non-blank");
    }

    @ParameterizedTest
    @ValueSource(strings = {"_id", "_id.x", "_id."})
    public void test_the_id_can_be_read_but_never_changed(String path) {
        final var target = path.endsWith(".") ? "empty path segment" : "cannot change _id";
        assertRefused(setPath(path), target);
        assertRefused("'_id':'a','unset':['" + path + "']", target);
        assertTrue(validate("'_id':'a','set':[{'fieldName':'x','fromField':'_id'}]").isValid());
    }

    @ParameterizedTest
    @ValueSource(strings = {".", "a.", ".a", "a..b"})
    public void test_empty_path_segments_are_refused(String path) {
        assertRefused(setPath(path), "empty path segment");
        assertRefused("'_id':'a','unset':['" + path + "']", "empty path segment");
        assertRefused("'_id':'a','set':[{'fieldName':'x','fromField':'" + path + "'}]", "empty path segment");
    }

    @ParameterizedTest
    @CsvSource({"a,a", "a,a.b", "a.b,a", "a.b,a.b.c.d", "a.b.c,a.b"})
    public void test_overlapping_paths_are_refused_across_both_lists(String first, String second) {
        assertRefused("'_id':'i','set':[{'fieldName':'" + first + "','value':1},{'fieldName':'z','value':1},"
                + "{'fieldName':'" + second + "','value':2}]", "overlapping");
        assertRefused(setPath(first) + ",'unset':['m','" + second + "']", "overlapping");
    }

    @ParameterizedTest
    @CsvSource({"a,ab", "a.b,a.c", "a.b,a-b", "a.b,ab", "a-x,a.b", "a,A"})
    public void test_paths_that_only_look_alike_are_allowed(String first, String second) {
        assertTrue(validate(setPath(first) + ",'unset':['" + second + "']").isValid());
    }

    @Test
    public void test_an_overlap_is_found_past_a_sibling_that_sorts_between() {
        assertRefused("'_id':'i','unset':['a','a-b','a.b']", "overlapping");
    }

    @Test
    public void test_the_nesting_limit_counts_the_path_and_the_value() {
        final var deepest = IntStream.range(0, Globals.MAX_REQUEST_NESTING_DEPTH).mapToObj(i -> "s" + i)
                .collect(Collectors.joining("."));

        assertTrue(validate(setPath(deepest)).isValid());
        assertRefused(setPath(deepest + ".x"), "nests deeper");
        assertRefused("'_id':'a','set':[{'fieldName':'" + deepest + "','value':{}}]", "must not nest deeper");
    }

    @Test
    public void test_a_geo_literal_must_be_finite() {
        assertTrue(validate("'_id':'a','set':[{'fieldName':'at','value':'#geo(1.0,2.0)'}]").isValid());
        assertRefused("'_id':'a','set':[{'fieldName':'at','value':{'p':'#geo(NaN,2.0)'}}]", "finite");
    }

    @Test
    public void test_operators_follow_the_map_rules() {
        assertRefused(setOperator("{'type':'SUBS','operands':['x']}"), "at least two operands");
        assertRefused(setOperator("{'type':'SUM','operands':[]}"), "at least one operand");
        assertRefused(setOperator("{'type':'ABS','operand':''}"), "non-blank operand");
        assertTrue(validate(setOperator("{'type':'CONCAT','operands':['x',true,null,['y']]}")).isValid());
        assertTrue(validate(setOperator("{'type':'CAST','fieldName':'x','toType':'NUMBER'}")).isValid());
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "null", "[1]", "{}", "''", "'#datetime(2024-01-01T10:00)'"})
    public void test_an_arithmetic_operand_is_a_number_or_a_field(String operand) {
        assertRefused(setOperator("{'type':'SUM','operands':['x'," + operand + "]}"), "numbers or field names");
    }

    @Test
    public void test_entries_and_operands_share_the_filter_operand_limit() throws Exception {
        TestUtils.setPrivateField(configuration, "maxFilterOperands", 4);
        final var four = setOperator("{'type':'SUM','operands':['x',1]}") + ",'unset':['y']";

        assertTrue(validate(four).isValid());
        final var refused = validate(four.replace("['y']", "['y','z']"));

        assertFalse(refused.isValid());
        assertEquals(ErrorCode.FILTER_OPERAND_LIMIT, refused.getErrorCode());
    }

    @Test
    public void test_a_script_is_refused_while_scripts_are_disabled() throws Exception {
        final var scripted = setOperator("{'type':'SCRIPT','script':'export default d => 1'}");
        assertTrue(validate(scripted).isValid());

        TestUtils.setPrivateField(configuration, "scriptsEnabled", false);

        assertEquals(ErrorCode.SCRIPTS_DISABLED, validate(scripted).getErrorCode());
    }
}
