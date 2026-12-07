package org.ccg.mpp.simplejs.builtins.intl;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.text.AttributedCharacterIterator;
import java.text.CharacterIterator;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

final class CompactPatterns {
    private static final int MAX_MAGNITUDE = 20;
    private static final int MAX_PROBES = 200;
    private static final Map<String, int[]> EXPONENTS = new ConcurrentHashMap<>();
    private static final Map<String, Affixes> AFFIXES = new ConcurrentHashMap<>();

    record Affixes(List<Part> prefix, List<Part> suffix) {
        Affixes {
            prefix = List.copyOf(prefix);
            suffix = List.copyOf(suffix);
        }
    }

    private CompactPatterns() {
    }

    static int exponent(Locale locale, String display, int magnitude) {
        if (magnitude < 0) {
            return 0;
        }
        final var table = EXPONENTS.computeIfAbsent(locale.toLanguageTag() + '\t' + display,
                _ -> probe(locale, display));
        return table[Math.min(magnitude, MAX_MAGNITUDE)];
    }

    private static int[] probe(Locale locale, String display) {
        final var table = new int[MAX_MAGNITUDE + 1];
        final var format = formatter(locale, display);
        for (var magnitude = 0; magnitude <= MAX_MAGNITUDE; magnitude++) {
            final var iterator = format.formatToCharacterIterator(BigDecimal.ONE.movePointRight(magnitude));
            var integerDigits = 0;
            var hasAffix = false;
            for (var c = iterator.first(); c != CharacterIterator.DONE; c = iterator.next()) {
                final var attributes = iterator.getAttributes().keySet();
                if (attributes.contains(NumberFormat.Field.INTEGER) && Character.isDigit(c)) {
                    integerDigits++;
                }
                hasAffix |= attributes.contains(NumberFormat.Field.PREFIX)
                        || attributes.contains(NumberFormat.Field.SUFFIX);
            }
            table[magnitude] = hasAffix ? magnitude - Math.max(0, integerDigits - 1) : 0;
        }
        return table;
    }

    private static NumberFormat formatter(Locale locale, String display) {
        final var format = NumberFormat.getCompactNumberInstance(locale,
                "long".equals(display) ? NumberFormat.Style.LONG : NumberFormat.Style.SHORT);
        format.setGroupingUsed(false);
        format.setRoundingMode(RoundingMode.HALF_EVEN);
        format.setMinimumFractionDigits(0);
        format.setMaximumFractionDigits(0);
        return format;
    }

    static Affixes affixes(String dataLocale, String display, int magnitude, int exponent, String category) {
        if (exponent == 0) {
            return new Affixes(List.of(), List.of());
        }
        final var key = dataLocale + '\t' + display + '\t' + magnitude + '\t' + exponent + '\t' + category;
        return AFFIXES.computeIfAbsent(key, _ -> probeAffixes(dataLocale, display, magnitude, exponent, category));
    }

    private static Affixes probeAffixes(String dataLocale, String display, int magnitude, int exponent,
            String category) {
        final var rules = IntlData.plurals(dataLocale, false);
        final var low = BigInteger.TEN.pow(Math.max(0, magnitude - exponent));
        var mantissa = low;
        for (var step = 0; step < MAX_PROBES; step++) {
            final var candidate = low.add(BigInteger.valueOf(step));
            if (category.equals(rules.select(PluralRuleSet.Operands.of(candidate.toString(), exponent)))) {
                mantissa = candidate;
                break;
            }
        }
        final AttributedCharacterIterator iterator = formatter(Locale.forLanguageTag(dataLocale), display)
                .formatToCharacterIterator(new BigDecimal(mantissa).movePointRight(exponent));
        final var prefix = new StringBuilder();
        final var suffix = new StringBuilder();
        for (var c = iterator.first(); c != CharacterIterator.DONE; c = iterator.next()) {
            final var attributes = iterator.getAttributes().keySet();
            if (attributes.contains(NumberFormat.Field.PREFIX)) {
                prefix.append(c);
            } else if (attributes.contains(NumberFormat.Field.SUFFIX)) {
                suffix.append(c);
            }
        }
        return new Affixes(split(prefix.toString()), split(suffix.toString()));
    }

    private static List<Part> split(String affix) {
        final var parts = new ArrayList<Part>();
        var index = 0;
        while (index < affix.length()) {
            final var space = Character.isWhitespace(affix.charAt(index)) || Character.isSpaceChar(affix.charAt(index));
            var end = index;
            while (end < affix.length() && (Character.isWhitespace(affix.charAt(end))
                    || Character.isSpaceChar(affix.charAt(end))) == space) {
                end++;
            }
            parts.add(new Part(space ? "literal" : "compact", affix.substring(index, end)));
            index = end;
        }
        return parts;
    }
}
