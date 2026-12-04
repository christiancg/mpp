package org.ccg.mpp.simplejs.debug;

import java.util.Set;
import java.util.regex.Pattern;

public record HitCondition(String operator, long operand) {
    private static final Pattern SHAPE = Pattern.compile("\\s*(===|==|>=|<=|>|<|%)?\\s*(\\d{1,9})\\s*");
    private static final String STRICT_EQUALS = "===";
    private static final String EQUALS = "==";
    private static final String MODULO = "%";
    private static final Set<String> OPERATORS = Set.of(EQUALS, ">", ">=", "<", "<=", MODULO);
    private static final String SHAPE_RULE = "A hit condition is an optional ==, >, >=, <, <= or % and a count";

    public HitCondition {
        if (STRICT_EQUALS.equals(operator)) {
            operator = EQUALS;
        }
        if (operator == null || !OPERATORS.contains(operator)) {
            throw new IllegalArgumentException(SHAPE_RULE);
        }
        if (operand < 0) {
            throw new IllegalArgumentException("A hit condition needs a count of 0 or more");
        }
        if (MODULO.equals(operator) && operand == 0) {
            throw new IllegalArgumentException("A % hit condition needs a count above 0");
        }
    }

    public static HitCondition parse(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        final var matcher = SHAPE.matcher(text);
        if (!matcher.matches()) {
            throw new IllegalArgumentException(SHAPE_RULE);
        }
        final var operator = matcher.group(1) == null ? ">=" : matcher.group(1);
        return new HitCondition(operator, Long.parseLong(matcher.group(2)));
    }

    public String text() {
        return operator + " " + operand;
    }

    public boolean accepts(long hits) {
        return switch (operator) {
            case EQUALS -> hits == operand;
            case ">" -> hits > operand;
            case "<" -> hits < operand;
            case "<=" -> hits <= operand;
            case MODULO -> hits % operand == 0;
            default -> hits >= operand;
        };
    }
}
