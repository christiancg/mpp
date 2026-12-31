package org.ccg.mpp.unit.ops.req;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ex.InvalidRequestException;
import org.ccg.mpp.ops.req.AggregateRequest;
import org.ccg.mpp.ops.req.OperationRequest;
import org.ccg.mpp.ops.req.RequestParser;
import org.ccg.mpp.ops.req.agg.AggregationStepType;
import org.ccg.mpp.ops.req.agg.BaseAggregationStep;
import org.ccg.mpp.ops.req.agg.BaseOperator;
import org.ccg.mpp.ops.req.agg.ConjunctionOperatorType;
import org.ccg.mpp.ops.req.agg.FieldOperatorType;
import org.ccg.mpp.ops.req.agg.mid_operators.ArrayParamMidOperator;
import org.ccg.mpp.ops.req.agg.mid_operators.MidOperatorType;
import org.ccg.mpp.ops.req.agg.operators.ConjunctionOperator;
import org.ccg.mpp.ops.req.agg.operators.CustomOperator;
import org.ccg.mpp.ops.req.agg.operators.FieldOperator;
import org.ccg.mpp.ops.req.agg.step.FilterAggregationStep;
import org.ccg.mpp.ops.req.agg.step.GroupByAggregationStep;
import org.ccg.mpp.ops.req.agg.step.JoinAggregationStep;
import org.ccg.mpp.ops.req.agg.step.LimitAggregationStep;
import org.ccg.mpp.ops.req.agg.step.MapAggregationStep;
import org.ccg.mpp.ops.req.agg.step.ReduceAggregationStep;
import org.ccg.mpp.ops.req.agg.step.SkipAggregationStep;
import org.ccg.mpp.ops.req.agg.step.map.AddFieldMapOperator;
import org.ccg.mpp.ops.req.agg.step.map.MapOperator;
import org.ccg.mpp.ops.req.validations.RequestValidator;
import org.junit.jupiter.api.Test;

public class RequestParserAggregationTest {
    @Test
    public void test_parse_aggregation_request_with_filter_steps_and_field_operators() {
        String message = "{ \"type\": \"AGGREGATE\", \"project\": \"testProject\", \"collection\": \"testCollection\", \"pipeline\": [{ \"type\": \"FILTER\", \"operator\": { \"fieldOperatorType\": \"EQUALS\", \"field\": \"age\", \"value\": {\"$numberInt\": 30} } }] }";
        OperationRequest request = RequestParser.parseRequest(message);
        assertInstanceOf(AggregateRequest.class, request);
        AggregateRequest aggRequest = (AggregateRequest) request;
        assertEquals(1, aggRequest.getPipeline().size());
        BaseAggregationStep step = aggRequest.getPipeline().getFirst();
        assertInstanceOf(FilterAggregationStep.class, step);
        FilterAggregationStep filterStep = (FilterAggregationStep) step;
        assertInstanceOf(FieldOperator.class, filterStep.getOperator());
        FieldOperator fieldOperator = (FieldOperator) filterStep.getOperator();
        assertEquals(FieldOperatorType.EQUALS, fieldOperator.getFieldOperatorType());
        assertEquals("age", fieldOperator.getField());
        final var value = fieldOperator.getValue().asJsonObject().get("$numberInt").asJsonNumber().getValue();
        assertEquals(30.0, value);
    }

    @Test
    public void test_parse_aggregation_request_with_custom_distance_operator() {
        new org.ccg.mpp.ejson.EJson(); // ensure the geo custom type is registered
        String message = "{ \"type\": \"AGGREGATE\", \"project\": \"testProject\", \"collection\": \"testCollection\", \"pipeline\": [{ \"type\": \"FILTER\", \"operator\": { \"customOperatorName\": \"distance\", \"field\": \"location\", \"value\": \"#geo(40.71,-74.0)\", \"comparator\": \"SMALLER_THAN\", \"distance\": 1000 } }] }";
        OperationRequest request = RequestParser.parseRequest(message);
        AggregateRequest aggRequest = (AggregateRequest) request;
        FilterAggregationStep filterStep = (FilterAggregationStep) aggRequest.getPipeline().getFirst();
        assertInstanceOf(CustomOperator.class, filterStep.getOperator());
        CustomOperator customOperator = (CustomOperator) filterStep.getOperator();
        assertEquals("distance", customOperator.getCustomOperatorName());
        assertEquals("location", customOperator.getField());
        assertTrue(customOperator.getValue().isJsonCustom());
        assertEquals("SMALLER_THAN", customOperator.getArgs().get("comparator").asJsonString().getValue());
    }

