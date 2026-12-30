package org.ccg.mpp.ops;

import java.util.function.DoubleBinaryOperator;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.custom_types.CustomTypeFactory;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonCustom;
import org.ccg.mpp.ejson.elements.JsonNull;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ejson.internal.JsonElementWriter;
import org.ccg.mpp.ejson.internal.NumberFormatter;
import org.ccg.mpp.ejson.type_adapters.TypeAdapterFactory;
import org.ccg.mpp.ops.req.agg.mid_operators.ArrayParamMidOperator;
import org.ccg.mpp.ops.req.agg.mid_operators.BaseMidOperator;
import org.ccg.mpp.ops.req.agg.mid_operators.CastMidOperator;
import org.ccg.mpp.ops.req.agg.mid_operators.OneParamMidOperator;
import org.ccg.mpp.ops.req.agg.mid_operators.ScriptMidOperator;

final class MidOperatorValues {
    private MidOperatorValues() {
    }

    static JsonBaseElement valueOf(BaseMidOperator operator, JsonObject source, MidOperatorScope scope,
            NumericOperands operands) {
        return switch (operator.getType()) {
            case AVG -> average((ArrayParamMidOperator) operator, source, scope, operands);
            case SUM -> folded(operator, source, scope, operands, Double::sum);
            case SUBTRACT -> folded(operator, source, scope, operands, (left, right) -> left - right);
            case MAX -> folded(operator, source, scope, operands, Math::max);
            case MIN -> folded(operator, source, scope, operands, Math::min);
            case MULTIPLY -> folded(operator, source, scope, operands, (left, right) -> left * right);
            case DIVIDE -> folded(operator, source, scope, operands, (left, right) -> left / right);
            case POW -> folded(operator, source, scope, operands, Math::pow);
            case ROOT -> folded(operator, source, scope, operands, (left, right) -> Math.pow(left, 1 / right));
            case ABS -> absolute((OneParamMidOperator) operator, source, scope, operands);
            case SIZE -> size((OneParamMidOperator) operator, source, scope);
            case CONCAT -> concat((ArrayParamMidOperator) operator, source, scope);
            case CAST -> cast((CastMidOperator) operator, source, scope);
            case SCRIPT -> script((ScriptMidOperator) operator, source, scope);
        };
    }

    private static JsonBaseElement script(ScriptMidOperator operator, JsonObject source, MidOperatorScope scope) {
        final var value = FilterOperatorHelper.callScript(operator.getSource(), source, scope.writtenRoots(),
                scope.context());
        if (value != null) {
            scope.guardResult(value);
            scope.budget().charge(JsonElementWriter.utf8Length(value));
        }
        return value;
    }

    private static JsonBaseElement folded(BaseMidOperator operator, JsonObject source, MidOperatorScope scope,
            NumericOperands operands, DoubleBinaryOperator fold) {
        var empty = true;
        var total = 0d;
        for (final var operand : ((ArrayParamMidOperator) operator).getOperands()) {
            final var value = numericOperand(operand, operator, source, scope, operands);
            if (value == null) {
                continue;
            }
            total = empty ? value : fold.applyAsDouble(total, value);
            empty = false;
        }
        return empty ? operands.withoutValues(operator.getType()) : operands.resultOf(operator.getType(), total);
    }

    private static JsonBaseElement average(ArrayParamMidOperator operator, JsonObject source, MidOperatorScope scope,
            NumericOperands operands) {
        var values = 0;
        var total = 0d;
        for (final var operand : operator.getOperands()) {
            final var value = numericOperand(operand, operator, source, scope, operands);
            if (value != null) {
                total += value;
                values++;
            }
        }
        return values == 0
                ? operands.withoutValues(operator.getType())
                : operands.resultOf(operator.getType(), total / values);
    }

    private static Double numericOperand(JsonBaseElement operand, BaseMidOperator operator, JsonObject source,
            MidOperatorScope scope, NumericOperands operands) {
        if (operand.isJsonNumber()) {
            return operand.asJsonNumber().doubleValue();
        }
        return operand.isJsonString()
                ? operands.fieldValue(operator.getType(), scope.paths().of(operand.asJsonString().getValue()), source)
                : null;
    }

    private static JsonBaseElement absolute(OneParamMidOperator operator, JsonObject source, MidOperatorScope scope,
            NumericOperands operands) {
        final var value = operands.fieldValue(operator.getType(), scope.paths().of(operator.getOperand()), source);
        return value == null
                ? operands.withoutValues(operator.getType())
                : operands.resultOf(operator.getType(), Math.abs(value));
    }

    private static JsonBaseElement size(OneParamMidOperator operator, JsonObject source, MidOperatorScope scope) {
        final var element = scope.paths().of(operator.getOperand()).valueIn(source);
        if (element.isJsonString()) {
            return new JsonNumber(element.asJsonString().getValue().length());
        }
        return element.isJsonArray() ? new JsonNumber(element.asJsonArray().size()) : JsonNull.INSTANCE;
    }

