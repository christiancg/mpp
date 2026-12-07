package org.ccg.mpp.simplejs.builtins.intl;

import java.text.ListFormat;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsValue;

final class ListFormatState {
    private static final int START = 0;
    private static final int MIDDLE = 1;
    private static final int END = 2;
    private static final int TWO = 3;
    private static final int THREE = 4;

    private final String locale;
    private final String type;
    private final String style;
    private final String[] patterns;

    private ListFormatState(LocaleMatcher.Resolved resolved, String type, String style) {
        this.locale = resolved.locale();
        this.type = type;
        this.style = style;
        this.patterns = ListFormat.getInstance(resolved.javaLocale(), switch (type) {
            case "disjunction" -> ListFormat.Type.OR;
            case "unit" -> ListFormat.Type.UNIT;
            default -> ListFormat.Type.STANDARD;
        }, switch (style) {
            case "short" -> ListFormat.Style.SHORT;
            case "narrow" -> ListFormat.Style.NARROW;
            default -> ListFormat.Style.FULL;
        }).getPatterns();
    }

    static ListFormatState create(JsValue locales, JsValue rawOptions, InterpreterOps ops) {
        final var requested = LocaleMatcher.canonicalizeList(locales, ops);
        final var options = IntlOptions.object(rawOptions, ops);
        options.string("localeMatcher", LocaleMatcher.MATCHERS, "best fit");
        final var resolved = LocaleMatcher.resolve(requested, ops, List.of(), Map.of(), (_, _) -> List.of());
        final var type = options.string("type", List.of("conjunction", "disjunction", "unit"), "conjunction");
        final var style = options.string("style", List.of("long", "short", "narrow"), "long");
        return new ListFormatState(resolved, type, style);
    }

    List<Part> parts(List<String> items) {
        final var elements = items.stream().map(item -> List.of(new Part("element", item))).toList();
        return switch (elements.size()) {
            case 0 -> List.of();
            case 1 -> elements.getFirst();
            case 2 -> apply(patterns[TWO], elements.get(0), elements.get(1));
            default -> many(elements);
        };
    }

    private List<Part> many(List<List<Part>> elements) {
        final var count = elements.size();
        if (count == 3 && patterns[THREE] != null && !patterns[THREE].isEmpty()) {
            return applyThree(patterns[THREE], elements);
        }
        var result = apply(patterns[END], elements.get(count - 2), elements.get(count - 1));
        for (var index = count - 3; index >= 1; index--) {
            result = apply(patterns[MIDDLE], elements.get(index), result);
        }
        return apply(patterns[START], elements.getFirst(), result);
    }

    private static List<Part> apply(String pattern, List<Part> first, List<Part> second) {
        final var parts = new ArrayList<Part>();
        var index = 0;
        while (index < pattern.length()) {
            final var zero = pattern.indexOf("{0}", index);
            final var one = pattern.indexOf("{1}", index);
            final var next = zero < 0 ? one : one < 0 ? zero : Math.min(zero, one);
            if (next < 0) {
                parts.add(new Part("literal", pattern.substring(index)));
                break;
            }
            if (next > index) {
                parts.add(new Part("literal", pattern.substring(index, next)));
            }
            parts.addAll(next == zero ? first : second);
            index = next + "{0}".length();
        }
        return parts;
    }

    private static List<Part> applyThree(String pattern, List<List<Part>> elements) {
        final var partial = apply(pattern.replace("{2}", "\u0000"), elements.get(0), elements.get(1));
        final var parts = new ArrayList<Part>();
        for (final var part : partial) {
            final var marker = part.value().indexOf('\u0000');
            if ("literal".equals(part.type()) && marker >= 0) {
                if (marker > 0) {
                    parts.add(new Part("literal", part.value().substring(0, marker)));
                }
                parts.addAll(elements.get(2));
                if (marker + 1 < part.value().length()) {
                    parts.add(new Part("literal", part.value().substring(marker + 1)));
                }
            } else {
                parts.add(part);
            }
        }
        return parts;
    }

    Map<String, JsValue> resolvedOptions() {
        final var options = new LinkedHashMap<String, JsValue>();
        options.put("locale", new JsString(locale));
        options.put("type", new JsString(type));
        options.put("style", new JsString(style));
        return options;
    }
}
