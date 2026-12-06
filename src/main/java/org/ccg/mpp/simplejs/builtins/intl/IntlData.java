package org.ccg.mpp.simplejs.builtins.intl;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

final class IntlData {
    static final String ROOT = "und";
    private static final String FOLDER = "/simplejs/intl/";
    private static final int SCRIPT_LENGTH = 4;
    private static final Map<String, String> WIDER = Map.of("narrow", "short", "short", "long");
    private static final Core CORE = new Core();
    private static final Map<String, Map<String, String>> LANGUAGES = new ConcurrentHashMap<>();

    private IntlData() {
    }

    private static final class Core {
        private final Map<String, Map<String, PluralRuleSet>> plurals = new HashMap<>();
        private final Map<String, String> ranges = new HashMap<>();
        private final Map<String, String> parents = new HashMap<>();
        private final Map<String, Map<String, String>> aliases = new HashMap<>();
        private final Map<String, String> digits = new HashMap<>();
        private final Map<String, String> likely = new HashMap<>();
        private final Map<String, String> hours = new HashMap<>();
        private final Map<String, String> valueAliases = new HashMap<>();
        private final Map<String, String> transformAliases = new HashMap<>();
        private final Map<String, String> zones = new HashMap<>();
        private boolean loaded;

        private synchronized Core ready() {
            if (!loaded) {
                final var cardinal = new HashMap<String, Map<String, String>>();
                final var ordinal = new HashMap<String, Map<String, String>>();
                for (final var fields : read("core")) {
                    switch (fields[0]) {
                        case "plural" -> ("ordinal".equals(fields[1]) ? ordinal : cardinal)
                                .computeIfAbsent(fields[2], _ -> new HashMap<>()).put(fields[3], fields[4]);
                        case "range" -> ranges.put(fields[1] + '\t' + fields[2] + '\t' + fields[3], fields[4]);
                        case "parent" -> parents.put(fields[1], fields[2]);
                        case "alias" ->
                            aliases.computeIfAbsent(fields[1], _ -> new HashMap<>()).put(fields[2], fields[3]);
                        case "digits" -> digits.put(fields[1], fields[2]);
                        case "likely" -> likely.put(fields[1], fields[2]);
                        case "hours" -> hours.put(fields[1], fields[2]);
                        case "ualias" -> valueAliases.put(fields[1] + '\t' + fields[2], fields[3]);
                        case "talias" -> transformAliases.put(fields[1] + '\t' + fields[2], fields[3]);
                        case "zone" -> zones.put(fields[1], fields[2]);
                        default -> throw new IllegalStateException("unknown Intl data line " + fields[0]);
                    }
                }
                plurals.put("cardinal", compile(cardinal));
                plurals.put("ordinal", compile(ordinal));
                loaded = true;
            }
            return this;
        }

        private static Map<String, PluralRuleSet> compile(Map<String, Map<String, String>> rules) {
            final var compiled = new HashMap<String, PluralRuleSet>();
            rules.forEach((locale, categories) -> compiled.put(locale, PluralRuleSet.parse(categories)));
            return compiled;
        }
    }

    static Map<String, String> languageAliases() {
        return Map.copyOf(CORE.ready().aliases.getOrDefault("language", Map.of()));
    }

    static String alias(String kind, String key) {
        return CORE.ready().aliases.getOrDefault(kind, Map.of()).get(key);
    }

    static String digits(String numberingSystem) {
        return CORE.ready().digits.get(numberingSystem);
    }

    static java.util.Set<String> numberingSystems() {
        return java.util.Set.copyOf(CORE.ready().digits.keySet());
    }

    static String valueAlias(String key, String value) {
        return CORE.ready().valueAliases.get(key + '\t' + value);
    }

    static String transformAlias(String key, String value) {
        return CORE.ready().transformAliases.get(key + '\t' + value);
    }

    static Map<String, String> zones() {
        return Map.copyOf(CORE.ready().zones);
    }

    static String likely(String tag) {
        return CORE.ready().likely.get(tag);
    }

    static String allowedHours(String region) {
        final var core = CORE.ready();
        return core.hours.getOrDefault(region, core.hours.get("001"));
    }

