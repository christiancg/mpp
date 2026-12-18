package org.ccg.mpp.ops.filter;

import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ops.AggregateLimitException;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.req.agg.FieldOperatorType;
import org.ccg.mpp.ops.req.agg.operators.FieldOperator;
import org.ccg.mpp.ops.req.agg.operators.RegexFieldOperator;
import org.ccg.mpp.ops.req.agg.operators.TextFieldOperator;

public sealed interface StringMatcher permits RegexStringMatcher, TextQuery {
    boolean test(String value);

    String literalPrefix();

    static boolean isStringMatch(FieldOperatorType type) {
        return type == FieldOperatorType.REGEX || type == FieldOperatorType.TEXT;
    }

    static StringMatcher of(FieldOperator operator) {
        try {
            return compile(operator);
        } catch (IllegalArgumentException refused) {
            throw new AggregateLimitException(ErrorCode.INVALID_TEXT_SEARCH);
        }
    }

    static String refusalOf(FieldOperator operator) {
        try {
            compile(operator);
            return null;
        } catch (IllegalArgumentException refused) {
            return refused.getMessage();
        }
    }

    private static StringMatcher compile(FieldOperator operator) {
        if (!(operator.getValue() instanceof JsonString text)) {
            throw new IllegalArgumentException(operator.getFieldOperatorType() + " needs a string value");
        }
        return switch (operator) {
            case RegexFieldOperator regex -> RegexStringMatcher.of(text.getValue(), regex.getFlags());
            case TextFieldOperator query -> TextQuery.of(text.getValue(), query.getMatch(), query.isPrefix());
            default -> operator.getFieldOperatorType() == FieldOperatorType.REGEX
                    ? RegexStringMatcher.of(text.getValue(), "")
                    : TextQuery.of(text.getValue(), null, false);
        };
    }
}
