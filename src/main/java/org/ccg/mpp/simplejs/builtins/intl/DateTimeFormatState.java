package org.ccg.mpp.simplejs.builtins.intl;

import java.time.ZoneId;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class DateTimeFormatState {
    static final List<String> DATE_FIELDS = List.of("weekday", "year", "month", "day");
    static final List<String> TIME_FIELDS = List.of("dayPeriod", "hour", "minute", "second", "fractionalSecondDigits");
    private static final List<String> STYLES = List.of("full", "long", "medium", "short");
    private static final List<String> TEXT = List.of("narrow", "short", "long");
    private static final List<String> NUMERIC = List.of("2-digit", "numeric");
    private static final Pattern OFFSET = Pattern.compile("([+-])(\\d{2})(?::?(\\d{2}))?");
    private static final Set<String> SHORT_ZONES = Set.of("EST", "MST", "HST");
    private static final String UTC = "UTC";
    private static final Set<String> UTC_ALIASES = Set.of("ETC/UTC", "ETC/UCT", "UCT", "ETC/GMT", "GMT", "ETC/GMT0",
            "GMT0", "ETC/GMT+0", "ETC/GMT-0", "GMT+0", "GMT-0", "ETC/UNIVERSAL", "UNIVERSAL", "ETC/ZULU", "ZULU",
            "ETC/GREENWICH", "GREENWICH");
    private static final int SECONDS_PER_MINUTE = 60;
    private static final int SECONDS_PER_HOUR = 3600;
    private static final int MAX_OFFSET_HOURS = 23;
    private static final int MAX_MINUTES = 59;
    private static final Map<String, String> ZONES = zones();

    record Zone(String id, ZoneId region, Integer offsetSeconds) {
    }

    private final String locale;
    private final Locale javaLocale;
    private final String numberingSystem;
    private final String calendar;
    private final Zone zone;
    private final String hourCycle;
    private final Map<String, String> components;
    private final boolean defaulted;
    private final String dateStyle;
    private final String timeStyle;
    private final DateTimeRenderer renderer;
    private JsValue boundFormat;

    private DateTimeFormatState(LocaleMatcher.Resolved resolved, Zone zone, String hourCycle,
            Map<String, String> components, boolean defaulted, String[] styles) {
        this.locale = resolved.locale();
        this.javaLocale = resolved.javaLocale();
        this.numberingSystem = resolved.value("nu");
        this.calendar = resolved.value("ca");
        this.zone = zone;
        this.hourCycle = hourCycle;
        this.components = components;
        this.defaulted = defaulted;
        this.dateStyle = styles[0];
        this.timeStyle = styles[1];
        this.renderer = new DateTimeRenderer(this, new NumberPatterns(resolved.dataLocale(), numberingSystem));
    }

    private static Map<String, String> zones() {
        final var zones = new TreeMap<String, String>();
        ZoneId.getAvailableZoneIds().forEach(id -> zones.put(asciiUpper(id), id));
        IntlData.zones().keySet().forEach(name -> zones.putIfAbsent(asciiUpper(name), name));
        SHORT_ZONES.forEach(id -> zones.put(id, id));
        return Map.copyOf(zones);
    }

    static DateTimeFormatState create(JsValue locales, JsValue rawOptions, String required, String defaults,
            InterpreterOps ops) {
        final var requested = LocaleMatcher.canonicalizeList(locales, ops);
        final var options = IntlOptions.coerce(rawOptions, ops);
        options.string("localeMatcher", LocaleMatcher.MATCHERS, "best fit");
        final var calendar = typeOption(options, "calendar");
        final var numbering = typeOption(options, "numberingSystem");
        final var hour12 = options.bool("hour12");
        final var hourCycleOption = options.string("hourCycle", List.of("h11", "h12", "h23", "h24"), null);
        final var optionValues = new LinkedHashMap<String, String>();
        if (calendar != null) {
            final var lower = calendar.toLowerCase(Locale.ROOT);
            optionValues.put("ca", LocaleAliases.keywordValue("ca", lower));
        }
        if (hour12 != null) {
            optionValues.put("hc", null);
        } else {
            putIfPresent(optionValues, "hc", hourCycleOption);
        }
        putIfPresent(optionValues, "nu", numbering);
        final var resolved = LocaleMatcher.resolve(requested, ops, List.of("ca", "hc", "nu"), optionValues,
                (key, found) -> switch (key) {
                    case "ca" -> List.of("gregory", "iso8601");
                    case "hc" -> Arrays.asList(null, "h11", "h12", "h23", "h24");
                    default -> NumberFormatState.numberingSystems(found);
                });
        final var zone = timeZone(options.raw("timeZone"), ops);
        final var components = new LinkedHashMap<String, String>();
        readComponents(options, components);
        options.string("formatMatcher", List.of("basic", "best fit"), "best fit");
        final var dateStyle = options.string("dateStyle", STYLES, null);
        final var timeStyle = options.string("timeStyle", STYLES, null);
        var defaulted = false;
        if (dateStyle != null || timeStyle != null) {
            if (!components.isEmpty()) {
                throw new TypeErrorException("Can't set option " + components.keySet().iterator().next()
                        + " when dateStyle or timeStyle is used");
            }
            if ("date".equals(required) && timeStyle != null || "time".equals(required) && dateStyle != null) {
                throw new TypeErrorException("Invalid option : dateStyle or timeStyle");
            }
        } else {
            defaulted = applyDefaults(components, required, defaults);
        }
        final var hourCycle = components.containsKey("hour") || timeStyle != null ? hourCycle(resolved, hour12) : null;
        return new DateTimeFormatState(resolved, zone, hourCycle, components, defaulted,
                new String[]{dateStyle, timeStyle});
    }

    private static void putIfPresent(Map<String, String> values, String key, String value) {
        if (value != null) {
            values.put(key, value.toLowerCase(Locale.ROOT));
        }
    }

    private static String typeOption(IntlOptions options, String property) {
        final var value = options.string(property, null, null);
        if (value != null && !NumberFormatState.TYPE.matcher(value).matches()) {
            throw new RangeErrorException("Invalid " + property + " : " + value);
        }
        return value;
    }

    private static void readComponents(IntlOptions options, Map<String, String> components) {
        component(components, "weekday", options.string("weekday", TEXT, null));
        component(components, "era", options.string("era", TEXT, null));
        component(components, "year", options.string("year", NUMERIC, null));
        component(components, "month",
                options.string("month", List.of("2-digit", "numeric", "narrow", "short", "long"), null));
        component(components, "day", options.string("day", NUMERIC, null));
        component(components, "dayPeriod", options.string("dayPeriod", TEXT, null));
        component(components, "hour", options.string("hour", NUMERIC, null));
        component(components, "minute", options.string("minute", NUMERIC, null));
        component(components, "second", options.string("second", NUMERIC, null));
        final var fraction = options.number("fractionalSecondDigits", 3, null);
        component(components, "fractionalSecondDigits", fraction == null ? null : fraction.toString());
        component(components, "timeZoneName", options.string("timeZoneName",
                List.of("short", "long", "shortOffset", "longOffset", "shortGeneric", "longGeneric"), null));
    }

    private static void component(Map<String, String> values, String key, String value) {
        if (value != null) {
            values.put(key, value);
        }
    }

    private static boolean applyDefaults(Map<String, String> components, String required, String defaults) {
        final var relevant = switch (required) {
            case "date" -> DATE_FIELDS;
            case "time" -> TIME_FIELDS;
            default -> List.of("weekday", "year", "month", "day", "dayPeriod", "hour", "minute", "second",
                    "fractionalSecondDigits");
        };
        if (relevant.stream().anyMatch(components::containsKey)) {
            return false;
        }
        if ("date".equals(defaults) || "all".equals(defaults)) {
            components.put("year", "numeric");
            components.put("month", "numeric");
            components.put("day", "numeric");
        }
        if ("time".equals(defaults) || "all".equals(defaults)) {
            components.put("hour", "numeric");
            components.put("minute", "numeric");
            components.put("second", "numeric");
        }
        return true;
    }

    private static String hourCycle(LocaleMatcher.Resolved resolved, Boolean hour12) {
        if (hour12 != null) {
            return hour12 ? twelveHourCycle(resolved.javaLocale()) : "h23";
        }
        final var requested = resolved.value("hc");
        return requested == null ? DateTimePatterns.defaultHourCycle(resolved.javaLocale()) : requested;
    }

    private static String twelveHourCycle(Locale locale) {
        var region = locale.getCountry();
        if (region.isEmpty()) {
            final var likely = IntlData.likely(locale.getLanguage());
            region = likely == null ? "001" : likely.substring(likely.lastIndexOf('-') + 1);
        }
        final var allowed = IntlData.allowedHours(region);
        if (allowed != null) {
            for (final var hour : allowed.split(" ")) {
                if (hour.startsWith("K")) {
                    return "h11";
                }
                if (hour.startsWith("h")) {
                    return "h12";
                }
            }
        }
        return "h12";
    }

    static Zone timeZone(JsValue raw, InterpreterOps ops) {
        if (raw == null || raw instanceof JsUndefined) {
            final var id = InterpreterOps.timeZone(ops).getId();
            return canonicalZone("Z".equals(id) || UTC_ALIASES.contains(asciiUpper(id)) ? UTC : id);
        }
        return canonicalZone(JsCoercion.toStr(raw, ops));
    }

    private static Zone canonicalZone(String name) {
        final var offset = OFFSET.matcher(name);
        if (offset.matches()) {
            final var hours = Integer.parseInt(offset.group(2));
            final var minutes = offset.group(3) == null ? 0 : Integer.parseInt(offset.group(3));
            if (hours > MAX_OFFSET_HOURS || minutes > MAX_MINUTES) {
                throw new RangeErrorException("Invalid time zone specified: " + name);
            }
            final var seconds = (hours * SECONDS_PER_HOUR + minutes * SECONDS_PER_MINUTE)
                    * ("-".equals(offset.group(1)) ? -1 : 1);
            final var sign = seconds < 0 ? "-" : "+";
            return new Zone(sign + offset.group(2) + ":" + (offset.group(3) == null ? "00" : offset.group(3)), null,
                    seconds);
        }
        final var id = ZONES.get(asciiUpper(name));
        if (id == null) {
            throw new RangeErrorException("Invalid time zone specified: " + name);
        }
        return new Zone(id, region(id), null);
    }

    private static ZoneId region(String id) {
        if (SHORT_ZONES.contains(id)) {
            return ZoneId.of(id, ZoneId.SHORT_IDS);
        }
        if (ZoneId.getAvailableZoneIds().contains(id)) {
            return ZoneId.of(id);
        }
        return ZoneId.of(IntlData.zones().get(id));
    }

    static List<String> canonicalZones() {
        final var available = ZoneId.getAvailableZoneIds();
        return IntlData.zones().values().stream().distinct()
                .filter(id -> UTC.equals(id) || available.contains(id) && !id.equals("Etc/GMT")).sorted().toList();
    }

    private static String asciiUpper(String text) {
        final var upper = new StringBuilder(text.length());
        for (var index = 0; index < text.length(); index++) {
            final var c = text.charAt(index);
            upper.append(c >= 'a' && c <= 'z' ? (char) (c - ('a' - 'A')) : c);
        }
        return upper.toString();
    }

    public static String toLocaleString(double time, String required, String defaults, JsValue locales, JsValue options,
            InterpreterOps ops) {
        return Part.join(create(locales, options, required, defaults, ops).renderer.parts(timeClip(time)));
    }

    public static String toLocaleString(JsValue temporal, JsValue locales, JsValue options, InterpreterOps ops) {
        final var format = create(locales, options, "any", "all", ops);
        return Part.join(format.renderer.partsOfTemporal(temporal));
    }

    static double timeClip(double time) {
        if (!Double.isFinite(time) || Math.abs(time) > 8.64e15) {
            throw new RangeErrorException("Invalid time value");
        }
        return time;
    }

    DateTimeRenderer renderer() {
        return renderer;
    }

    Locale javaLocale() {
        return javaLocale;
    }

    Zone zone() {
        return zone;
    }

    String hourCycle() {
        return hourCycle;
    }

    Map<String, String> components() {
        return components;
    }

    boolean defaulted() {
        return defaulted;
    }

    String dateStyle() {
        return dateStyle;
    }

    String timeStyle() {
        return timeStyle;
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
        options.put("calendar", new JsString(calendar));
        options.put("numberingSystem", new JsString(numberingSystem));
        options.put("timeZone", new JsString(zone.id()));
        if (hourCycle != null) {
            options.put("hourCycle", new JsString(hourCycle));
            options.put("hour12", JsBoolean.of("h11".equals(hourCycle) || "h12".equals(hourCycle)));
        }
        for (final var field : List.of("weekday", "era", "year", "month", "day", "dayPeriod", "hour", "minute",
                "second", "fractionalSecondDigits", "timeZoneName")) {
            final var value = components.get(field);
            if (value != null) {
                options.put(field,
                        "fractionalSecondDigits".equals(field)
                                ? new JsNumber(Integer.parseInt(value))
                                : new JsString(value));
            }
        }
        if (dateStyle != null) {
            options.put("dateStyle", new JsString(dateStyle));
        }
        if (timeStyle != null) {
            options.put("timeStyle", new JsString(timeStyle));
        }
        return options;
    }
}
