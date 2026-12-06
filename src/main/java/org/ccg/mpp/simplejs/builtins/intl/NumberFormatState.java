package org.ccg.mpp.simplejs.builtins.intl;

import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsValue;

public final class NumberFormatState {
    static final Pattern TYPE = Pattern.compile("[a-zA-Z0-9]{3,8}(-[a-zA-Z0-9]{3,8})*");
    private static final Pattern CURRENCY = Pattern.compile("[a-zA-Z]{3}");
    static final List<String> SANCTIONED_UNITS = List.of("acre", "bit", "byte", "celsius", "centimeter", "day",
            "degree", "fahrenheit", "fluid-ounce", "foot", "gallon", "gigabit", "gigabyte", "gram", "hectare", "hour",
            "inch", "kilobit", "kilobyte", "kilogram", "kilometer", "liter", "megabit", "megabyte", "meter",
            "microsecond", "mile", "mile-scandinavian", "milliliter", "millimeter", "millisecond", "minute", "month",
            "nanosecond", "ounce", "percent", "petabyte", "pound", "second", "stone", "terabit", "terabyte", "week",
            "yard", "year");
    private static final List<String> STYLES = List.of("decimal", "percent", "currency", "unit");
    private static final List<String> NOTATIONS = List.of("standard", "scientific", "engineering", "compact");
    private static final List<String> SIGN_DISPLAYS = List.of("auto", "never", "always", "exceptZero", "negative");
    private static final List<String> GROUPINGS = List.of("min2", "auto", "always");
    private static final int DEFAULT_MAX_FRACTION = 3;

    private final String locale;
    private final String dataLocale;
    private final String numberingSystem;
    private final String style;
    private final String currency;
    private final String currencyDisplay;
    private final String currencySign;
    private final String unit;
    private final String unitDisplay;
    private final NumberRounding rounding;
    private final String notation;
    private final String compactDisplay;
    private final String useGrouping;
    private final String signDisplay;
    private final NumberPartitioner partitioner;
    private JsValue boundFormat;

    private NumberFormatState(LocaleMatcher.Resolved resolved, Map<String, String> unitOptions, NumberRounding rounding,
            Map<String, String> display) {
        this.locale = resolved.locale();
        this.dataLocale = resolved.dataLocale();
        this.numberingSystem = resolved.value("nu");
        this.style = unitOptions.get("style");
        this.currency = unitOptions.get("currency");
        this.currencyDisplay = unitOptions.get("currencyDisplay");
        this.currencySign = unitOptions.get("currencySign");
        this.unit = unitOptions.get("unit");
        this.unitDisplay = unitOptions.get("unitDisplay");
        this.rounding = rounding;
        this.notation = display.get("notation");
        this.compactDisplay = display.get("compactDisplay");
        this.useGrouping = display.get("useGrouping");
        this.signDisplay = display.get("signDisplay");
        this.partitioner = new NumberPartitioner(this, new NumberPatterns(dataLocale, numberingSystem));
    }

    static NumberFormatState create(JsValue locales, JsValue rawOptions, InterpreterOps ops) {
        final var requested = LocaleMatcher.canonicalizeList(locales, ops);
        final var options = IntlOptions.coerce(rawOptions, ops);
        options.string("localeMatcher", LocaleMatcher.MATCHERS, "best fit");
        final var numberingOption = options.string("numberingSystem", null, null);
        if (numberingOption != null && !TYPE.matcher(numberingOption).matches()) {
            throw new RangeErrorException("Invalid numberingSystem: " + numberingOption);
        }
        final var optionValues = new LinkedHashMap<String, String>();
        if (numberingOption != null) {
            optionValues.put("nu", numberingOption.toLowerCase(Locale.ROOT));
        }
        final var resolved = LocaleMatcher.resolve(requested, ops, List.of("nu"), optionValues,
                (_, found) -> numberingSystems(found));
        final var unitOptions = unitOptions(options);
        final var notation = options.string("notation", NOTATIONS, "standard");
        final var currencyCode = unitOptions.get("currency");
        final var currencyStandard = currencyCode != null && "standard".equals(notation);
        final var currencyDigits = currencyStandard ? currencyDigits(currencyCode) : 0;
        final var mnfdDefault = currencyStandard ? currencyDigits : 0;
        final var mxfdDefault = currencyStandard
                ? currencyDigits
                : "percent".equals(unitOptions.get("style")) ? 0 : DEFAULT_MAX_FRACTION;
        final var rounding = NumberRounding.read(options, mnfdDefault, mxfdDefault, notation);
        final var display = new LinkedHashMap<String, String>();
        display.put("notation", notation);
        display.put("compactDisplay", options.string("compactDisplay", List.of("short", "long"), "short"));
        final var defaultGrouping = "compact".equals(notation) ? "min2" : "auto";
        display.put("useGrouping", options.useGrouping(GROUPINGS, "always", "false", defaultGrouping));
        display.put("signDisplay", options.string("signDisplay", SIGN_DISPLAYS, "auto"));
        return new NumberFormatState(resolved, unitOptions, rounding, display);
    }

