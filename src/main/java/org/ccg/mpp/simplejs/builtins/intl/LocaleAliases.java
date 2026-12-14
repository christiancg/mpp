package org.ccg.mpp.simplejs.builtins.intl;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;

final class LocaleAliases {
    private static final int MAX_ROUNDS = 8;
    private static final List<Rule> RULES = rules();

    private record Rule(LanguageTag source, LanguageTag replacement) {
        boolean matches(LanguageTag tag) {
            return (IntlData.ROOT.equals(source.language()) || source.language().equals(tag.language()))
                    && (source.script() == null || source.script().equals(tag.script()))
                    && (source.region() == null || source.region().equals(tag.region()))
                    && new HashSet<>(tag.variants()).containsAll(source.variants());
        }

        void apply(LanguageTag tag) {
            if (!IntlData.ROOT.equals(replacement.language())) {
                tag.setLanguage(replacement.language());
            }
            if (source().script() != null || tag.script() == null) {
                tag.setScript(replacement.script());
            }
            if (source().region() != null || tag.region() == null) {
                tag.setRegion(replacement.region());
            }
            tag.variants().removeAll(source.variants());
            replacement.variants().stream().filter(variant -> !tag.variants().contains(variant))
                    .forEach(tag.variants()::add);
        }
    }

    private LocaleAliases() {
    }

    private static List<Rule> rules() {
        final var rules = new ArrayList<Rule>();
        IntlData.languageAliases().forEach((source, replacement) -> {
            if (LanguageTag.isWellFormed(source) && LanguageTag.isWellFormed(replacement)) {
                rules.add(new Rule(LanguageTag.parse(source), LanguageTag.parse(replacement)));
            }
        });
        rules.sort(Comparator.<Rule>comparingInt(rule -> -rule.source().variants().size())
                .thenComparing(rule -> rule.source().region() == null)
                .thenComparing(rule -> rule.source().script() == null)
                .thenComparing(rule -> IntlData.ROOT.equals(rule.source().language()))
                .thenComparing(rule -> rule.source().toString()));
        return List.copyOf(rules);
    }

    static void apply(LanguageTag tag) {
        for (var round = 0; round < MAX_ROUNDS && applyOnce(tag); round++) {
            tag.variants().sort(null);
        }
        tag.variants().sort(null);
    }

    private static boolean applyOnce(LanguageTag tag) {
        for (final var rule : RULES) {
            if (rule.matches(tag)) {
                final var before = tag.languageId();
                rule.apply(tag);
                if (!before.equals(tag.languageId())) {
                    return true;
                }
            }
        }
        if (tag.script() != null) {
            final var replacement = IntlData.alias("script", tag.script());
            if (replacement != null) {
                tag.setScript(replacement);
                return true;
            }
        }
        if (tag.region() != null) {
            final var replacement = IntlData.alias("region", tag.region());
            if (replacement != null) {
                tag.setRegion(regionFor(tag, replacement.split(" ")));
                return true;
            }
        }
        for (final var variant : List.copyOf(tag.variants())) {
            final var replacement = IntlData.alias("variant", variant);
            if (replacement != null) {
                tag.variants().set(tag.variants().indexOf(variant), replacement);
                return true;
            }
        }
        return false;
    }

    private static String regionFor(LanguageTag tag, String[] candidates) {
        var likely = tag.script() == null ? null : IntlData.likely(tag.language() + '-' + tag.script());
        if (likely == null) {
            likely = IntlData.ROOT.equals(tag.language()) && tag.script() != null
                    ? IntlData.likely(IntlData.ROOT + '-' + tag.script())
                    : IntlData.likely(tag.language());
        }
        if (likely != null && candidates.length > 1) {
            final var parts = likely.split("-");
            final var region = parts[parts.length - 1];
            for (final var candidate : candidates) {
                if (candidate.equals(region)) {
                    return candidate;
                }
            }
        }
        return candidates[0];
    }

    static String keywordValue(String key, String value) {
        if ("rg".equals(key) || "sd".equals(key)) {
            final var subdivision = IntlData.alias("subdivision", value);
            return subdivision == null ? value : subdivision;
        }
        final var alias = IntlData.valueAlias(key, value);
        return alias == null ? value : alias;
    }
}
