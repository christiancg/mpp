package org.ccg.mpp.simplejs.builtins.intl;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Locale;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;

final class NumberPartitioner {
    private static final int ENGINEERING_STEP = 3;
    private static final String PLACEHOLDER = "{0}";
    private static final List<String> CORE_TYPES = List.of("integer", "group", "decimal", "fraction", "nan", "infinity",
            "exponentSeparator", "exponentMinusSign", "exponentInteger", "compact");

    private final NumberFormatState format;
    private final NumberPatterns patterns;
    private final Locale dataLocale;

    private record Body(List<Part> parts, String digits, int exponent, boolean zero) {
    }

    NumberPartitioner(NumberFormatState format, NumberPatterns patterns) {
        this.format = format;
        this.patterns = patterns;
        this.dataLocale = Locale.forLanguageTag(format.dataLocale());
    }

    List<Part> parts(IntlNumber number) {
        final var body = body(number);
        final var sign = sign(number, body.zero());
        final var signed = new ArrayList<Part>();
        if ("unit".equals(format.style())) {
            signed.addAll(wrap(patterns.decimal().forSign(sign), body.parts(), null));
            return unitParts(signed, body);
        }
        if ("currency".equals(format.style()) && "name".equals(format.currencyDisplay())) {
            signed.addAll(wrap(patterns.decimal().forSign(sign), body.parts(), null));
            signed.add(new Part("literal", " "));
            signed.add(new Part("currency", currencyName()));
            return signed;
        }
        final var pattern = switch (format.style()) {
            case "percent" -> patterns.percent();
            case "currency" -> patterns.currency(format.accounting());
            default -> patterns.decimal();
        };
        signed.addAll(wrap(pattern.forSign(sign), body.parts(), currencyText()));
        return signed;
    }

    private List<Part> wrap(NumberPatterns.Affixes affixes, List<Part> number, String currency) {
        final var prefix = patterns.affixParts(affixes.prefix(), currency);
        final var suffix = patterns.affixParts(affixes.suffix(), currency);
        final var parts = new ArrayList<>(NumberPatterns.currencySpaced(prefix, suffix, true));
        parts.addAll(number);
        parts.addAll(NumberPatterns.currencySpaced(prefix, suffix, false));
        return parts;
    }

    private Body body(IntlNumber number) {
        final var symbols = patterns.symbols();
        if (number.nan()) {
            return new Body(List.of(new Part("nan", symbols.getNaN())), "0", 0, false);
        }
        if (number.infinite()) {
            return new Body(List.of(new Part("infinity", symbols.getInfinity())), "0", 0, false);
        }
        var magnitude = number.magnitude();
        if ("percent".equals(format.style())) {
            magnitude = magnitude.movePointRight(2);
        }
        final var rounding = format.rounding();
        var exponent = 0;
        NumberRounding.Rounded rounded;
        if ("standard".equals(format.notation()) || magnitude.signum() == 0) {
            rounded = rounding.round(magnitude, number.negative());
        } else {
            final var order = orderOf(magnitude);
            exponent = exponentFor(order);
            rounded = rounding.round(magnitude.movePointLeft(exponent), number.negative());
            if (!rounded.isZero() && orderOf(rounded.value()) != order - exponent) {
                exponent = exponentFor(order + 1);
                rounded = rounding.round(magnitude.movePointLeft(exponent), number.negative());
            }
        }
        final var parts = new ArrayList<Part>();
        final var numberParts = patterns.numberParts(rounded.digits(), format.useGrouping());
        if ("compact".equals(format.notation())) {
            final var order = rounded.isZero() ? 0 : orderOf(rounded.value()) + exponent;
            final var category = IntlData.plurals(format.dataLocale(), false)
                    .select(PluralRuleSet.Operands.of(rounded.digits(), exponent));
            final var affixes = CompactPatterns.affixes(format.dataLocale(), format.compactDisplay(), order, exponent,
                    category);
            parts.addAll(affixes.prefix());
            parts.addAll(numberParts);
            parts.addAll(affixes.suffix());
        } else {
            parts.addAll(numberParts);
            if (!"standard".equals(format.notation())) {
                parts.add(new Part("exponentSeparator", symbols.getExponentSeparator()));
                if (exponent < 0) {
                    parts.add(new Part("exponentMinusSign", String.valueOf(symbols.getMinusSign())));
                }
                parts.add(new Part("exponentInteger", patterns.transliterate(Integer.toString(Math.abs(exponent)))));
            }
        }
        return new Body(parts, rounded.digits(), "compact".equals(format.notation()) ? exponent : 0, rounded.isZero());
    }