    static List<String> numberingSystems(String found) {
        final var systems = new java.util.ArrayList<String>();
        systems.add(NumberPatterns.defaultNumberingSystem(Locale.forLanguageTag(found)));
        IntlData.numberingSystems().stream().sorted().filter(system -> !systems.contains(system)).forEach(systems::add);
        return systems;
    }

    private static Map<String, String> unitOptions(IntlOptions options) {
        final var values = new LinkedHashMap<String, String>();
        final var style = options.string("style", STYLES, "decimal");
        final var currency = options.string("currency", null, null);
        if (currency == null) {
            if ("currency".equals(style)) {
                throw new TypeErrorException("Currency code is required with currency style.");
            }
        } else if (!CURRENCY.matcher(currency).matches()) {
            throw new RangeErrorException("Invalid currency code : " + currency);
        }
        final var currencyDisplay = options.string("currencyDisplay", List.of("code", "symbol", "narrowSymbol", "name"),
                "symbol");
        final var currencySign = options.string("currencySign", List.of("standard", "accounting"), "standard");
        final var unit = options.string("unit", null, null);
        if (unit == null) {
            if ("unit".equals(style)) {
                throw new TypeErrorException("Unit is required with unit style.");
            }
        } else if (!isWellFormedUnit(unit)) {
            throw new RangeErrorException("Invalid unit argument for Intl.NumberFormat() '" + unit + "'");
        }
        final var unitDisplay = options.string("unitDisplay", List.of("short", "narrow", "long"), "short");
        values.put("style", style);
        if ("currency".equals(style)) {
            values.put("currency", currency.toUpperCase(Locale.ROOT));
            values.put("currencyDisplay", currencyDisplay);
            values.put("currencySign", currencySign);
        }
        if ("unit".equals(style)) {
            values.put("unit", unit);
            values.put("unitDisplay", unitDisplay);
        }
        return values;
    }

    static boolean isWellFormedUnit(String unit) {
        if (SANCTIONED_UNITS.contains(unit)) {
            return true;
        }
        final var per = unit.indexOf("-per-");
        return per > 0 && SANCTIONED_UNITS.contains(unit.substring(0, per))
                && SANCTIONED_UNITS.contains(unit.substring(per + "-per-".length()));
    }

    static int currencyDigits(String code) {
        try {
            final var digits = Currency.getInstance(code.toUpperCase(Locale.ROOT)).getDefaultFractionDigits();
            return digits < 0 ? 2 : digits;
        } catch (IllegalArgumentException unknown) {
            return 2;
        }
    }

    public static String toLocaleString(JsValue number, JsValue locales, JsValue options, InterpreterOps ops) {
        return create(locales, options, ops).format(IntlNumber.of(number, ops));
    }

    String format(IntlNumber number) {
        return Part.join(partitioner.parts(number));
    }

    List<Part> formatToParts(IntlNumber number) {
        return partitioner.parts(number);
    }

    List<Part> formatRange(IntlNumber start, IntlNumber end) {
        return partitioner.rangeParts(start, end);
    }

    String dataLocale() {
        return dataLocale;
    }

    String style() {
        return style;
    }

    String currency() {
        return currency;
    }

    String currencyDisplay() {
        return currencyDisplay;
    }

    boolean accounting() {
        return "accounting".equals(currencySign);
    }

    String unit() {
        return unit;
    }

    String unitDisplay() {
        return unitDisplay;
    }

    NumberRounding rounding() {
        return rounding;
    }

    String notation() {
        return notation;
    }

    String compactDisplay() {
        return compactDisplay;
    }

    String useGrouping() {
        return useGrouping;
    }

    String signDisplay() {
        return signDisplay;
    }

    JsValue getBoundFormat() {
        return boundFormat;
    }

    void setBoundFormat(JsValue boundFormat) {
        this.boundFormat = boundFormat;
    }

    Map<String, JsValue> resolvedOptions() {
        final var options = new LinkedHashMap<String, JsValue>();
        options.put("locale", new JsString(locale));
        options.put("numberingSystem", new JsString(numberingSystem));
        options.put("style", new JsString(style));
        if (currency != null) {
            options.put("currency", new JsString(currency));
            options.put("currencyDisplay", new JsString(currencyDisplay));
            options.put("currencySign", new JsString(currencySign));
        }
        if (unit != null) {
            options.put("unit", new JsString(unit));
            options.put("unitDisplay", new JsString(unitDisplay));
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
        options.put("useGrouping", "false".equals(useGrouping) ? JsBoolean.FALSE : new JsString(useGrouping));
        options.put("notation", new JsString(notation));
        if ("compact".equals(notation)) {
            options.put("compactDisplay", new JsString(compactDisplay));
        }
        options.put("signDisplay", new JsString(signDisplay));
        options.put("roundingIncrement", new JsNumber(rounding.roundingIncrement()));
        options.put("roundingMode", new JsString(rounding.roundingMode()));
        options.put("roundingPriority", new JsString(rounding.roundingPriority()));
        options.put("trailingZeroDisplay", new JsString(rounding.trailingZeroDisplay()));
        return options;
    }
}
