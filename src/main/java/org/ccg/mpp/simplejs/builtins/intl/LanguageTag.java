package org.ccg.mpp.simplejs.builtins.intl;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;

final class LanguageTag {
    private static final int SCRIPT_LENGTH = 4;
    private static final int MIN_LONG_LANGUAGE = 5;
    private static final int MAX_SUBTAG = 8;
    private static final int MIN_TYPE = 3;

    private String language;
    private String script;
    private String region;
    private final List<String> variants = new ArrayList<>();
    private final List<String> attributes = new ArrayList<>();
    private final Map<String, String> keywords = new TreeMap<>();
    private LanguageTag transformedLanguage;
    private final Map<String, String> transformedFields = new TreeMap<>();
    private boolean transformed;
    private final Map<Character, String> others = new TreeMap<>();
    private String privateUse;

    private LanguageTag() {
    }

    static LanguageTag parse(String tag) {
        final var subtags = tag.split("-", -1);
        final var parsed = new LanguageTag();
        var index = parsed.parseLanguageId(subtags, 0, tag);
        final var seenSingletons = new HashSet<Character>();
        while (index < subtags.length) {
            final var singleton = subtags[index].toLowerCase(Locale.ROOT);
            if (singleton.length() != 1 || !seenSingletons.add(singleton.charAt(0)) && !"x".equals(singleton)) {
                throw invalid(tag);
            }
            index = switch (singleton.charAt(0)) {
                case 'u' -> parsed.parseUnicode(subtags, index + 1, tag);
                case 't' -> parsed.parseTransformed(subtags, index + 1, tag);
                case 'x' -> parsed.parsePrivateUse(subtags, index + 1, tag);
                default -> parsed.parseOther(singleton.charAt(0), subtags, index + 1, tag);
            };
        }
        return parsed;
    }

    static boolean isWellFormed(String tag) {
        try {
            parse(tag);
            return true;
        } catch (RangeErrorException e) {
            return false;
        }
    }

    static String canonicalize(String tag) {
        final var parsed = parse(tag);
        LocaleAliases.apply(parsed);
        parsed.keywords.replaceAll(LocaleAliases::keywordValue);
        if (parsed.transformedLanguage != null) {
            LocaleAliases.apply(parsed.transformedLanguage);
        }
        parsed.transformedFields.replaceAll((key, value) -> {
            final var alias = IntlData.transformAlias(key, value);
            return alias == null ? value : alias;
        });
        return parsed.toString();
    }

    static RangeErrorException invalid(String tag) {
        return new RangeErrorException("Incorrect locale information provided: " + tag);
    }

    private int parseLanguageId(String[] subtags, int start, String tag) {
        var index = start;
        if (index >= subtags.length || !isLanguage(subtags[index])) {
            throw invalid(tag);
        }
        language = subtags[index++].toLowerCase(Locale.ROOT);
        if (index < subtags.length && subtags[index].length() == SCRIPT_LENGTH && isAlpha(subtags[index])) {
            script = title(subtags[index++]);
        }
        if (index < subtags.length && isRegion(subtags[index])) {
            region = subtags[index++].toUpperCase(Locale.ROOT);
        }
        while (index < subtags.length && isVariant(subtags[index])) {
            final var variant = subtags[index++].toLowerCase(Locale.ROOT);
            if (variants.contains(variant)) {
                throw invalid(tag);
            }
            variants.add(variant);
        }
        return index;
    }

    private int parseUnicode(String[] subtags, int start, String tag) {
        var index = start;
        while (index < subtags.length && isAlphanum(subtags[index], MIN_TYPE, MAX_SUBTAG)) {
            attributes.add(subtags[index++].toLowerCase(Locale.ROOT));
        }
        while (index < subtags.length && isKey(subtags[index])) {
            final var key = subtags[index++].toLowerCase(Locale.ROOT);
            final var type = new StringBuilder();
            while (index < subtags.length && isAlphanum(subtags[index], MIN_TYPE, MAX_SUBTAG)) {
                type.append(type.isEmpty() ? "" : "-").append(subtags[index++].toLowerCase(Locale.ROOT));
            }
            keywords.putIfAbsent(key, type.toString());
        }
        if (index == start) {
            throw invalid(tag);
        }
        return index;
    }

    private int parseTransformed(String[] subtags, int start, String tag) {
        var index = start;
        if (index < subtags.length && isLanguage(subtags[index])) {
            transformedLanguage = new LanguageTag();
            index = transformedLanguage.parseLanguageId(subtags, index, tag);
            transformedLanguage.variants.sort(null);
        }
        final var fields = new TreeMap<String, String>();
        while (index < subtags.length && isTKey(subtags[index])) {
            final var key = subtags[index++].toLowerCase(Locale.ROOT);
            final var value = new StringBuilder();
            while (index < subtags.length && isAlphanum(subtags[index], MIN_TYPE, MAX_SUBTAG)) {
                value.append(value.isEmpty() ? "" : "-").append(subtags[index++].toLowerCase(Locale.ROOT));
            }
            if (value.isEmpty() || fields.containsKey(key)) {
                throw invalid(tag);
            }
            fields.put(key, value.toString());
        }
        if (index == start) {
            throw invalid(tag);
        }
        transformedFields.putAll(fields);
        transformed = true;
        return index;
    }