    private static int orderOf(BigDecimal value) {
        return value.precision() - value.scale() - 1;
    }

    private int exponentFor(int order) {
        return switch (format.notation()) {
            case "scientific" -> order;
            case "engineering" -> Math.floorDiv(order, ENGINEERING_STEP) * ENGINEERING_STEP;
            default -> CompactPatterns.exponent(dataLocale, format.compactDisplay(), order);
        };
    }

    private int sign(IntlNumber number, boolean roundedZero) {
        final var negative = number.negative() && !number.nan();
        final var zero = number.nan() || number.isFinite() && roundedZero;
        return switch (format.signDisplay()) {
            case "never" -> 0;
            case "always" -> negative ? -1 : 1;
            case "exceptZero" -> zero ? 0 : negative ? -1 : 1;
            case "negative" -> negative && !zero ? -1 : 0;
            default -> negative ? -1 : 0;
        };
    }

    private String currencyText() {
        if (!"currency".equals(format.style())) {
            return null;
        }
        final var code = format.currency();
        if ("code".equals(format.currencyDisplay())) {
            return code;
        }
        final String symbol;
        try {
            symbol = Currency.getInstance(code).getSymbol(dataLocale);
        } catch (IllegalArgumentException unknown) {
            return code;
        }
        if ("narrowSymbol".equals(format.currencyDisplay())) {
            final var narrow = symbol.replaceAll("^[A-Za-z]+|[A-Za-z]+$", "");
            return narrow.isEmpty() ? symbol : narrow;
        }
        return symbol;
    }

    private String currencyName() {
        try {
            return Currency.getInstance(format.currency()).getDisplayName(dataLocale);
        } catch (IllegalArgumentException unknown) {
            return format.currency();
        }
    }

    private List<Part> unitParts(List<Part> number, Body body) {
        final var category = IntlData.plurals(format.dataLocale(), false)
                .select(PluralRuleSet.Operands.of(body.digits(), body.exponent()));
        final var pattern = unitPattern(format.unit(), category);
        final var at = pattern.indexOf(PLACEHOLDER);
        final var parts = new ArrayList<>(unitText(pattern.substring(0, at)));
        parts.addAll(number);
        parts.addAll(unitText(pattern.substring(at + PLACEHOLDER.length())));
        return parts;
    }

    private String unitPattern(String unit, String category) {
        final var width = format.unitDisplay();
        final var direct = simplePattern(unit, width, category);
        if (direct != null) {
            return direct;
        }
        final var per = unit.indexOf("-per-");
        final var numerator = simplePattern(unit.substring(0, per), width, category);
        final var denominatorUnit = unit.substring(per + "-per-".length());
        final var perPattern = IntlData.unit(format.dataLocale(), denominatorUnit, width, "per");
        if (perPattern != null) {
            return perPattern.replace(PLACEHOLDER, numerator);
        }
        final var compound = IntlData.unit(format.dataLocale(), "per", width, "compound");
        final var denominator = simplePattern(denominatorUnit, width, "one").replace(PLACEHOLDER, "").strip();
        return (compound == null ? "{0}/{1}" : compound).replace("{1}", denominator).replace(PLACEHOLDER, numerator);
    }

    private String simplePattern(String unit, String width, String category) {
        final var exact = IntlData.unit(format.dataLocale(), unit, width, category);
        if (exact != null) {
            return exact;
        }
        final var other = IntlData.unit(format.dataLocale(), unit, width, "other");
        if (other == null && !unit.contains("-per-")) {
            throw new RangeErrorException("No pattern for unit " + unit);
        }
        return other;
    }

