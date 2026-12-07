package org.ccg.mpp.simplejs.builtins.intl;

import java.util.ArrayList;
import java.util.List;

final class DateRanges {
    private static final String SEPARATOR = " – ";
    private static final List<String> RANK = List.of("fractionalSecond", "second", "minute", "hour", "dayPeriod",
            "weekday", "day", "month", "year", "era");
    private static final List<String> DATE_TYPES = List.of("era", "year", "month", "day", "weekday");
    private static final List<String> TIME_TYPES = List.of("dayPeriod", "hour", "minute", "second", "fractionalSecond");

    private DateRanges() {
    }

    static List<Part> collapse(List<Part> start, List<Part> end) {
        final var parts = new ArrayList<Part>();
        if (Part.join(start).equals(Part.join(end))) {
            start.forEach(part -> parts.add(part.withSource("shared")));
            return parts;
        }
        var prefix = 0;
        var suffix = 0;
        if (start.size() == end.size()) {
            final var greatest = greatestDifference(start, end);
            if (DATE_TYPES.stream().noneMatch(type -> differs(start, end, type)) && hasDate(start)) {
                prefix = firstTimeIndex(start);
            } else if (hasTextMonth(start)) {
                prefix = shared(start, end, greatest, true);
                suffix = shared(start, end, greatest, false);
            }
        }
        start.subList(0, prefix).forEach(part -> parts.add(part.withSource("shared")));
        start.subList(prefix, start.size() - suffix).forEach(part -> parts.add(part.withSource("startRange")));
        parts.add(new Part("literal", SEPARATOR, "shared"));
        end.subList(prefix, end.size() - suffix).forEach(part -> parts.add(part.withSource("endRange")));
        end.subList(end.size() - suffix, end.size()).forEach(part -> parts.add(part.withSource("shared")));
        return parts;
    }

    private static int greatestDifference(List<Part> start, List<Part> end) {
        var greatest = -1;
        for (var index = 0; index < start.size(); index++) {
            if (!start.get(index).equals(end.get(index))) {
                greatest = Math.max(greatest, RANK.indexOf(start.get(index).type()));
            }
        }
        return greatest;
    }

    private static boolean differs(List<Part> start, List<Part> end, String type) {
        for (var index = 0; index < start.size(); index++) {
            if (type.equals(start.get(index).type()) && !start.get(index).equals(end.get(index))) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasDate(List<Part> parts) {
        return parts.stream().anyMatch(part -> DATE_TYPES.contains(part.type()));
    }

    private static boolean hasTextMonth(List<Part> parts) {
        return parts.stream()
                .anyMatch(part -> "month".equals(part.type()) && part.value().chars().noneMatch(Character::isDigit));
    }

    private static int firstTimeIndex(List<Part> parts) {
        for (var index = 0; index < parts.size(); index++) {
            if (TIME_TYPES.contains(parts.get(index).type())) {
                return index;
            }
        }
        return 0;
    }

    private static int shared(List<Part> start, List<Part> end, int greatest, boolean leading) {
        var count = 0;
        var kept = 0;
        var sawField = false;
        while (count < start.size()) {
            final var index = leading ? count : start.size() - 1 - count;
            final var part = start.get(index);
            if (!part.equals(end.get(index))) {
                break;
            }
            final var literal = "literal".equals(part.type());
            if (!literal && RANK.indexOf(part.type()) <= greatest) {
                break;
            }
            count++;
            sawField |= !literal;
            if (sawField) {
                kept = count;
            }
        }
        return kept;
    }
}
