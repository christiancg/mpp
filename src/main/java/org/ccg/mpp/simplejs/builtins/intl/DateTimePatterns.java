package org.ccg.mpp.simplejs.builtins.intl;

import java.time.DateTimeException;
import java.time.chrono.IsoChronology;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class DateTimePatterns {
    private static final String HOUR_LETTERS = "hHKk";
    private static final String PERIOD_LETTERS = "abB";
    private static final int NARROW = 5;
    private static final int LONG = 4;
    private static final int SHORT_TEXT = 3;
    private static final List<String> NUMERIC_VALUES = List.of("numeric", "2-digit");

    private DateTimePatterns() {
    }

    static String defaultHourCycle(Locale locale) {
        final var pattern = localizedHourPattern(locale);
        for (final var c : pattern.toCharArray()) {
            switch (c) {
                case 'h' -> {
                    return "h12";
                }
                case 'H' -> {
                    return "h23";
                }
                case 'K' -> {
                    return "h11";
                }
                case 'k' -> {
                    return "h24";
                }
                default -> {
                }
            }
        }
        return "h23";
    }

    static String styled(String dateStyle, String timeStyle, Locale locale, String hourCycle) {
        final var pattern = DateTimeFormatterBuilder.getLocalizedDateTimePattern(style(dateStyle), style(timeStyle),
                IsoChronology.INSTANCE, locale);
        return timeStyle == null ? pattern : withHourCycle(pattern, hourCycle, null);
    }

    private static FormatStyle style(String name) {
        return name == null ? null : FormatStyle.valueOf(name.toUpperCase(Locale.ROOT));
    }

    static String forComponents(Map<String, String> components, Locale locale, String hourCycle,
            String decimalSeparator) {
        final var date = new StringBuilder();
        append(date, components.get("era"), 'G');
        append(date, components.get("year"), 'y');
        append(date, components.get("month"), 'M');
        append(date, components.get("weekday"), 'E');
        append(date, components.get("day"), 'd');
        final var exactDate = new StringBuilder();
        for (final var field : List.of("era", "year", "month", "weekday", "day")) {
            final var value = components.get(field);
            final var letter = switch (field) {
                case "era" -> 'G';
                case "year" -> 'y';
                case "month" -> 'M';
                case "weekday" -> 'E';
                default -> 'd';
            };
            if (value != null) {
                exactDate.repeat(String.valueOf(letter), letter == 'y' || letter == 'd' ? 1 : width(value, letter));
            }
        }
        final var time = new StringBuilder();
        final var hour = components.get("hour");
        if (components.containsKey("dayPeriod") && (hour == null || isTwelveHour(hourCycle))) {
            time.append('B');
        }
        append(time, hour, isTwelveHour(hourCycle) ? 'h' : 'H');
        append(time, components.get("minute"), 'm');
        append(time, components.get("second"), 's');
        final var exact = match(exactDate.toString() + time, locale);
        var pattern = exact != null ? exact : combined(date.toString(), time.toString(), locale);
        final var zone = components.get("timeZoneName");
        if (zone != null) {
            pattern = pattern.isEmpty() ? "z" : pattern + " z";
        }
        pattern = adjustWidths(pattern, components);
        if (hour != null) {
            pattern = withHourCycle(pattern, hourCycle, components.get("dayPeriod"));
        }
        final var fraction = components.get("fractionalSecondDigits");
        if (fraction != null) {
            pattern = withFraction(pattern, Integer.parseInt(fraction), decimalSeparator);
        }
        if (zone != null) {
            pattern = withZone(pattern, switch (zone) {
                case "long" -> "zzzz";
                case "shortOffset" -> "O";
                case "longOffset" -> "OOOO";
                case "shortGeneric" -> "v";
                case "longGeneric" -> "vvvv";
                default -> "z";
            });
        }
        return pattern;
    }

    private static String withZone(String pattern, String letters) {
        final var tokens = new ArrayList<Token>();
        for (final var token : tokenize(pattern)) {
            tokens.add(token.field() && token.letter() == 'z' ? new Token(letters, true) : token);
        }
        return render(tokens);
    }

    private static void append(StringBuilder skeleton, String value, char letter) {
        if (value != null) {
            skeleton.append(letter == 'M' && !NUMERIC_VALUES.contains(value) ? "MMM" : String.valueOf(letter));
        }
    }

    private static String combined(String date, String time, Locale locale) {
        final var both = match(date + time, locale);
        if (both != null) {
            return both;
        }
        final var datePattern = date.isEmpty() ? "" : orJoined(date, locale);
        final var timePattern = time.isEmpty() ? "" : orJoined(time, locale);
        if (datePattern.isEmpty() || timePattern.isEmpty()) {
            return datePattern + timePattern;
        }
        return glue(locale).replace("{1}", datePattern).replace("{0}", timePattern);
    }

    private static String orJoined(String skeleton, Locale locale) {
        final var matched = match(skeleton, locale);
        if (matched != null) {
            return matched;
        }
        final var joined = new StringBuilder();
        for (final var letter : skeleton.toCharArray()) {
            if (!joined.isEmpty() && joined.charAt(joined.length() - 1) != letter) {
                joined.append(' ');
            }
            joined.append(letter);
        }
        return joined.toString();
    }

    private static String glue(Locale locale) {
        final var full = DateTimeFormatterBuilder.getLocalizedDateTimePattern(FormatStyle.SHORT, FormatStyle.SHORT,
                IsoChronology.INSTANCE, locale);
        final var datePart = DateTimeFormatterBuilder.getLocalizedDateTimePattern(FormatStyle.SHORT, null,
                IsoChronology.INSTANCE, locale);
        final var timePart = DateTimeFormatterBuilder.getLocalizedDateTimePattern(null, FormatStyle.SHORT,
                IsoChronology.INSTANCE, locale);
        final var glue = full.replace(datePart, "{1}").replace(timePart, "{0}");
        return glue.contains("{0}") && glue.contains("{1}") ? glue : "{1} {0}";
    }

    private static String match(String skeleton, Locale locale) {
        try {
            return DateTimeFormatterBuilder.getLocalizedDateTimePattern(skeleton, IsoChronology.INSTANCE, locale);
        } catch (DateTimeException | IllegalArgumentException unmatched) {
            return null;
        }
    }

    private static int width(String value, char letter) {
        return switch (value) {
            case "2-digit" -> 2;
            case "short" -> letter == 'E' || letter == 'G' || letter == 'B' ? 1 : SHORT_TEXT;
            case "long" -> LONG;
            case "narrow" -> NARROW;
            default -> 1;
        };
    }

    private static boolean isTwelveHour(String hourCycle) {
        return "h11".equals(hourCycle) || "h12".equals(hourCycle);
    }

    private static String localizedHourPattern(Locale locale) {
        final var matched = match("j", locale);
        return matched == null ? "H" : matched;
    }

    record Token(String text, boolean field) {
        char letter() {
            return text.charAt(0);
        }
    }

    static List<Token> tokenize(String pattern) {
        final var tokens = new ArrayList<Token>();
        final var literal = new StringBuilder();
        var index = 0;
        while (index < pattern.length()) {
            final var c = pattern.charAt(index);
            if (c == '\'') {
                final var close = pattern.indexOf('\'', index + 1);
                if (close == index + 1) {
                    literal.append('\'');
                    index += 2;
                    continue;
                }
                literal.append(pattern, index + 1, close < 0 ? pattern.length() : close);
                index = close < 0 ? pattern.length() : close + 1;
            } else if (Character.isLetter(c) && c < 128) {
                if (!literal.isEmpty()) {
                    tokens.add(new Token(literal.toString(), false));
                    literal.setLength(0);
                }
                var end = index;
                while (end < pattern.length() && pattern.charAt(end) == c) {
                    end++;
                }
                tokens.add(new Token(pattern.substring(index, end), true));
                index = end;
            } else {
                literal.append(c);
                index++;
            }
        }
        if (!literal.isEmpty()) {
            tokens.add(new Token(literal.toString(), false));
        }
        return tokens;
    }

    private static String render(List<Token> tokens) {
        final var text = new StringBuilder();
        for (final var token : tokens) {
            if (token.field()) {
                text.append(token.text());
            } else {
                text.append('\'').append(token.text().replace("'", "''")).append('\'');
            }
        }
        return text.toString();
    }

    private static String adjustWidths(String pattern, Map<String, String> components) {
        final var tokens = tokenize(pattern);
        final var adjusted = new ArrayList<Token>();
        for (final var token : tokens) {
            if (!token.field()) {
                adjusted.add(token);
                continue;
            }
            final var letter = token.letter();
            final var requested = switch (letter) {
                case 'G' -> components.get("era");
                case 'y' -> components.get("year");
                case 'M', 'L' -> components.get("month");
                case 'E', 'c' -> components.get("weekday");
                case 'd' -> components.get("day");
                case 'B' -> components.get("dayPeriod");
                case 'h', 'H', 'K', 'k', 'm', 's' ->
                    "2-digit".equals(componentFor(letter, components)) ? "2-digit" : null;
                default -> null;
            };
            final var keepsLocaleWidth = "numeric".equals(requested)
                    && (letter != 'M' && letter != 'L' || token.text().length() < SHORT_TEXT);
            if (requested == null || keepsLocaleWidth) {
                adjusted.add(token);
            } else {
                final var skeletonLetter = letter == 'L' ? 'M' : letter == 'c' ? 'E' : letter;
                adjusted.add(new Token(String.valueOf(letter).repeat(width(requested, skeletonLetter)), true));
            }
        }
        return render(adjusted);
    }

    private static String componentFor(char letter, Map<String, String> components) {
        return switch (letter) {
            case 'm' -> components.get("minute");
            case 's' -> components.get("second");
            default -> components.get("hour");
        };
    }

    private static String withHourCycle(String pattern, String hourCycle, String dayPeriod) {
        if (hourCycle == null) {
            return pattern;
        }
        final var hourLetter = switch (hourCycle) {
            case "h11" -> 'K';
            case "h12" -> 'h';
            case "h24" -> 'k';
            default -> 'H';
        };
        final var twelve = isTwelveHour(hourCycle);
        final var tokens = new ArrayList<Token>();
        var hasPeriod = false;
        var lastTime = -1;
        var stripNextLeading = false;
        for (final var token : tokenize(pattern)) {
            if (stripNextLeading && !token.field()) {
                stripNextLeading = false;
                final var text = trimSpaces(token.text(), true);
                if (!text.isEmpty()) {
                    tokens.add(new Token(text, false));
                }
                continue;
            }
            stripNextLeading = false;
            if (token.field() && HOUR_LETTERS.indexOf(token.letter()) >= 0) {
                tokens.add(new Token(String.valueOf(hourLetter).repeat(token.text().length()), true));
                lastTime = tokens.size() - 1;
            } else if (token.field() && PERIOD_LETTERS.indexOf(token.letter()) >= 0) {
                if (twelve) {
                    hasPeriod = true;
                    tokens.add(dayPeriod == null ? token : new Token("B".repeat(width(dayPeriod, 'B')), true));
                } else if (!tokens.isEmpty() && !tokens.getLast().field()) {
                    final var text = trimSpaces(tokens.getLast().text(), false);
                    tokens.removeLast();
                    if (!text.isEmpty()) {
                        tokens.add(new Token(text, false));
                    }
                } else {
                    stripNextLeading = tokens.isEmpty();
                }
            } else {
                if (token.field() && (token.letter() == 'm' || token.letter() == 's')) {
                    lastTime = tokens.size();
                }
                tokens.add(token);
            }
        }
        if (twelve && !hasPeriod && lastTime >= 0) {
            final var period = dayPeriod == null ? "a" : "B".repeat(width(dayPeriod, 'B'));
            tokens.add(lastTime + 1, new Token(period, true));
            tokens.add(lastTime + 1, new Token(" ", false));
        }
        final var cleaned = new ArrayList<Token>();
        for (final var token : tokens) {
            if (!token.field() && isSpaces(token.text()) && (cleaned.isEmpty() || !cleaned.getLast().field())) {
                continue;
            }
            cleaned.add(token);
        }
        while (!cleaned.isEmpty() && !cleaned.getLast().field() && isSpaces(cleaned.getLast().text())) {
            cleaned.removeLast();
        }
        return render(cleaned);
    }

    private static boolean isSpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c);
    }

    private static boolean isSpaces(String text) {
        return text.chars().allMatch(c -> isSpace((char) c));
    }

    private static String trimSpaces(String text, boolean leading) {
        var start = 0;
        var end = text.length();
        if (leading) {
            while (start < end && isSpace(text.charAt(start))) {
                start++;
            }
        } else {
            while (end > start && isSpace(text.charAt(end - 1))) {
                end--;
            }
        }
        return text.substring(start, end);
    }

    private static String withFraction(String pattern, int digits, String decimalSeparator) {
        final var tokens = new ArrayList<>(tokenize(pattern));
        final var fraction = new Token("S".repeat(digits), true);
        for (var index = 0; index < tokens.size(); index++) {
            if (tokens.get(index).field() && tokens.get(index).letter() == 's') {
                tokens.add(index + 1, fraction);
                tokens.add(index + 1, new Token(decimalSeparator, false));
                return render(tokens);
            }
        }
        tokens.add(fraction);
        return render(tokens);
    }
}
