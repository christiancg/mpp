package org.ccg.mpp.simplejs.builtins.intl;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Locale;
import org.ccg.mpp.ejson.internal.NumberFormatter;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.internal.BigIntLimits;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsBigInt;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsValue;

record IntlNumber(BigDecimal magnitude, boolean negative, boolean nan, boolean infinite) {
    private static final int RADIX_PREFIX = 2;
    private static final int HEX = 16;
    private static final int OCTAL = 8;
    private static final int MAX_EXPONENT = 10_000;

    static IntlNumber of(JsValue value, InterpreterOps ops) {
        final var primitive = JsCoercion.toPrimitive(value, "number", ops);
        final IntlNumber number;
        if (primitive instanceof JsBigInt bigInt) {
            number = ofBigInteger(bigInt.getValue());
        } else if (primitive instanceof JsString text) {
            number = parse(text.getValue()).withinDoubleRange();
        } else {
            return ofDouble(JsCoercion.toNumber(primitive, ops));
        }
        BigIntLimits.chargeGroupedText(number.magnitude().unscaledValue(), ops);
        return number;
    }

    private IntlNumber withinDoubleRange() {
        if (nan || infinite) {
            return this;
        }
        final var rounded = magnitude.doubleValue();
        if (Double.isInfinite(rounded)) {
            return new IntlNumber(BigDecimal.ZERO, negative, false, true);
        }
        return rounded == 0 ? new IntlNumber(BigDecimal.ZERO, negative, false, false) : this;
    }

    static IntlNumber ofDouble(double value) {
        if (Double.isNaN(value)) {
            return new IntlNumber(BigDecimal.ZERO, false, true, false);
        }
        final var negative = value < 0 || value == 0 && 1 / value < 0;
        if (Double.isInfinite(value)) {
            return new IntlNumber(BigDecimal.ZERO, negative, false, true);
        }
        return new IntlNumber(new BigDecimal(NumberFormatter.toJsString(Math.abs(value))), negative, false, false);
    }

    static IntlNumber ofBigInteger(BigInteger value) {
        return new IntlNumber(new BigDecimal(value.abs()), value.signum() < 0, false, false);
    }

    private static IntlNumber parse(String raw) {
        final var text = JsCoercion.stripJs(raw);
        if (text.isEmpty()) {
            return ofDouble(0);
        }
        if (text.length() > BigIntLimits.MAX_PARSE_DIGITS + RADIX_PREFIX) {
            throw new RangeErrorException("Numeric string too long to format: " + text.length() + " characters");
        }
        if (text.length() > RADIX_PREFIX && text.charAt(0) == '0') {
            final var radix = switch (Character.toLowerCase(text.charAt(1))) {
                case 'x' -> HEX;
                case 'o' -> OCTAL;
                case 'b' -> 2;
                default -> 0;
            };
            if (radix != 0) {
                try {
                    return ofBigInteger(new BigInteger(text.substring(RADIX_PREFIX), radix));
                } catch (NumberFormatException invalid) {
                    return ofDouble(Double.NaN);
                }
            }
        }
        final var negative = text.charAt(0) == '-';
        final var unsigned = text.charAt(0) == '-' || text.charAt(0) == '+' ? text.substring(1) : text;
        if ("Infinity".equals(unsigned)) {
            return new IntlNumber(BigDecimal.ZERO, negative, false, true);
        }
        if (!unsigned.matches("(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?")) {
            return ofDouble(Double.NaN);
        }
        final var exponentAt = unsigned.toLowerCase(Locale.ROOT).indexOf('e');
        if (exponentAt >= 0) {
            final var exponent = new BigInteger(unsigned.substring(exponentAt + 1).replace("+", ""));
            if (exponent.abs().compareTo(BigInteger.valueOf(MAX_EXPONENT)) > 0) {
                return exponent.signum() > 0
                        ? new IntlNumber(BigDecimal.ZERO, negative, false, true)
                        : new IntlNumber(BigDecimal.ZERO, negative, false, false);
            }
        }
        return new IntlNumber(new BigDecimal(unsigned), negative, false, false);
    }

    boolean isFinite() {
        return !nan && !infinite;
    }
}
