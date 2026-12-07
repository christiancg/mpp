package org.ccg.mpp.simplejs.builtins.intl;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.ccg.mpp.ejson.internal.NumberFormatter;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class RelativeTimeFormatState {
    private static final List<String> UNITS = List.of("second", "minute", "hour", "day", "week", "month", "quarter",
            "year");
    private static final String PLACEHOLDER = "{0}";

    record UnitPart(Part part, String unit) {
    }

    private final String locale;
    private final String dataLocale;
    private final String numberingSystem;
    private final String style;
    private final String numeric;
    private final NumberFormatState numbers;

    private RelativeTimeFormatState(LocaleMatcher.Resolved resolved, String style, String numeric, InterpreterOps ops) {
        this.locale = resolved.locale();
        this.dataLocale = resolved.dataLocale();
        this.numberingSystem = resolved.value("nu");
        this.style = style;
        this.numeric = numeric;
        this.numbers = NumberFormatState.create(new JsString(dataLocale + "-u-nu-" + numberingSystem),
                JsUndefined.getInstance(), ops);
    }

    static RelativeTimeFormatState create(JsValue locales, JsValue rawOptions, InterpreterOps ops) {
        final var requested = LocaleMatcher.canonicalizeList(locales, ops);
        final var options = IntlOptions.coerce(rawOptions, ops);
        options.string("localeMatcher", LocaleMatcher.MATCHERS, "best fit");
        final var numberingOption = options.string("numberingSystem", null, null);
        if (numberingOption != null && !NumberFormatState.TYPE.matcher(numberingOption).matches()) {
            throw new RangeErrorException("Invalid numberingSystem: " + numberingOption);
        }
        final var optionValues = new LinkedHashMap<String, String>();
        if (numberingOption != null) {
            optionValues.put("nu", numberingOption.toLowerCase(Locale.ROOT));
        }
        final var resolved = LocaleMatcher.resolve(requested, ops, List.of("nu"), optionValues,
                (_, found) -> NumberFormatState.numberingSystems(found));
        final var style = options.string("style", List.of("long", "short", "narrow"), "long");
        final var numeric = options.string("numeric", List.of("always", "auto"), "always");
        return new RelativeTimeFormatState(resolved, style, numeric, ops);
    }

    List<UnitPart> parts(double value, String rawUnit) {
        final var unit = singular(rawUnit);
        if (!Double.isFinite(value)) {
            throw new RangeErrorException("Invalid value: " + NumberFormatter.toJsString(value));
        }
        if ("auto".equals(numeric)) {
            final var fixed = IntlData.relative(dataLocale, unit, style, NumberFormatter.toJsString(value));
            if (fixed != null) {
                return List.of(new UnitPart(new Part("literal", fixed), null));
            }
        }
        final var past = value < 0 || value == 0 && 1 / value < 0;
        final var number = IntlNumber.ofDouble(Math.abs(value));
        final var numberParts = numbers.formatToParts(number);
        final var rounded = numbers.rounding().round(number.magnitude(), false);
        final var category = IntlData.plurals(dataLocale, false).select(PluralRuleSet.Operands.of(rounded.digits(), 0));
        final var direction = past ? "past" : "future";
        var pattern = IntlData.relative(dataLocale, unit, style, direction + "-" + category);
        if (pattern == null) {
            pattern = IntlData.relative(dataLocale, unit, style, direction + "-other");
        }
        final var parts = new ArrayList<UnitPart>();
        final var at = pattern.indexOf(PLACEHOLDER);
        if (at > 0) {
            parts.add(new UnitPart(new Part("literal", pattern.substring(0, at)), null));
        }
        numberParts.forEach(part -> parts.add(new UnitPart(part, unit)));
        if (at + PLACEHOLDER.length() < pattern.length()) {
            parts.add(new UnitPart(new Part("literal", pattern.substring(at + PLACEHOLDER.length())), null));
        }
        return parts;
    }

    private static String singular(String unit) {
        final var single = unit.endsWith("s") ? unit.substring(0, unit.length() - 1) : unit;
        if (!UNITS.contains(single)) {
            throw new RangeErrorException("Invalid unit argument for format() '" + unit + "'");
        }
        return single;
    }

    Map<String, JsValue> resolvedOptions() {
        final var options = new LinkedHashMap<String, JsValue>();
        options.put("locale", new JsString(locale));
        options.put("style", new JsString(style));
        options.put("numeric", new JsString(numeric));
        options.put("numberingSystem", new JsString(numberingSystem));
        return options;
    }
}