    @Test
    public void test_parse_custom_operator_inside_conjunction() {
        new org.ccg.mpp.ejson.EJson();
        String message = "{ \"type\": \"AGGREGATE\", \"project\": \"testProject\", \"collection\": \"testCollection\", \"pipeline\": [{ \"type\": \"FILTER\", \"operator\": { \"conjunctionType\": \"AND\", \"operators\": [{ \"customOperatorName\": \"within\", \"field\": \"location\", \"polygon\": [\"#geo(0,0)\", \"#geo(0,1)\", \"#geo(1,1)\"] }] } }] }";
        OperationRequest request = RequestParser.parseRequest(message);
        AggregateRequest aggRequest = (AggregateRequest) request;
        FilterAggregationStep filterStep = (FilterAggregationStep) aggRequest.getPipeline().getFirst();
        ConjunctionOperator conjunction = (ConjunctionOperator) filterStep.getOperator();
        assertInstanceOf(CustomOperator.class, conjunction.getOperators().getFirst());
        assertEquals("within", ((CustomOperator) conjunction.getOperators().getFirst()).getCustomOperatorName());
    }

    @Test
    public void test_parse_aggregate_with_analyze_true() {
        String message = "{ \"type\": \"AGGREGATE\", \"project\": \"testProject\", \"collection\": \"testCollection\", \"analyze\": true, \"pipeline\": [] }";
        OperationRequest request = RequestParser.parseRequest(message);
        assertInstanceOf(AggregateRequest.class, request);
        assertTrue(((AggregateRequest) request).isAnalyze());
    }

    @Test
    public void test_parse_aggregate_analyze_defaults_false() {
        String message = "{ \"type\": \"AGGREGATE\", \"project\": \"testProject\", \"collection\": \"testCollection\", \"pipeline\": [] }";
        OperationRequest request = RequestParser.parseRequest(message);
        assertInstanceOf(AggregateRequest.class, request);
        assertFalse(((AggregateRequest) request).isAnalyze());
    }

    @Test
    public void test_parse_map_operations_with_add_and_remove_field_operators() {
        String message = "{ \"type\": \"AGGREGATE\", \"project\": \"testProject\", \"collection\": \"testCollection\", \"pipeline\": [{ \"type\": \"MAP\", \"operators\": [{ \"field\": \"newField\", \"operator\": { \"type\": \"SUM\", \"operands\": [\"a_field\", 30] }}] }] }";
        OperationRequest request = RequestParser.parseRequest(message);
        assertInstanceOf(AggregateRequest.class, request);
        AggregateRequest aggRequest = (AggregateRequest) request;
        assertEquals(1, aggRequest.getPipeline().size());
        BaseAggregationStep step = aggRequest.getPipeline().getFirst();
        assertInstanceOf(MapAggregationStep.class, step);
        MapAggregationStep mapStep = (MapAggregationStep) step;
        List<MapOperator> operators = mapStep.getOperators();
        assertEquals(1, operators.size());
        assertInstanceOf(AddFieldMapOperator.class, operators.getFirst());
        AddFieldMapOperator addOp = (AddFieldMapOperator) operators.getFirst();
        assertEquals("newField", addOp.getField());
        assertInstanceOf(ArrayParamMidOperator.class, addOp.getOperator());
        ArrayParamMidOperator addParamOperator = (ArrayParamMidOperator) addOp.getOperator();
        assertEquals("a_field", addParamOperator.getOperands().asList().getFirst().asJsonString().getValue());
    }

    @Test
    public void test_parse_conjunction_operators_with_nested_operators() {
        String message = "{ \"type\": \"AGGREGATE\", \"project\": \"testProject\", \"collection\": \"testCollection\", \"pipeline\": [{ \"type\": \"FILTER\", \"operator\": { \"conjunctionType\": \"AND\", \"operators\": [{\"fieldOperatorType\": \"EQUALS\", \"field\": \"status\", \"value\": {\"$string\": \"active\"}}, {\"fieldOperatorType\": \"GREATER_THAN\", \"field\": \"age\", \"value\": {\"$numberInt\": 18}}] } }] }";
        OperationRequest request = RequestParser.parseRequest(message);
        assertInstanceOf(AggregateRequest.class, request);
        AggregateRequest aggRequest = (AggregateRequest) request;
        assertEquals(1, aggRequest.getPipeline().size());
        BaseAggregationStep step = aggRequest.getPipeline().getFirst();
        assertInstanceOf(FilterAggregationStep.class, step);
        FilterAggregationStep filterStep = (FilterAggregationStep) step;
        assertInstanceOf(ConjunctionOperator.class, filterStep.getOperator());
        ConjunctionOperator conjunctionOp = (ConjunctionOperator) filterStep.getOperator();
        assertEquals(ConjunctionOperatorType.AND, conjunctionOp.getConjunctionType());
        List<BaseOperator> nestedOperators = conjunctionOp.getOperators();
        assertEquals(2, nestedOperators.size());
        assertInstanceOf(FieldOperator.class, nestedOperators.getFirst());
        FieldOperator firstOp = (FieldOperator) nestedOperators.getFirst();
        assertEquals(FieldOperatorType.EQUALS, firstOp.getFieldOperatorType());
        assertEquals("status", firstOp.getField());
        assertEquals(new JsonString("active"), firstOp.getValue().asJsonObject().get("$string").asJsonString());
        assertInstanceOf(FieldOperator.class, nestedOperators.get(1));
        FieldOperator secondOp = (FieldOperator) nestedOperators.get(1);
        assertEquals(FieldOperatorType.GREATER_THAN, secondOp.getFieldOperatorType());
        assertEquals("age", secondOp.getField());
        assertEquals(new JsonNumber(18), secondOp.getValue().asJsonObject().get("$numberInt").asJsonNumber());
    }