    static String misc(String locale, String key) {
        for (final var link : chain(locale)) {
            final var value = table(link).get("misc\t" + link + '\t' + key);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    static String withLikelyScript(String locale) {
        final var subtags = locale.split("-");
        if (subtags.length < 2 || subtags[1].length() == SCRIPT_LENGTH) {
            return locale;
        }
        final var target = likely(subtags[0] + '-' + subtags[1]);
        if (target == null) {
            return locale;
        }
        final var script = target.split("-")[1];
        return subtags[0] + '-' + script + locale.substring(subtags[0].length());
    }

    static List<String> chain(String locale) {
        final var core = CORE.ready();
        final var chain = new ArrayList<String>();
        var current = withLikelyScript(locale);
        while (current != null) {
            chain.add(current);
            current = parentOf(current, core);
        }
        return chain;
    }

    private static String parentOf(String locale, Core core) {
        final var explicit = core.parents.get(locale);
        if (explicit != null) {
            return explicit;
        }
        final var dash = locale.lastIndexOf('-');
        if (dash > 0) {
            return locale.substring(0, dash);
        }
        return ROOT.equals(locale) ? null : ROOT;
    }

    static PluralRuleSet plurals(String locale, boolean ordinal) {
        final var table = CORE.ready().plurals.get(ordinal ? "ordinal" : "cardinal");
        var current = locale;
        while (current != null) {
            final var rules = table.get(current);
            if (rules != null) {
                return rules;
            }
            final var dash = current.lastIndexOf('-');
            current = dash > 0 ? current.substring(0, dash) : null;
        }
        return PluralRuleSet.OTHER_ONLY;
    }

    static String pluralRange(String locale, String start, String end) {
        final var ranges = CORE.ready().ranges;
        var current = locale;
        while (current != null) {
            final var result = ranges.get(current + '\t' + start + '\t' + end);
            if (result != null) {
                return result;
            }
            final var dash = current.lastIndexOf('-');
            current = dash > 0 ? current.substring(0, dash) : null;
        }
        return end;
    }

    static String relative(String locale, String unit, String width, String key) {
        return resolve(locale, "rel", unit, width, key);
    }

    static String unit(String locale, String unit, String width, String key) {
        return resolve(locale, "unit", unit, width, key);
    }

    static int grouping(String locale, String key, int fallback) {
        for (final var link : chain(locale)) {
            final var value = table(link).get("group\t" + link + "\t" + key);
            if (value != null) {
                return Integer.parseInt(value);
            }
        }
        return fallback;
    }

    private static String resolve(String locale, String kind, String name, String width, String key) {
        final var chain = chain(locale);
        var currentWidth = width;
        while (currentWidth != null) {
            for (final var link : chain) {
                final var value = table(link).get(kind + '\t' + link + '\t' + name + '\t' + currentWidth + '\t' + key);
                if (value != null) {
                    return value;
                }
            }
            currentWidth = WIDER.get(currentWidth);
        }
        return null;
    }

    private static Map<String, String> table(String locale) {
        final var dash = locale.indexOf('-');
        final var language = (dash > 0 ? locale.substring(0, dash) : locale).toLowerCase(Locale.ROOT);
        return LANGUAGES.computeIfAbsent(language, IntlData::loadLanguage);
    }

    private static Map<String, String> loadLanguage(String language) {
        final var entries = new HashMap<String, String>();
        if (IntlData.class.getResource(FOLDER + language + ".txt") == null) {
            return Map.of();
        }
        for (final var fields : read(language)) {
            final var last = fields.length - 1;
            entries.put(String.join("\t", java.util.Arrays.copyOf(fields, last)), fields[last]);
        }
        return Map.copyOf(entries);
    }

    private static List<String[]> read(String name) {
        final var resource = IntlData.class.getResourceAsStream(FOLDER + name + ".txt");
        if (resource == null) {
            throw new IllegalStateException("missing Intl resource " + name);
        }
        final var lines = new ArrayList<String[]>();
        try (var reader = new BufferedReader(new InputStreamReader(resource, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isEmpty() && line.charAt(0) != '#') {
                    lines.add(line.split("\t", -1));
                }
            }
        } catch (IOException unreadable) {
            throw new IllegalStateException("unreadable Intl resource " + name, unreadable);
        }
        return lines;
    }
}
