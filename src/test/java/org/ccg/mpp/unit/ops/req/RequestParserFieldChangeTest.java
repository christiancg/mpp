package org.ccg.mpp.unit.ops.req;

import static org.ccg.mpp.test.FieldChangeRequests.request;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ex.InvalidCommandException;
import org.ccg.mpp.ops.req.FieldAssignment;
import org.ccg.mpp.ops.req.RequestParser;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.req.agg.FieldOperatorType;
import org.ccg.mpp.ops.req.agg.mid_operators.MidOperationType;
import org.ccg.mpp.ops.req.agg.operators.FieldOperator;
import org.ccg.mpp.ops.req.validations.RequestValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class RequestParserFieldChangeTest {
    private static FieldAssignment only(String entry) {
        final var set = request("'_id':'a','set':[" + entry + "]").getSet();
        assertEquals(1, set.size());
        return set.getFirst();
    }

    @Test
    public void test_a_literal_keeps_its_value() {
        final var literal = assertInstanceOf(FieldAssignment.Literal.class,
                only("{'fieldName':'price','value':'$5.00'}"));

        assertEquals("price", literal.fieldName());
        assertEquals("$5.00", literal.value().asJsonString().getValue());
    }

    @Test
    public void test_a_null_value_is_a_literal_and_not_a_missing_one() {
        final var literal = assertInstanceOf(FieldAssignment.Literal.class, only("{'fieldName':'price','value':null}"));

        assertTrue(literal.value().isJsonNull());
    }

    @Test
    public void test_a_literal_shaped_like_an_entry_stays_a_literal() {
        final var literal = assertInstanceOf(FieldAssignment.Literal.class,
                only("{'fieldName':'rule','value':{'fieldName':'x','operator':{'type':'SUM'}}}"));

        assertEquals("x", literal.value().asJsonObject().get("fieldName").asJsonString().getValue());
    }

    @Test
    public void test_a_copy_and_an_operator_are_parsed() {
        final var copy = assertInstanceOf(FieldAssignment.FromField.class,
                only("{'fieldName':'oldPrice','fromField':'price'}"));
        final var computed = assertInstanceOf(FieldAssignment.Computed.class,
                only("{'fieldName':'n','operator':{'type':'SUM','operands':['n',1]}}"));

        assertEquals("price", copy.source());
        assertEquals(MidOperationType.SUM, computed.operator().getType());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{'fieldName':'a'}", "{'fieldName':'a','value':1,'fromField':'b'}",
            "{'fieldName':'a','value':null,'operator':{'type':'SUM','operands':[1]}}"})
    public void test_none_or_several_sources_reach_the_validator(String entry) {
        assertEquals("a", assertInstanceOf(FieldAssignment.Ambiguous.class, only(entry)).fieldName());
    }

    @Test
    public void test_a_missing_field_name_reaches_the_validator() {
        assertNull(only("{'value':1}").fieldName());
    }

    @Test
    public void test_an_id_becomes_an_exact_condition() {
        final var request = request("'_id':'a','unset':['b','c.d']");

        assertEquals(List.of("b", "c.d"), request.getUnset());
        assertEquals(List.of(), request.getSet());
        assertTrue(request.changesFields());
        assertTrue(request.updatesMatches());
        assertNull(request.getObject());
        final var condition = assertInstanceOf(FieldOperator.class, request.matchCondition());
        assertEquals(FieldOperatorType.EQUALS, condition.getFieldOperatorType());
        assertEquals("_id", condition.getField());
        assertEquals("a", condition.getValue().asJsonString().getValue());
    }

    @Test
    public void test_a_condition_is_used_as_it_came() {
        final var request = request("'condition':{'fieldOperatorType':'EQUALS','field':'n','value':1},'set':[]");

        assertSame(request.getCondition(), request.matchCondition());
        assertTrue(request.changesFields());
    }

    @Test
    public void test_null_lists_and_a_plain_save_change_no_fields() {
        assertFalse(request("'object':{'_id':'a'},'set':null,'unset':null").changesFields());
        assertFalse(request("'object':{'_id':'a'}").updatesMatches());
    }

    @Test
    public void test_a_generic_serialisation_drops_the_changes_so_a_receiver_refuses_it() {
        final var written = new EJson().toJson(request("'_id':'a','set':[{'fieldName':'b','value':1}],'unset':['c']"));

        final var read = (SaveRequest) RequestParser.parseRequest(written);

        assertFalse(read.changesFields());
        assertFalse(RequestValidator.validate(read).isValid());
    }

    @ParameterizedTest
    @ValueSource(strings = {"'set':{}", "'set':['a']", "'set':[{'fieldName':'a','operator':7}]",
            "'set':[{'fieldName':'a','operator':{'type':'NOPE'}}]", "'set':[{'fieldName':'a','fromField':3}]",
            "'unset':'a'", "'unset':[3]", "'unset':{}"})
    public void test_a_set_of_the_wrong_shape_is_an_invalid_command(String members) {
        assertThrows(InvalidCommandException.class, () -> request("'_id':'a'," + members));
    }
}
