package org.ccg.mpp.simplejs.builtins.intl;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class NumberPatterns {
    private static final String CORE_CHARS = "#0,.@";
    private static final char NBSP = ' ';

    record Affixes(String prefix, String suffix) {
    }

    record Pattern(Affixes positive, Affixes negative, Affixes plus) {
        Affixes forSign(int sign) {
            return sign < 0 ? negative : sign > 0 ? plus : positive;
        }
    }

    private final Locale locale;
    private final DecimalFormatSymbols symbols;
    private final String digits;
    private final int primaryGroup;
    private final int secondaryGroup;
    private final int minimumGrouping;

    NumberPatterns(String dataLocale, String numberingSystem) {
        final var base = Locale.forLanguageTag(dataLocale);
        final var nativeSystem = defaultNumberingSystem(base);
        this.locale = "latn".equals(numberingSystem) && !"latn".equals(nativeSystem)
                ? Locale.forLanguageTag(dataLocale + "-u-nu-latn")
                : base;
        this.symbols = numberingSystem.equals(nativeSystem) || "latn".equals(numberingSystem)
                ? DecimalFormatSymbols.getInstance(locale)
                : systemSymbols(numberingSystem, DecimalFormatSymbols.getInstance(locale));
        final var systemDigits = IntlData.digits(numberingSystem);
        this.digits = systemDigits == null ? "0123456789" : systemDigits;
        this.primaryGroup = IntlData.grouping(dataLocale, "primary", 3);
        this.secondaryGroup = IntlData.grouping(dataLocale, "secondary", primaryGroup);
        this.minimumGrouping = IntlData.grouping(dataLocale, "minimum", 1);
    }

    private static DecimalFormatSymbols systemSymbols(String numberingSystem, DecimalFormatSymbols fallback) {
        final var system = DecimalFormatSymbols.getInstance(Locale.forLanguageTag("und-u-nu-" + numberingSystem));
        if (system.getZeroDigit() == '0') {
            return fallback;
        }
        final var merged = (DecimalFormatSymbols) fallback.clone();
        merged.setDecimalSeparator(system.getDecimalSeparator());
        merged.setGroupingSeparator(system.getGroupingSeparator());
        merged.setPercent(system.getPercent());
        merged.setMinusSign(system.getMinusSign());
        return merged;
    }

    static String defaultNumberingSystem(Locale locale) {
        final var zero = DecimalFormatSymbols.getInstance(locale).getZeroDigit();
        if (zero == '0') {
            return "latn";
        }
        return IntlData.numberingSystems().stream().sorted()
                .filter(system -> IntlData.digits(system).codePointAt(0) == zero).findFirst().orElse("latn");
    }

    DecimalFormatSymbols symbols() {
        return symbols;
    }

    Pattern decimal() {
        return parse(NumberFormat.getNumberInstance(locale));
    }

    Pattern percent() {
        return parse(NumberFormat.getPercentInstance(locale));
    }

    Pattern currency(boolean accounting) {
        final var tag = locale.toLanguageTag();
        final var target = !accounting
                ? locale
                : Locale.forLanguageTag(
                        tag.contains("-u-") ? tag.replace("-u-", "-u-cf-account-") : tag + "-u-cf-account");
        return parse(NumberFormat.getCurrencyInstance(target));
    }

    private static Pattern parse(NumberFormat format) {
        final var text = format instanceof DecimalFormat decimal ? decimal.toPattern() : "#,##0.###";
        final var split = splitSubpatterns(text);
        final var positive = affixes(split.getFirst());
        final var negative = split.size() > 1
                ? affixes(split.get(1))
                : new Affixes("-" + positive.prefix(), positive.suffix());
        final var plus = negative.prefix().contains("-") || negative.suffix().contains("-")
                ? new Affixes(negative.prefix().replace('-', '+'), negative.suffix().replace('-', '+'))
                : new Affixes("+" + positive.prefix(), positive.suffix());
        return new Pattern(positive, negative, plus);
    }

    private static List<String> splitSubpatterns(String pattern) {
        final var parts = new ArrayList<String>();
        var quoted = false;
        var start = 0;
        for (var index = 0; index < pattern.length(); index++) {
            final var c = pattern.charAt(index);
            if (c == '\'') {
                quoted = !quoted;
            } else if (c == ';' && !quoted) {
                parts.add(pattern.substring(start, index));
                start = index + 1;
            }
        }
        parts.add(pattern.substring(start));
        return parts;
    }

    private static Affixes affixes(String subpattern) {
        var quoted = false;
        var first = -1;
        var last = -1;
        for (var index = 0; index < subpattern.length(); index++) {
            final var c = subpattern.charAt(index);
            if (c == '\'') {
                quoted = !quoted;
            } else if (!quoted && CORE_CHARS.indexOf(c) >= 0) {
                first = first < 0 ? index : first;
                last = index;
            }
        }
        if (first < 0) {
            return new Affixes(unquote(subpattern), "");
        }
        return new Affixes(unquote(subpattern.substring(0, first)), unquote(subpattern.substring(last + 1)));
    }

    private static String unquote(String affix) {
        return affix.replace("''", "\u0000").replace("'", "").replace('\u0000', '\'');
    }

    List<Part> affixParts(String affix, String currency) {
        final var parts = new ArrayList<Part>();
        final var literal = new StringBuilder();
        for (var index = 0; index < affix.length(); index++) {
            final var c = affix.charAt(index);
            final var special = switch (c) {
                case '-' -> new Part("minusSign", String.valueOf(symbols.getMinusSign()));
                case '+' -> new Part("plusSign", "+");
                case '%' -> new Part("percentSign", String.valueOf(symbols.getPercent()));
                case '‰' -> new Part("percentSign", String.valueOf(symbols.getPerMill()));
                case '¤' -> currency == null ? null : new Part("currency", currency);
                default -> null;
            };
            if (special == null) {
                if (c != '¤') {
                    literal.append(c);
                }
                continue;
            }
            if (!literal.isEmpty()) {
                parts.add(new Part("literal", literal.toString()));
                literal.setLength(0);
            }
            parts.add(special);
        }
        if (!literal.isEmpty()) {
            parts.add(new Part("literal", literal.toString()));
        }
        return parts;
    }

    static List<Part> currencySpaced(List<Part> prefix, List<Part> suffix, boolean prefixSide) {
        final var side = prefixSide ? prefix : suffix;
        if (side.isEmpty()) {
            return side;
        }
        final var adjacent = prefixSide ? side.getLast() : side.getFirst();
        if (!"currency".equals(adjacent.type()) || adjacent.value().isEmpty()) {
            return side;
        }
        final var value = adjacent.value();
        final var edge = prefixSide ? value.codePointBefore(value.length()) : value.codePointAt(0);
        if (!Character.isLetter(edge)) {
            return side;
        }
        final var spaced = new ArrayList<>(side);
        if (prefixSide) {
            spaced.add(new Part("literal", String.valueOf(NBSP)));
        } else {
            spaced.addFirst(new Part("literal", String.valueOf(NBSP)));
        }
        return spaced;
    }

    List<Part> numberParts(String plainDigits, String grouping) {
        final var parts = new ArrayList<Part>();
        final var point = plainDigits.indexOf('.');
        final var integer = point < 0 ? plainDigits : plainDigits.substring(0, point);
        groupInteger(integer, grouping, parts);
        if (point >= 0) {
            parts.add(new Part("decimal", String.valueOf(symbols.getDecimalSeparator())));
            parts.add(new Part("fraction", transliterate(plainDigits.substring(point + 1))));
        }
        return parts;
    }

    private void groupInteger(String integer, String grouping, List<Part> parts) {
        if (!shouldGroup(integer.length(), grouping)) {
            parts.add(new Part("integer", transliterate(integer)));
            return;
        }
        final var groups = new ArrayList<String>();
        var end = integer.length();
        var size = primaryGroup;
        while (end > size) {
            groups.addFirst(integer.substring(end - size, end));
            end -= size;
            size = secondaryGroup;
        }
        groups.addFirst(integer.substring(0, end));
        final var separator = String.valueOf(symbols.getGroupingSeparator());
        for (var index = 0; index < groups.size(); index++) {
            if (index > 0) {
                parts.add(new Part("group", separator));
            }
            parts.add(new Part("integer", transliterate(groups.get(index))));
        }
    }

    private boolean shouldGroup(int integerLength, String grouping) {
        if (primaryGroup <= 0) {
            return false;
        }
        return switch (grouping) {
            case "always" -> integerLength > primaryGroup;
            case "auto" -> integerLength >= primaryGroup + minimumGrouping;
            case "min2" -> integerLength >= primaryGroup + Math.max(2, minimumGrouping);
            default -> false;
        };
    }

    String transliterate(String latin) {
        if (digits.startsWith("0123456789")) {
            return latin;
        }
        final var text = new StringBuilder(latin.length());
        for (var index = 0; index < latin.length(); index++) {
            final var c = latin.charAt(index);
            if (c >= '0' && c <= '9') {
                text.appendCodePoint(digits.codePoints().skip(c - '0').findFirst().orElse(c));
            } else {
                text.append(c);
            }
        }
        return text.toString();
    }
}
