package org.ccg.mpp.ops.req.validations;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.custom_types.JsonGeo;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ops.req.FieldAssignment;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.req.agg.mid_operators.ArrayParamMidOperator;
import org.ccg.mpp.ops.req.agg.mid_operators.MidOperationType;
import org.ccg.mpp.ops.req.agg.mid_operators.ScriptMidOperator;
import org.ccg.mpp.ops.req.agg.step.FilterAggregationStep;
import org.ccg.mpp.utils.JsonUtils;

public final class FieldChangeValidator {
    private static final String PATH_SEPARATOR = ".";

    private FieldChangeValidator() {
    }

    public static boolean containsScript(List<FieldAssignment> assignments) {
        for (final var assignment : assignments) {
            if (assignment instanceof FieldAssignment.Computed computed
                    && computed.operator() instanceof ScriptMidOperator) {
                return true;
            }
        }
        return false;
    }

    static ValidationResult validate(SaveRequest request) {
        final var shape = validateShape(request);
        if (!shape.isValid()) {
            return shape;
        }
        final var breadth = AggregationStepValidator.operandLimitRefusal(entryCount(request), "set and unset entries");
        if (!breadth.isValid()) {
            return breadth;
        }
        final var paths = new ArrayList<String[]>(request.getSet().size() + request.getUnset().size());
        for (final var assignment : request.getSet()) {
            final var target = validateTarget("set", assignment.fieldName(), paths);
            if (!target.isValid()) {
                return target;
            }
            final var source = validateSource(assignment, paths.getLast().length);
            if (!source.isValid()) {
                return source;
            }
        }
        for (final var fieldName : request.getUnset()) {
            final var target = validateTarget("unset", fieldName, paths);
            if (!target.isValid()) {
                return target;
            }
        }
        final var overlap = validateNoOverlap(paths);
        if (!overlap.isValid()) {
            return overlap;
        }
        return request.getCondition() == null
                ? ValidationResult.ok()
                : AggregationStepValidator.validate(new FilterAggregationStep(request.getCondition()));
    }

    private static ValidationResult validateShape(SaveRequest request) {
        if (request.getDocument() != null) {
            return ValidationResult.fail("SAVE takes either a document or set and unset, not both");
        }
        if (request.isFailOnUpdate()) {
            return ValidationResult.fail("SAVE with set or unset cannot take failOnUpdate");
        }
        if (request.get_id() != null && request.getCondition() != null) {
            return ValidationResult.fail("SAVE takes either an _id or a condition, not both");
        }
        if (request.get_id() == null && request.getCondition() == null) {
            return ValidationResult.fail("SAVE with set or unset requires an _id or a condition");
        }
        if (request.get_id() != null && !NameValidations.isId(request.get_id())) {
            return ValidationResult.fail(DataRequestValidator.ID_PATTERN_MESSAGE);
        }
        if (request.getSet().isEmpty() && request.getUnset().isEmpty()) {
            return ValidationResult.fail("SAVE with set or unset requires at least one field to change");
        }
        return ValidationResult.ok();
    }

    private static int entryCount(SaveRequest request) {
        var total = request.getSet().size() + request.getUnset().size();
        for (final var assignment : request.getSet()) {
            if (assignment instanceof FieldAssignment.Computed computed
                    && computed.operator() instanceof ArrayParamMidOperator arrayOperator
                    && arrayOperator.getOperands() != null) {
                total += arrayOperator.getOperands().size();
            }
        }
        return total;
    }

    private static ValidationResult validateTarget(String list, String fieldName, List<String[]> paths) {
        final var path = validatePath(list, fieldName);
        if (!path.isValid()) {
            return path;
        }
        final var segments = segmentsOf(fieldName);
        if (Globals.PK_FIELD.equals(segments[0])) {
            return ValidationResult.fail(list + " cannot change _id");
        }
        paths.add(segments);
        return ValidationResult.ok();
    }

    private static ValidationResult validatePath(String what, String fieldName) {
        if (fieldName == null || fieldName.isBlank()) {
            return ValidationResult.fail(what + " requires non-blank field names");
        }
        final var segments = segmentsOf(fieldName);
        if (Arrays.stream(segments).anyMatch(String::isEmpty)) {
            return ValidationResult.fail(what + " field " + fieldName + " has an empty path segment");
        }
        return segments.length > Globals.MAX_REQUEST_NESTING_DEPTH
                ? ValidationResult
                        .fail(what + " field name nests deeper than " + Globals.MAX_REQUEST_NESTING_DEPTH + " levels")
                : ValidationResult.ok();
    }

    private static String[] segmentsOf(String fieldName) {
        return fieldName.split("\\.", -1);
    }

    private static ValidationResult validateSource(FieldAssignment assignment, int depth) {
        return switch (assignment) {
            case FieldAssignment.Ambiguous ambiguous -> ValidationResult.fail(
                    "set field " + ambiguous.fieldName() + " requires exactly one of value, fromField or operator");
            case FieldAssignment.FromField copy -> validatePath("fromField", copy.source());
            case FieldAssignment.Literal literal -> validateLiteral(literal.value(), depth);
            case FieldAssignment.Computed computed -> validateOperator(computed);
        };
    }

    private static ValidationResult validateLiteral(JsonBaseElement value, int depth) {
        if (JsonUtils.nestingExceeds(value, Globals.MAX_REQUEST_NESTING_DEPTH - depth)) {
            return ValidationResult.fail(DataRequestValidator.NESTING_MESSAGE);
        }
        return JsonGeo.containsNonFinitePoint(value)
                ? ValidationResult.fail(DataRequestValidator.NON_FINITE_GEO_MESSAGE)
                : ValidationResult.ok();
    }

    private static ValidationResult validateOperator(FieldAssignment.Computed computed) {
        final var operator = AggregationStepValidator.validateMidOperator(computed.operator());
        if (!operator.isValid() || !(computed.operator() instanceof ArrayParamMidOperator arithmetic)
                || arithmetic.getType() == MidOperationType.CONCAT) {
            return operator;
        }
        for (final var operand : arithmetic.getOperands()) {
            final var isField = operand.isJsonString() && !operand.isJsonCustom()
                    && !((JsonString) operand).getValue().isBlank();
            if (!operand.isJsonNumber() && !isField) {
                return ValidationResult.fail(arithmetic.getType() + " operands must be numbers or field names");
            }
        }
        return ValidationResult.ok();
    }

    private static ValidationResult validateNoOverlap(List<String[]> paths) {
        paths.sort(Arrays::compare);
        for (var i = 1; i < paths.size(); i++) {
            final var parent = paths.get(i - 1);
            final var child = paths.get(i);
            if (Arrays.mismatch(parent, child) < 0 || Arrays.mismatch(parent, child) == parent.length) {
                return ValidationResult.fail("set and unset name overlapping fields: "
                        + String.join(PATH_SEPARATOR, parent) + " and " + String.join(PATH_SEPARATOR, child));
            }
        }
        return ValidationResult.ok();
    }
}
