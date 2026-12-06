package org.ccg.mpp.simplejs.builtins.intl;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.time.temporal.Temporal;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.internal.temporal.IsoTimeFields;
import org.ccg.mpp.simplejs.values.JsTemporalInstant;
import org.ccg.mpp.simplejs.values.JsTemporalPlainDate;
import org.ccg.mpp.simplejs.values.JsTemporalPlainDateTime;
import org.ccg.mpp.simplejs.values.JsTemporalPlainMonthDay;
import org.ccg.mpp.simplejs.values.JsTemporalPlainTime;
import org.ccg.mpp.simplejs.values.JsTemporalPlainYearMonth;
import org.ccg.mpp.simplejs.values.JsTemporalZonedDateTime;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class DateTimeRenderer {
    private static final String ZONE_LETTERS = "zvVOXxZ";
    private static final int NANOS_PER_MICRO = 1000;
    private static final int NANOS_PER_MILLI = 1_000_000;
    private static final int LONG_ZONE = 4;
    private static final int SECONDS_PER_HOUR = 3600;
    private static final int SECONDS_PER_MINUTE = 60;
    private static final Map<String, List<String>> ALLOWED = Map.of("date",
            List.of("era", "year", "month", "day", "weekday"), "time", DateTimeFormatState.TIME_FIELDS, "datetime",
            List.of("era", "year", "month", "day", "weekday", "dayPeriod", "hour", "minute", "second",
                    "fractionalSecondDigits"),
            "yearmonth", List.of("era", "year", "month"), "monthday", List.of("month", "day"), "temporalInstant",
            List.of("era", "year", "month", "day", "weekday", "dayPeriod", "hour", "minute", "second",
                    "fractionalSecondDigits", "timeZoneName"));

    private record Value(TemporalAccessor accessor, String kind, Integer offsetSeconds) {
    }

    private final DateTimeFormatState format;
    private final NumberPatterns numbers;
    private final Map<String, String> patterns = new HashMap<>();
    private final Map<String, DateTimeFormatter> formatters = new HashMap<>();

    DateTimeRenderer(DateTimeFormatState format, NumberPatterns numbers) {
        this.format = format;
        this.numbers = numbers;
    }

    List<Part> parts(double time) {
        return render(instant(Instant.ofEpochMilli((long) time), "instant"));
    }

    List<Part> partsOfTemporal(JsValue temporal) {
        return render(Objects.requireNonNull(value(temporal, true)));
    }

    List<Part> partsFor(JsValue date, InterpreterOps ops) {
        return render(input(date, ops));
    }

    private Value input(JsValue date, InterpreterOps ops) {
        if (date == null || date instanceof JsUndefined) {
            return instant(Instant.ofEpochMilli(System.currentTimeMillis()), "instant");
        }
        final var temporal = value(date, false);
        if (temporal != null) {
            return temporal;
        }
        return dateValue(JsCoercion.toNumber(date, ops));
    }

    private Value dateValue(double time) {
        return instant(Instant.ofEpochMilli((long) DateTimeFormatState.timeClip(time)), "instant");
    }

    private Value instant(Instant instant, String kind) {
        final var zone = format.zone();
        if (zone.region() != null) {
            return new Value(instant.atZone(zone.region()), kind, null);
        }
        final var local = LocalDateTime.ofEpochSecond(instant.getEpochSecond() + zone.offsetSeconds(),
                instant.getNano(), ZoneOffset.UTC);
        return new Value(local, kind, zone.offsetSeconds());
    }

    private Value value(JsValue temporal, boolean fromToLocaleString) {
        return switch (temporal) {
            case JsTemporalInstant instant -> instant(instant.toJavaInstant(), "temporalInstant");
            case JsTemporalZonedDateTime zoned -> {
                if (!fromToLocaleString) {
                    throw new TypeErrorException(
                            "Temporal.ZonedDateTime is not supported by DateTimeFormat; use " + "toLocaleString()");
                }
                yield new Value(zoned.toJavaZonedDateTime(), "temporalInstant", null);
            }
            case JsTemporalPlainDate date ->
                new Value(LocalDate.of(date.year(), date.month(), date.day()), "date", null);
            case JsTemporalPlainDateTime dateTime ->
                new Value(LocalDateTime.of(LocalDate.of(dateTime.year(), dateTime.month(), dateTime.day()),
                        time(dateTime.time())), "datetime", null);
            case JsTemporalPlainTime plainTime -> new Value(time(plainTime.getFields()), "time", null);
            case JsTemporalPlainYearMonth yearMonth -> new Value(
                    LocalDate.of(yearMonth.year(), yearMonth.month(), yearMonth.referenceISODay()), "yearmonth", null);
            case JsTemporalPlainMonthDay monthDay -> new Value(
                    LocalDate.of(monthDay.referenceISOYear(), monthDay.month(), monthDay.day()), "monthday", null);
            default -> null;
        };
    }

    private static String kindOf(JsValue value) {
        return switch (value) {
            case JsTemporalInstant _ -> "Instant";
            case JsTemporalZonedDateTime _ -> "ZonedDateTime";
            case JsTemporalPlainDate _ -> "PlainDate";
            case JsTemporalPlainDateTime _ -> "PlainDateTime";
            case JsTemporalPlainTime _ -> "PlainTime";
            case JsTemporalPlainYearMonth _ -> "PlainYearMonth";
            case JsTemporalPlainMonthDay _ -> "PlainMonthDay";
            default -> "Date";
        };
    }

    private static LocalTime time(IsoTimeFields fields) {
        return LocalTime.of(fields.hour(), fields.minute(), fields.second(),
                fields.millisecond() * NANOS_PER_MILLI + fields.microsecond() * NANOS_PER_MICRO + fields.nanosecond());
    }

    List<Part> range(JsValue start, JsValue end, InterpreterOps ops) {
        if (start instanceof JsUndefined || end instanceof JsUndefined) {
            throw new TypeErrorException("startDate and endDate must both be defined");
        }
        final var startNumber = kindOf(start).equals("Date") ? JsCoercion.toNumber(start, ops) : 0;
        final var endNumber = kindOf(end).equals("Date") ? JsCoercion.toNumber(end, ops) : 0;
        if (!kindOf(start).equals(kindOf(end))) {
            throw new TypeErrorException("startDate and endDate must be of the same kind");
        }
        final var first = "Date".equals(kindOf(start)) ? dateValue(startNumber) : value(start, false);
        final var second = "Date".equals(kindOf(end)) ? dateValue(endNumber) : value(end, false);
        return DateRanges.collapse(render(Objects.requireNonNull(first)), render(Objects.requireNonNull(second)));
    }

    private List<Part> render(Value value) {
        final var pattern = patterns.computeIfAbsent(value.kind(), this::pattern);
        final var parts = new ArrayList<Part>();
        for (final var token : DateTimePatterns.tokenize(pattern)) {
            if (!token.field()) {
                appendLiteral(parts, token.text());
                continue;
            }
            final var letter = token.letter();
            final String text;
            if (value.offsetSeconds() != null && ZONE_LETTERS.indexOf(letter) >= 0) {
                text = offsetName(value.offsetSeconds(), token.text().length() >= LONG_ZONE);
            } else {
                final var formatter = formatters.computeIfAbsent(token.text(),
                        letters -> DateTimeFormatter.ofPattern(letters, format.javaLocale()));
                text = formatter.format(letter == 'B' ? pastMidnight(value.accessor()) : value.accessor());
            }
            parts.add(new Part(type(letter), numbers.transliterate(text)));
        }
        return parts;
    }

    private static TemporalAccessor pastMidnight(TemporalAccessor accessor) {
        if (accessor.isSupported(ChronoField.MINUTE_OF_DAY) && accessor.getLong(ChronoField.MINUTE_OF_DAY) == 0
                && accessor instanceof Temporal temporal) {
            return temporal.plus(1, ChronoUnit.MINUTES);
        }
        return accessor;
    }

    private static String offsetName(int seconds, boolean longForm) {
        if (seconds == 0) {
            return "GMT";
        }
        final var sign = seconds < 0 ? '-' : '+';
        final var hours = Math.abs(seconds) / SECONDS_PER_HOUR;
        final var minutes = Math.abs(seconds) % SECONDS_PER_HOUR / SECONDS_PER_MINUTE;
        if (longForm) {
            return String.format(Locale.ROOT, "GMT%c%02d:%02d", sign, hours, minutes);
        }
        return minutes == 0 ? "GMT" + sign + hours : String.format(Locale.ROOT, "GMT%c%d:%02d", sign, hours, minutes);
    }

    private static void appendLiteral(List<Part> parts, String text) {
        if (!parts.isEmpty() && "literal".equals(parts.getLast().type())) {
            parts.set(parts.size() - 1, new Part("literal", parts.getLast().value() + text));
        } else {
            parts.add(new Part("literal", text));
        }
    }

    private static String type(char letter) {
        return switch (letter) {
            case 'G' -> "era";
            case 'y', 'u', 'Y' -> "year";
            case 'M', 'L' -> "month";
            case 'd' -> "day";
            case 'E', 'c', 'e' -> "weekday";
            case 'a', 'b', 'B' -> "dayPeriod";
            case 'h', 'H', 'K', 'k' -> "hour";
            case 'm' -> "minute";
            case 's' -> "second";
            case 'S' -> "fractionalSecond";
            default -> ZONE_LETTERS.indexOf(letter) >= 0 ? "timeZoneName" : "literal";
        };
    }

    private String pattern(String kind) {
        final var decimal = String.valueOf(numbers.symbols().getDecimalSeparator());
        final var locale = format.javaLocale();
        if (format.dateStyle() != null || format.timeStyle() != null) {
            final var date = "time".equals(kind) ? null : format.dateStyle();
            final var time = List.of("date", "yearmonth", "monthday").contains(kind) ? null : format.timeStyle();
            if (date == null && time == null) {
                throw new TypeErrorException("The format has no fields for this Temporal type");
            }
            return withoutZone(DateTimePatterns.styled(date, time, locale, format.hourCycle()), kind);
        }
        final var allowed = ALLOWED.get(kind);
        if (allowed == null) {
            return DateTimePatterns.forComponents(format.components(), locale, format.hourCycle(), decimal);
        }
        final var filtered = new LinkedHashMap<String, String>();
        format.components().forEach((field, value) -> {
            if (allowed.contains(field)) {
                filtered.put(field, value);
            }
        });
        if (format.defaulted()) {
            filtered.keySet().retainAll(List.of("era", "timeZoneName"));
            defaultsFor(kind, filtered);
        } else if (filtered.isEmpty()) {
            throw new TypeErrorException("The format has no fields for this Temporal type");
        }
        final var hourCycle = filtered.containsKey("hour")
                ? format.hourCycle() == null ? DateTimePatterns.defaultHourCycle(locale) : format.hourCycle()
                : null;
        return DateTimePatterns.forComponents(filtered, locale, hourCycle, decimal);
    }

    private static void defaultsFor(String kind, Map<String, String> fields) {
        for (final var field : ALLOWED.get(kind)) {
            if (List.of("year", "month", "day", "hour", "minute", "second").contains(field)) {
                fields.put(field, "numeric");
            }
        }
    }

    private static String withoutZone(String pattern, String kind) {
        if ("instant".equals(kind) || "temporalInstant".equals(kind)) {
            return pattern;
        }
        final var kept = new StringBuilder();
        for (final var token : DateTimePatterns.tokenize(pattern)) {
            if (token.field() && ZONE_LETTERS.indexOf(token.letter()) >= 0) {
                continue;
            }
            kept.append(token.field() ? token.text() : "'" + token.text().replace("'", "''") + "'");
        }
        return kept.toString().replaceAll("'\\s*'$", "").strip();
    }
}
