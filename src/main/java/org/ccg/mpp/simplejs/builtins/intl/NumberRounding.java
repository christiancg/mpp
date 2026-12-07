package org.ccg.mpp.simplejs.builtins.intl;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.List;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.values.JsUndefined;

record NumberRounding(int minimumIntegerDigits, int minimumFractionDigits, int maximumFractionDigits,
        int minimumSignificantDigits, int maximumSignificantDigits, int roundingIncrement, String roundingMode,
        String roundingPriority, String roundingType, String trailingZeroDisplay) {

    static final List<String> MODES = List.of("ceil", "floor", "expand", "trunc", "halfCeil", "halfFloor", "halfExpand",
            "halfTrunc", "halfEven");
    private static final List<Integer> INCREMENTS = List.of(1, 2, 5, 10, 20, 25, 50, 100, 200, 250, 500, 1000, 2000,
            2500, 5000);
    private static final int MAX_DIGITS = 21;
    private static final int MAX_FRACTION = 100;
    private static final int MAX_INCREMENT = 5000;
    static final String SIGNIFICANT = "significantDigits";
    static final String FRACTION = "fractionDigits";
    static final String MORE = "morePrecision";
    static final String LESS = "lessPrecision";

    record Rounded(String digits, BigDecimal value, int magnitude) {
        boolean isZero() {
            return value.signum() == 0;
        }
    }

    static NumberRounding read(IntlOptions options, int mnfdDefault, int mxfdDefault, String notation) {
        final var minimumIntegerDigits = options.number("minimumIntegerDigits", MAX_DIGITS, 1);
        final var mnfdRaw = options.raw("minimumFractionDigits");
        final var mxfdRaw = options.raw("maximumFractionDigits");
        final var mnsdRaw = options.raw("minimumSignificantDigits");
        final var mxsdRaw = options.raw("maximumSignificantDigits");
        final int increment = options.number("roundingIncrement", MAX_INCREMENT, 1);
        if (!INCREMENTS.contains(increment)) {
            throw new RangeErrorException("roundingIncrement value is out of range.");
        }
        final var mode = options.string("roundingMode", MODES, "halfExpand");
        final var priority = options.string("roundingPriority", List.of("auto", MORE, LESS), "auto");
        final var trailing = options.string("trailingZeroDisplay", List.of("auto", "stripIfInteger"), "auto");
        final var mxfdFallback = increment != 1 ? mnfdDefault : mxfdDefault;
        final var hasSd = !(mnsdRaw instanceof JsUndefined) || !(mxsdRaw instanceof JsUndefined);
        final var hasFd = !(mnfdRaw instanceof JsUndefined) || !(mxfdRaw instanceof JsUndefined);
        var needSd = true;
        var needFd = true;
        if ("auto".equals(priority)) {
            needSd = hasSd;
            if (needSd || !hasFd && "compact".equals(notation)) {
                needFd = false;
            }
        }
        var mnsd = 1;
        var mxsd = MAX_DIGITS;
        if (needSd && hasSd) {
            mnsd = options.defaultNumber(mnsdRaw, "minimumSignificantDigits", 1, MAX_DIGITS, 1);
            mxsd = options.defaultNumber(mxsdRaw, "maximumSignificantDigits", mnsd, MAX_DIGITS, MAX_DIGITS);
        }
        var mnfd = mnfdDefault;
        var mxfd = mxfdFallback;
        if (needFd && hasFd) {
            final var minimum = options.defaultNumber(mnfdRaw, "minimumFractionDigits", 0, MAX_FRACTION, null);
            final var maximum = options.defaultNumber(mxfdRaw, "maximumFractionDigits", 0, MAX_FRACTION, null);
            if (minimum == null) {
                mnfd = Math.min(mnfdDefault, maximum);
                mxfd = maximum;
            } else if (maximum == null) {
                mnfd = minimum;
                mxfd = Math.max(mxfdFallback, minimum);
            } else if (minimum > maximum) {
                throw new RangeErrorException("maximumFractionDigits value is out of range.");
            } else {
                mnfd = minimum;
                mxfd = maximum;
            }
        }
        String type;
        var resolvedPriority = priority;
        if (!needSd && !needFd) {
            mnfd = 0;
            mxfd = 0;
            mxsd = 2;
            type = MORE;
            resolvedPriority = MORE;
        } else if ("auto".equals(priority)) {
            type = needSd ? SIGNIFICANT : FRACTION;
        } else {
            type = priority;
        }
        if (increment != 1) {
            if (!FRACTION.equals(type)) {
                throw new TypeErrorException("roundingIncrement requires fraction digit rounding");
            }
            if (mxfd != mnfd) {
                throw new RangeErrorException("roundingIncrement requires equal fraction digit bounds");
            }
        }
        return new NumberRounding(minimumIntegerDigits, mnfd, mxfd, mnsd, mxsd, increment, mode, resolvedPriority, type,
                trailing);
    }

    boolean usesSignificant() {
        return !FRACTION.equals(roundingType);
    }

    boolean usesFraction() {
        return !SIGNIFICANT.equals(roundingType);
    }

    Rounded round(BigDecimal magnitude, boolean negative) {
        final var mode = unsignedMode(negative);
        Rounded result;
        if (SIGNIFICANT.equals(roundingType)) {
            result = precision(magnitude, minimumSignificantDigits, maximumSignificantDigits, mode);
        } else if (FRACTION.equals(roundingType)) {
            result = fixed(magnitude, minimumFractionDigits, maximumFractionDigits, roundingIncrement, mode);
        } else {
            final var significant = precision(magnitude, minimumSignificantDigits, maximumSignificantDigits, mode);
            final var fixedResult = fixed(magnitude, minimumFractionDigits, maximumFractionDigits, roundingIncrement,
                    mode);
            final var significantIsMorePrecise = significant.magnitude() <= fixedResult.magnitude();
            result = MORE.equals(roundingType) == significantIsMorePrecise ? significant : fixedResult;
        }
        var digits = result.digits();
        if ("stripIfInteger".equals(trailingZeroDisplay) && digits.indexOf('.') >= 0
                && digits.substring(digits.indexOf('.') + 1).chars().allMatch(c -> c == '0')) {
            digits = digits.substring(0, digits.indexOf('.'));
        }
        final var point = digits.indexOf('.');
        final var integerLength = point < 0 ? digits.length() : point;
        if (integerLength < minimumIntegerDigits) {
            digits = "0".repeat(minimumIntegerDigits - integerLength) + digits;
        }
        return new Rounded(digits, result.value(), result.magnitude());
    }

    private RoundingMode unsignedMode(boolean negative) {
        return switch (roundingMode) {
            case "ceil" -> negative ? RoundingMode.DOWN : RoundingMode.UP;
            case "floor" -> negative ? RoundingMode.UP : RoundingMode.DOWN;
            case "expand" -> RoundingMode.UP;
            case "trunc" -> RoundingMode.DOWN;
            case "halfCeil" -> negative ? RoundingMode.HALF_DOWN : RoundingMode.HALF_UP;
            case "halfFloor" -> negative ? RoundingMode.HALF_UP : RoundingMode.HALF_DOWN;
            case "halfTrunc" -> RoundingMode.HALF_DOWN;
            case "halfEven" -> RoundingMode.HALF_EVEN;
            default -> RoundingMode.HALF_UP;
        };
    }

    private static Rounded precision(BigDecimal x, int minimum, int maximum, RoundingMode mode) {
        if (x.signum() == 0) {
            final var digits = maximum > 1 ? "0." + "0".repeat(maximum - 1) : "0";
            return new Rounded(trimFraction(digits, maximum - minimum), BigDecimal.ZERO, 1 - maximum);
        }
        final var rounded = x.round(new MathContext(maximum, mode));
        final var exponent = rounded.precision() - rounded.scale() - 1;
        final var scaled = rounded.setScale(Math.max(0, maximum - 1 - exponent), RoundingMode.UNNECESSARY);
        final var digits = scaled.toPlainString();
        final var significantFraction = Math.max(0, maximum - 1 - exponent);
        final var removable = Math.min(maximum - minimum, significantFraction);
        return new Rounded(trimFraction(digits, removable), rounded, exponent - maximum + 1);
    }

    private static Rounded fixed(BigDecimal x, int minimum, int maximum, int increment, RoundingMode mode) {
        final var step = BigDecimal.valueOf(increment).movePointLeft(maximum);
        final var units = x.divide(step, 0, mode);
        final var rounded = units.multiply(step).setScale(maximum, RoundingMode.UNNECESSARY);
        return new Rounded(trimFraction(rounded.toPlainString(), maximum - minimum), rounded, -maximum);
    }

    private static String trimFraction(String digits, int removable) {
        if (digits.indexOf('.') < 0) {
            return digits;
        }
        var end = digits.length();
        var removed = 0;
        while (removed < removable && digits.charAt(end - 1) == '0') {
            end--;
            removed++;
        }
        if (digits.charAt(end - 1) == '.') {
            end--;
        }
        return digits.substring(0, end);
    }
}