    private int parsePrivateUse(String[] subtags, int start, String tag) {
        var index = start;
        final var text = new StringBuilder();
        while (index < subtags.length && isAlphanum(subtags[index], 1, MAX_SUBTAG)) {
            text.append(text.isEmpty() ? "" : "-").append(subtags[index++].toLowerCase(Locale.ROOT));
        }
        if (text.isEmpty() || index < subtags.length) {
            throw invalid(tag);
        }
        privateUse = text.toString();
        return index;
    }

    private int parseOther(char singleton, String[] subtags, int start, String tag) {
        if (!Character.isLetterOrDigit(singleton)) {
            throw invalid(tag);
        }
        var index = start;
        final var text = new StringBuilder();
        while (index < subtags.length && isAlphanum(subtags[index], 2, MAX_SUBTAG)) {
            text.append(text.isEmpty() ? "" : "-").append(subtags[index++].toLowerCase(Locale.ROOT));
        }
        if (text.isEmpty()) {
            throw invalid(tag);
        }
        others.put(singleton, text.toString());
        return index;
    }

    LanguageTag withoutUnicodeExtension() {
        attributes.clear();
        keywords.clear();
        return this;
    }

    String languageId() {
        final var id = new StringBuilder(language);
        if (script != null) {
            id.append('-').append(script);
        }
        if (region != null) {
            id.append('-').append(region);
        }
        variants.forEach(variant -> id.append('-').append(variant));
        return id.toString();
    }

    String language() {
        return language;
    }

    void setLanguage(String language) {
        this.language = language;
    }

    String script() {
        return script;
    }

    void setScript(String script) {
        this.script = script;
    }

    String region() {
        return region;
    }

    void setRegion(String region) {
        this.region = region;
    }

    List<String> variants() {
        return variants;
    }

    Map<String, String> keywords() {
        return keywords;
    }

    @Override
    public String toString() {
        final var text = new StringBuilder(languageId());
        final var extensions = new TreeMap<>(others);
        if (transformed) {
            final var language = transformedLanguage == null
                    ? ""
                    : transformedLanguage.languageId().toLowerCase(Locale.ROOT);
            final var joined = new StringBuilder();
            transformedFields.forEach(
                    (key, value) -> joined.append(joined.isEmpty() ? "" : "-").append(key).append('-').append(value));
            final var fields = joined.toString();
            extensions.put('t', language.isEmpty() || fields.isEmpty() ? language + fields : language + "-" + fields);
        }
        if (!attributes.isEmpty() || !keywords.isEmpty()) {
            extensions.put('u', unicodeExtension());
        }
        extensions.forEach((singleton, body) -> text.append('-').append(singleton).append('-').append(body));
        if (privateUse != null) {
            text.append("-x-").append(privateUse);
        }
        return text.toString();
    }

    private String unicodeExtension() {
        final var body = new StringBuilder(String.join("-", attributes));
        keywords.forEach((key, value) -> {
            body.append(body.isEmpty() ? "" : "-").append(key);
            if (!value.isEmpty() && !"true".equals(value)) {
                body.append('-').append(value);
            }
        });
        return body.toString();
    }

    private static boolean isLanguage(String subtag) {
        final var length = subtag.length();
        return isAlpha(subtag)
                && (length == 2 || length == MIN_TYPE || length >= MIN_LONG_LANGUAGE && length <= MAX_SUBTAG);
    }

    private static boolean isRegion(String subtag) {
        return subtag.length() == 2 && isAlpha(subtag)
                || subtag.length() == MIN_TYPE && subtag.chars().allMatch(c -> c >= '0' && c <= '9');
    }

    private static boolean isVariant(String subtag) {
        return isAlphanum(subtag, MIN_LONG_LANGUAGE, MAX_SUBTAG)
                || subtag.length() == SCRIPT_LENGTH && Character.isDigit(subtag.charAt(0)) && isAlphanum(subtag, 4, 4);
    }

    private static boolean isKey(String subtag) {
        return subtag.length() == 2 && isAlphanumChar(subtag.charAt(0)) && isAlphaChar(subtag.charAt(1));
    }

    private static boolean isTKey(String subtag) {
        return subtag.length() == 2 && isAlphaChar(subtag.charAt(0)) && subtag.charAt(1) >= '0'
                && subtag.charAt(1) <= '9';
    }

    private static boolean isAlpha(String subtag) {
        return !subtag.isEmpty() && subtag.chars().allMatch(c -> isAlphaChar((char) c));
    }

    private static boolean isAlphanum(String subtag, int min, int max) {
        return subtag.length() >= min && subtag.length() <= max
                && subtag.chars().allMatch(c -> isAlphanumChar((char) c));
    }

    private static boolean isAlphaChar(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
    }

    private static boolean isAlphanumChar(char c) {
        return isAlphaChar(c) || c >= '0' && c <= '9';
    }

    private static String title(String subtag) {
        final var lower = subtag.toLowerCase(Locale.ROOT);
        return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }
}