    private static List<Part> unitText(String text) {
        final var parts = new ArrayList<Part>();
        var start = 0;
        var end = text.length();
        while (start < end && Character.isSpaceChar(text.charAt(start))) {
            start++;
        }
        while (end > start && Character.isSpaceChar(text.charAt(end - 1))) {
            end--;
        }
        if (start > 0) {
            parts.add(new Part("literal", text.substring(0, start)));
        }
        if (end > start) {
            parts.add(new Part("unit", text.substring(start, end)));
        }
        if (end < text.length()) {
            parts.add(new Part("literal", text.substring(end)));
        }
        return parts;
    }

    List<Part> rangeParts(IntlNumber start, IntlNumber end) {
        if (start.nan() || end.nan()) {
            throw new RangeErrorException("Invalid number range: a value is NaN");
        }
        final var first = parts(start);
        final var second = parts(end);
        if (Part.join(first).equals(Part.join(second))) {
            return approximately(first);
        }
        final var firstCore = coreBounds(first);
        final var secondCore = coreBounds(second);
        final var prefix = first.subList(0, firstCore[0]);
        final var suffix = first.subList(firstCore[1], first.size());
        final var samePrefix = prefix.equals(second.subList(0, secondCore[0]));
        final var sameSuffix = suffix.equals(second.subList(secondCore[1], second.size()));
        final var collapse = samePrefix && codePoints(prefix) > 1 || sameSuffix && codePoints(suffix) > 1;
        final var collapsePrefix = collapse && samePrefix;
        final var collapseSuffix = collapse && sameSuffix;
        final var startShown = first.subList(collapsePrefix ? firstCore[0] : 0,
                collapseSuffix ? firstCore[1] : first.size());
        final var endShown = second.subList(collapsePrefix ? secondCore[0] : 0,
                collapseSuffix ? secondCore[1] : second.size());
        final var parts = new ArrayList<Part>();
        if (collapsePrefix) {
            prefix.forEach(part -> parts.add(part.withSource("shared")));
        }
        startShown.forEach(part -> parts.add(part.withSource("startRange")));
        parts.add(new Part("literal", separator(hasAffix(startShown) || hasAffix(endShown)), "shared"));
        endShown.forEach(part -> parts.add(part.withSource("endRange")));
        if (collapseSuffix) {
            suffix.forEach(part -> parts.add(part.withSource("shared")));
        }
        return parts;
    }

    private List<Part> approximately(List<Part> number) {
        final var pattern = IntlData.misc(format.dataLocale(), "approximately");
        final var template = pattern == null ? "~{0}" : pattern;
        final var at = template.indexOf(PLACEHOLDER);
        final var parts = new ArrayList<Part>();
        if (at > 0) {
            parts.add(new Part("approximatelySign", template.substring(0, at), "shared"));
        }
        number.forEach(part -> parts.add(part.withSource("shared")));
        if (at + PLACEHOLDER.length() < template.length()) {
            parts.add(new Part("approximatelySign", template.substring(at + PLACEHOLDER.length()), "shared"));
        }
        return parts;
    }

    private String separator(boolean affixed) {
        final var pattern = IntlData.misc(format.dataLocale(), "range");
        final var template = pattern == null ? "{0}–{1}" : pattern;
        final var text = template.substring(template.indexOf(PLACEHOLDER) + PLACEHOLDER.length(),
                template.indexOf("{1}"));
        return affixed && text.chars().noneMatch(Character::isSpaceChar) ? " " + text + " " : text;
    }

    private static int[] coreBounds(List<Part> parts) {
        var first = parts.size();
        var last = 0;
        for (var index = 0; index < parts.size(); index++) {
            if (CORE_TYPES.contains(parts.get(index).type())) {
                first = Math.min(first, index);
                last = index + 1;
            }
        }
        return first > last ? new int[]{0, 0} : new int[]{first, last};
    }

    private static int codePoints(List<Part> parts) {
        return Part.join(parts).codePointCount(0, Part.join(parts).length());
    }

    private static boolean hasAffix(List<Part> parts) {
        return parts.stream().anyMatch(part -> !CORE_TYPES.contains(part.type()));
    }
}