    @Test
    public void test_parse_mid_operators_with_array_parameters() {
        String jsonMessage = """
                    {
                        "type": "AGGREGATE",
                        "project": "testProject",
                        "collection": "testCollection",
                        "pipeline": [
                            {
                                "type": "MAP",
                                "operators": [
                                    {
                                        "field": "result",
                                        "operator": {
                                            "type": "SUM",
                                            "operands": [1, 2, 3]
                                        }
                                    }
                                ]
                            }
                        ]
                    }
                """;
        OperationRequest request = RequestParser.parseRequest(jsonMessage);
        assertInstanceOf(AggregateRequest.class, request);
        AggregateRequest aggregateRequest = (AggregateRequest) request;
        List<BaseAggregationStep> steps = aggregateRequest.getPipeline();
        assertEquals(1, steps.size());
        assertInstanceOf(MapAggregationStep.class, steps.getFirst());
        MapAggregationStep mapStep = (MapAggregationStep) steps.getFirst();
        List<MapOperator> operators = mapStep.getOperators();
        assertEquals(1, operators.size());
        assertInstanceOf(AddFieldMapOperator.class, operators.getFirst());
        AddFieldMapOperator addFieldOperator = (AddFieldMapOperator) operators.getFirst();
        assertEquals("result", addFieldOperator.getField());
        assertInstanceOf(ArrayParamMidOperator.class, addFieldOperator.getOperator());
        ArrayParamMidOperator midOperator = (ArrayParamMidOperator) addFieldOperator.getOperator();
        assertEquals(MidOperatorType.SUM, midOperator.getType());
    }

    @Test
    public void test_empty_invalid_aggregation_steps() {
        String message = "{ \"type\": \"AGGREGATE\", \"project\": \"testProject\", \"collection\": \"testCollection\", \"pipeline\": [] }";
        AggregateRequest request = (AggregateRequest) RequestParser.parseRequest(message);
        assertNotNull(request);
        assertTrue(request.getPipeline().isEmpty());

        String invalidMessage = "{ \"type\": \"AGGREGATE\", \"project\": \"testProject\", \"collection\": \"testCollection\", \"pipeline\": [{ \"type\": \"INVALID\" }] }";
        Exception exception = assertThrows(InvalidRequestException.class,
                () -> RequestParser.parseRequest(invalidMessage));
        assertNotNull(exception);
    }

    @Test
    public void test_parse_map_step_with_conjunction_condition() {
        String msg = """
                {"type":"AGGREGATE","project":"db","collection":"coll","pipeline":[
                  {"type":"MAP","operators":[{
                    "field":"result",
                    "condition":{"conjunctionType":"AND","operators":[
                      {"fieldOperatorType":"EQUALS","field":"x","value":1}
                    ]},
                    "operator":{"type":"SUM","operands":["x",1]}
                  }]}
                ]}""";
        AggregateRequest result = (AggregateRequest) RequestParser.parseRequest(msg);
        assertNotNull(result);
        assertEquals(1, result.getPipeline().size());
    }

    @Test
    public void test_parse_aggregation_with_all_step_types() {
        String msg = """
                {"type":"AGGREGATE","project":"db","collection":"coll","pipeline":[
                  {"type":"GROUP_BY","field":"category"},
                  {"type":"COUNT"},
                  {"type":"DISTINCT","field":"name"},
                  {"type":"JOIN","joinCollection":"other","localField":"id","remoteField":"refId","resultField":"joined"},
                  {"type":"LIMIT","limit":10},
                  {"type":"SKIP","skip":5},
                  {"type":"SORT","field":"score","ascending":true}
                ]}""";
        AggregateRequest result = (AggregateRequest) RequestParser.parseRequest(msg);
        assertNotNull(result);
        assertEquals(7, result.getPipeline().size());
    }

