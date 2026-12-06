package org.ccg.mpp.simplejs.builtins.intl;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.ccg.mpp.simplejs.builtins.ArrayBuiltins;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class LocaleMatcher {
    static final List<String> MATCHERS = List.of("lookup", "best fit");
    private static final String FALLBACK_LOCALE = "en";
    private static final Set<String> AVAILABLE = available();

    private LocaleMatcher() {
    }

    record Resolved(String locale, String dataLocale, Map<String, String> values) {
        Locale javaLocale() {
            return Locale.forLanguageTag(dataLocale);
        }

        String value(String key) {
            return values.get(key);
        }
    }

    private static Set<String> available() {
        return Stream.of(Locale.getAvailableLocales()).filter(locale -> !Locale.ROOT.equals(locale))
                .map(Locale::toLanguageTag).filter(tag -> !tag.contains("-x-") && !tag.contains("-u-"))
                .filter(LanguageTag::isWellFormed).map(LanguageTag::canonicalize)
                .collect(Collectors.toUnmodifiableSet());
    }

    static List<String> canonicalizeList(JsValue locales, InterpreterOps ops) {
        final var seen = new ArrayList<String>();
        switch (locales) {
            case null -> {
                return seen;
            }
            case JsUndefined _ -> {
                return seen;
            }
            case JsString single -> {
                seen.add(canonical(single.getValue()));
                return seen;
            }
            case JsNull _ -> throw new TypeErrorException("Cannot convert null to a locale list");
            default -> {
            }
        }
        final var isObject = JsCoercion.isObject(locales);
        final var length = ArrayBuiltins.toLength(ops.getMember(locales, new JsString("length")), ops);
        for (long index = 0; index < length; index++) {
            final var key = new JsString(Long.toString(index));
            if (isObject && !ops.has(locales, key)) {
                continue;
            }
            final var element = ops.getMember(locales, key);
            if (!(element instanceof JsString) && !(element instanceof JsObject)) {
                throw new TypeErrorException("Locale list elements must be strings or objects");
            }
            final var tag = canonical(JsCoercion.toStr(element, ops));
            if (!seen.contains(tag)) {
                seen.add(tag);
            }
            InterpreterOps.pace(ops, index);
        }
        return seen;
    }

    private static String canonical(String tag) {
        if (!LanguageTag.isWellFormed(tag)) {
            throw new RangeErrorException("Incorrect locale information provided: " + tag);
        }
        return LanguageTag.canonicalize(tag);
    }

    private static final Map<String, Locale> CASE_LOCALES = Map.of("tr", Locale.forLanguageTag("tr"), "az",
            Locale.forLanguageTag("az"), "lt", Locale.forLanguageTag("lt"));

    public static Locale caseMappingLocale(JsValue locales, InterpreterOps ops) {
        final var requested = canonicalizeList(locales, ops);
        final var tag = requested.isEmpty() ? defaultLocale(ops) : requested.getFirst();
        final var language = LanguageTag.parse(tag).language();
        return CASE_LOCALES.getOrDefault(language, Locale.ROOT);
    }

    static String defaultLocale(InterpreterOps ops) {
        final var configured = InterpreterOps.locale(ops).toLanguageTag();
        if (LanguageTag.isWellFormed(configured)) {
            final var match = bestAvailable(withoutUnicodeExtension(LanguageTag.canonicalize(configured)));
            if (match != null) {
                return match;
            }
        }
        return FALLBACK_LOCALE;
    }

    static String bestAvailable(String locale) {
        var candidate = locale;
        while (true) {
            if (AVAILABLE.contains(candidate)) {
                return candidate;
            }
            var position = candidate.lastIndexOf('-');
            if (position < 0) {
                return null;
            }
            if (position >= 2 && candidate.charAt(position - 2) == '-') {
                position -= 2;
            }
            candidate = candidate.substring(0, position);
        }
    }

    static List<String> supported(List<String> requested) {
        final var supported = new ArrayList<String>();
        for (final var locale : requested) {
            if (bestAvailable(withoutUnicodeExtension(locale)) != null) {
                supported.add(locale);
            }
        }
        return supported;
    }

    static String withoutUnicodeExtension(String locale) {
        return LanguageTag.parse(locale).withoutUnicodeExtension().toString();
    }

    static Resolved resolve(List<String> requested, InterpreterOps ops, List<String> keys,
            Map<String, String> optionValues, BiFunction<String, String, List<String>> keyValues) {
        String found = null;
        Map<String, String> keywords = Map.of();
        for (final var locale : requested) {
            final var match = bestAvailable(withoutUnicodeExtension(locale));
            if (match != null) {
                found = match;
                keywords = LanguageTag.parse(locale).keywords();
                break;
            }
        }
        if (found == null) {
            found = defaultLocale(ops);
        }
        final var values = new HashMap<String, String>();
        final var additions = new LinkedHashMap<String, String>();
        for (final var key : keys) {
            final var supportedValues = keyValues.apply(key, found);
            var value = supportedValues.isEmpty() ? null : supportedValues.getFirst();
            String addition = null;
            if (keywords.containsKey(key)) {
                final var requestedValue = keywords.get(key).isEmpty() ? "true" : keywords.get(key);
                if (supportedValues.contains(requestedValue)) {
                    value = requestedValue;
                    addition = requestedValue;
                }
            }
            if (optionValues.containsKey(key)) {
                final var optionValue = optionValues.get(key);
                if (supportedValues.contains(optionValue) && !java.util.Objects.equals(optionValue, value)) {
                    value = optionValue;
                    addition = null;
                }
            }
            values.put(key, value);
            if (addition != null) {
                additions.put(key, addition);
            }
        }
        var locale = found;
        if (!additions.isEmpty()) {
            final var extension = new StringBuilder(found).append("-u");
            additions.forEach(
                    (key, value) -> extension.append('-').append(key).append("true".equals(value) ? "" : "-" + value));
            locale = LanguageTag.canonicalize(extension.toString());
        }
        return new Resolved(locale, found, values);
    }
}
