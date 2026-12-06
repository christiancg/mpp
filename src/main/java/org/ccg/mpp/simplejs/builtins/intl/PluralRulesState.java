package org.ccg.mpp.simplejs.builtins.intl;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsValue;

final class PluralRulesState {
    private static final int DEFAULT_MAX_FRACTION = 3;
    private static final int ENGINEERING_STEP = 3;

    private final String locale;
    private final String type;
    private final String notation;
    private final String compactDisplay;
    private final String dataLocale;
    private final NumberRounding rounding;
    private final PluralRuleSet rules;

    private PluralRulesState(String locale, String dataLocale, String[] display, NumberRounding rounding) {
        this.locale = locale;
        this.dataLocale = dataLocale;
        this.type = display[0];
        this.notation = display[1];
        this.compactDisplay = display[2];
        this.rounding = rounding;
        this.rules = IntlData.plurals(dataLocale, "ordinal".equals(type));
    }

    static PluralRulesState create(JsValue locales, JsValue rawOptions, InterpreterOps ops) {
        final var requested = LocaleMatcher.canonicalizeList(locales, ops);
        final var options = IntlOptions.coerce(rawOptions, ops);
        options.string("localeMatcher", LocaleMatcher.MATCHERS, "best fit");
        final var type = options.string("type", List.of("cardinal", "ordinal"), "cardinal");
        final var notation = options.string("notation", List.of("standard", "scientific", "engineering", "compact"),
                "standard");
        final var compactDisplay = options.string("compactDisplay", List.of("short", "long"), "short");
        final var rounding = NumberRounding.read(options, 0, DEFAULT_MAX_FRACTION, notation);
        final var resolved = LocaleMatcher.resolve(requested, ops, List.of(), Map.of(), (_, _) -> List.of());
        return new PluralRulesState(resolved.locale(), resolved.dataLocale(),
                new String[]{type, notation, compactDisplay}, rounding);
    }

    String select(double value) {
        if (!Double.isFinite(value)) {
            return "other";
        }
        final var number = IntlNumber.ofDouble(value);
        var magnitude = number.magnitude();
        var exponent = 0;
        if (!"standard".equals(notation) && magnitude.signum() != 0) {
            final var order = magnitude.precision() - magnitude.scale() - 1;
            exponent = switch (notation) {
                case "scientific" -> order;
                case "engineering" -> Math.floorDiv(order, ENGINEERING_STEP) * ENGINEERING_STEP;
                default -> CompactPatterns.exponent(java.util.Locale.forLanguageTag(dataLocale), compactDisplay, order);
            };
            magnitude = magnitude.movePointLeft(exponent);
        }
        final var rounded = rounding.round(magnitude, number.negative());
        return rules.select(PluralRuleSet.Operands.of(rounded.digits(), "compact".equals(notation) ? exponent : 0));
    }

    String selectRange(double start, double end) {
        if (Double.isNaN(start) || Double.isNaN(end)) {
            throw new RangeErrorException("Invalid number range: a value is NaN");
        }
        final var first = select(start);
        final var second = select(end);
        return IntlData.pluralRange(locale, first, second);
    }

    Map<String, JsValue> resolvedOptions() {
        final var options = new LinkedHashMap<String, JsValue>();
        options.put("locale", new JsString(locale));
        options.put("type", new JsString(type));
        options.put("notation", new JsString(notation));
        if ("compact".equals(notation)) {
            options.put("compactDisplay", new JsString(compactDisplay));
        }
        options.put("minimumIntegerDigits", new JsNumber(rounding.minimumIntegerDigits()));
        if (rounding.usesFraction()) {
            options.put("minimumFractionDigits", new JsNumber(rounding.minimumFractionDigits()));
            options.put("maximumFractionDigits", new JsNumber(rounding.maximumFractionDigits()));
        }
        if (rounding.usesSignificant()) {
            options.put("minimumSignificantDigits", new JsNumber(rounding.minimumSignificantDigits()));
            options.put("maximumSignificantDigits", new JsNumber(rounding.maximumSignificantDigits()));
        }
        final var categories = new ArrayList<JsValue>();
        rules.categories().forEach(category -> categories.add(new JsString(category)));
        options.put("pluralCategories", new JsArray(categories));
        options.put("roundingIncrement", new JsNumber(rounding.roundingIncrement()));
        options.put("roundingMode", new JsString(rounding.roundingMode()));
        options.put("roundingPriority", new JsString(rounding.roundingPriority()));
        options.put("trailingZeroDisplay", new JsString(rounding.trailingZeroDisplay()));
        return options;
    }
}