    @Test
    public void test_parse_map_with_abs_operator() {
        String msg = """
                {"type":"AGGREGATE","project":"db","collection":"coll","pipeline":[
                  {"type":"MAP","operators":[{"field":"absVal","condition":null,"operator":{"type":"ABS","operand":"n"}}]}
                ]}""";
        AggregateRequest result = (AggregateRequest) RequestParser.parseRequest(msg);
        assertNotNull(result);
        assertEquals(1, result.getPipeline().size());
    }

    @Test
    public void test_parse_map_with_cast_operator() {
        String msg = """
                {"type":"AGGREGATE","project":"db","collection":"coll","pipeline":[
                  {"type":"MAP","operators":[{"field":"casted","condition":null,"operator":{"type":"CAST","field":"score","toType":"STRING"}}]}
                ]}""";
        AggregateRequest result = (AggregateRequest) RequestParser.parseRequest(msg);
        assertNotNull(result);
        assertEquals(1, result.getPipeline().size());
    }

    @Test
    public void test_every_step_type_parses_without_a_rough_bind() {
        final var steps = """
                [{"type":"FILTER","operator":{"fieldOperatorType":"EQUALS","field":"a","value":1}},
                 {"type":"MAP","operators":[{"field":"b"}]},
                 {"type":"GROUP_BY","field":"c"},
                 {"type":"JOIN","joinCollection":"other","localField":"l","remoteField":"r","resultField":"j"},
                 {"type":"COUNT"},
                 {"type":"DISTINCT","field":"d"},
                 {"type":"LIMIT","limit":5},
                 {"type":"SKIP","skip":2},
                 {"type":"SORT","field":"e","ascending":true},
                 {"type":"REDUCE","script":"acc","initialValue":0,"resultField":"sum"}]""";
        final var request = (AggregateRequest) RequestParser.parseRequest(
                "{\"type\":\"AGGREGATE\",\"project\":\"testProject\",\"collection\":\"c\",\"analyze\":true,\"pipeline\":"
                        + steps + "}");

        final var parsed = request.getPipeline();
        assertEquals(List.of(AggregationStepType.values()), parsed.stream().map(BaseAggregationStep::getType).toList());
        assertInstanceOf(FilterAggregationStep.class, parsed.get(0));
        assertInstanceOf(MapAggregationStep.class, parsed.get(1));
        assertEquals("c", ((GroupByAggregationStep) parsed.get(2)).getField());
        assertEquals("j", ((JoinAggregationStep) parsed.get(3)).getResultField());
        assertEquals(5, ((LimitAggregationStep) parsed.get(6)).getLimit());
        assertEquals(2, ((SkipAggregationStep) parsed.get(7)).getSkip());
        assertEquals("sum", ((ReduceAggregationStep) parsed.get(9)).getResultField());
        assertTrue(request.isAnalyze());
    }

    @Test
    public void test_an_unknown_step_type_is_an_invalid_command() {
        final var message = "{\"type\":\"AGGREGATE\",\"project\":\"testProject\",\"collection\":\"c\",\"pipeline\":[{\"type\":\"NOT_A_STEP\"}]}";

        assertThrows(InvalidRequestException.class, () -> RequestParser.parseRequest(message));
    }

    @Test
    public void test_a_step_without_a_type_is_an_invalid_command() {
        final var message = "{\"type\":\"AGGREGATE\",\"project\":\"testProject\",\"collection\":\"c\",\"pipeline\":[{\"limit\":1}]}";

        assertThrows(InvalidRequestException.class, () -> RequestParser.parseRequest(message));
    }

    private static OperationRequest mapWith(String operator) {
        return RequestParser.parseRequest("{\"type\":\"AGGREGATE\",\"project\":\"shop\",\"collection\":\"orders\","
                + "\"pipeline\":[{\"type\":\"MAP\",\"operators\":[" + operator + "]}]}");
    }

    @Test
    public void test_a_map_operator_type_must_agree_with_its_operator() {
        final var absolute = "\"operator\":{\"type\":\"ABS\",\"operand\":\"n\"}";
        assertTrue(RequestValidator.validate(mapWith("{\"type\":\"ADD_FIELD\",\"field\":\"a\"," + absolute + "}"))
                .isValid());
        assertTrue(RequestValidator.validate(mapWith("{\"type\":\"REMOVE_FIELD\",\"field\":\"a\"}")).isValid());
        assertTrue(RequestValidator.validate(mapWith("{\"type\":null,\"field\":\"a\"}")).isValid());
        assertFalse(RequestValidator.validate(mapWith("{\"type\":\"ADD_FIELD\",\"field\":\"a\"}")).isValid());
        assertEquals("MAP REMOVE_FIELD takes no operator", RequestValidator
                .validate(mapWith("{\"type\":\"REMOVE_FIELD\",\"field\":\"a\"," + absolute + "}")).getErrorMessage());
        assertThrows(InvalidRequestException.class, () -> mapWith("{\"type\":\"RENAME_FIELD\",\"field\":\"a\"}"));
    }
}