    private static JsonBaseElement concat(ArrayParamMidOperator midOperator, JsonObject source,
            MidOperatorScope scope) {
        final var operands = midOperator.getOperands();
        StringBuilder result = new StringBuilder();
        for (var concatStep : operands) {
            if (concatStep.isJsonPrimitive()) {
                final var primitive = concatStep.asJsonPrimitive();
                if (primitive.isJsonString()) {
                    final var primitiveString = primitive.asJsonString().getValue();
                    if (primitiveString.startsWith(Globals.STRING_LITERAL_PREFIX)) {
                        result.append(primitiveString.substring(Globals.STRING_LITERAL_PREFIX.length()));
                    } else {
                        result.append(concatTextOf(scope.paths().of(primitiveString).valueIn(source)));
                    }
                } else {
                    result.append(concatTextOf(concatStep));
                }
            } else if (concatStep.isJsonArray()) {
                for (var arrayElement : concatStep.asJsonArray()) {
                    if (arrayElement.isJsonPrimitive() || arrayElement.isJsonNull()) {
                        result.append(concatTextOf(arrayElement));
                    }
                }
            } else if (concatStep.isJsonNull()) {
                result.append(concatTextOf(concatStep));
            }
            if (DocumentSizeGuard.exceedsMaxDocumentBytes(result)) {
                throw new AggregateLimitException(ErrorCode.MAP_RESULT_TOO_LARGE);
            }
        }
        scope.budget().charge(result);
        return new JsonString(result.toString());
    }

    private static String concatTextOf(JsonBaseElement element) {
        if (element instanceof JsonCustom<?> custom) {
            return custom.stringDataValue();
        }
        if (element.isJsonString()) {
            return element.asJsonString().getValue();
        }
        return TypeAdapterFactory.getAdapter(JsonBaseElement.class).toJson(element);
    }

    private static JsonBaseElement numberFromString(String text) {
        if (!isJsonNumberText(text)) {
            return JsonNull.INSTANCE;
        }
        try {
            return Double.isFinite(Double.parseDouble(text)) ? new JsonNumber(text) : JsonNull.INSTANCE;
        } catch (NumberFormatException ignored) {
            return JsonNull.INSTANCE;
        }
    }

    private static boolean isJsonNumberText(String text) {
        if (text.isEmpty()) {
            return false;
        }
        for (var i = 0; i < text.length(); i++) {
            final var current = text.charAt(i);
            final var digitOrSeparator = (current >= '0' && current <= '9') || current == '-' || current == '.'
                    || current == 'e' || current == 'E';
            final var exponentSign = current == '+' && i > 0 && isExponentMarker(text.charAt(i - 1));
            if (!digitOrSeparator && !exponentSign) {
                return false;
            }
        }
        return true;
    }

    private static boolean isExponentMarker(char c) {
        return c == 'e' || c == 'E';
    }

    private static JsonBaseElement booleanFromString(String text) {
        if ("true".equalsIgnoreCase(text)) {
            return JsonBoolean.of(true);
        }
        return "false".equalsIgnoreCase(text) ? JsonBoolean.of(false) : JsonNull.INSTANCE;
    }

    private static JsonBaseElement cast(CastMidOperator midOperator, JsonObject source, MidOperatorScope scope) {
        final var fieldName = midOperator.getField();
        final var type = midOperator.getToType();
        final var field = scope.paths().of(fieldName).valueIn(source);
        JsonBaseElement casted = JsonNull.INSTANCE;
        if (!field.isJsonNull() && field.isJsonPrimitive()) {
            final var primitive = field.asJsonPrimitive();
            casted = switch (type) {
                case NUMBER -> {
                    if (primitive.isJsonNumber()) {
                        yield Double.isFinite(primitive.asJsonNumber().doubleValue()) ? primitive : JsonNull.INSTANCE;
                    }
                    yield primitive.isJsonString()
                            ? numberFromString(primitive.asJsonString().getValue())
                            : JsonNull.INSTANCE;
                }
                case STRING -> {
                    if (primitive instanceof JsonCustom<?> custom) {
                        yield new JsonString(custom.stringDataValue());
                    } else if (primitive.isJsonString()) {
                        yield primitive;
                    } else if (primitive.isJsonNumber()) {
                        yield new JsonString(NumberFormatter.toJsString(primitive.asJsonNumber().doubleValue()));
                    } else if (primitive.isJsonBoolean()) {
                        yield new JsonString(Boolean.toString(primitive.asJsonBoolean().getValue()));
                    }
                    yield JsonNull.INSTANCE;
                }
                case BOOLEAN -> {
                    if (primitive.isJsonBoolean()) {
                        yield primitive;
                    }
                    if (primitive.isJsonNumber()) {
                        yield JsonBoolean.of(primitive.asJsonNumber().doubleValue() != 0);
                    }
                    yield primitive.isJsonString()
                            ? booleanFromString(primitive.asJsonString().getValue())
                            : JsonNull.INSTANCE;
                }
                case JSON_CUSTOM -> {
                    final var customTypeName = midOperator.getCustomTypeName();
                    if (primitive instanceof JsonCustom<?> existing
                            && existing.getCustomTypeName().equals(customTypeName)) {
                        yield primitive;
                    } else if (primitive.isJsonString() && !(primitive instanceof JsonCustom<?>)) {
                        try {
                            final var wireFormat = "#" + customTypeName + "(" + primitive.asJsonString().getValue()
                                    + ")";
                            yield CustomTypeFactory.getCustomTypeInstance(wireFormat);
                        } catch (Exception ignored) {
                        }
                    }
                    yield JsonNull.INSTANCE;
                }
            };
        }
        if (casted instanceof JsonCustom<?> || casted.isJsonString()) {
            scope.budget().charge(concatTextOf(casted));
        }
        return casted;
    }
}
