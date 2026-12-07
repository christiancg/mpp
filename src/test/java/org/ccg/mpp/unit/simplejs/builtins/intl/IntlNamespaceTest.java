package org.ccg.mpp.unit.simplejs.builtins.intl;

import static org.ccg.mpp.unit.simplejs.builtins.intl.IntlScripts.assertEval;
import static org.ccg.mpp.unit.simplejs.builtins.intl.IntlScripts.error;
import static org.ccg.mpp.unit.simplejs.builtins.intl.IntlScripts.eval;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.junit.jupiter.api.Test;

public class IntlNamespaceTest {

    @Test
    public void test_get_canonical_locales_applies_cldr_aliases() {
        assertEval("en-US|zh-Hant-TW|he|hy-AM|hy|ja-Latn-alalc97|sl-t-sl-1994-biske-rozaj|sr-Latn|bzs|jbo|zh", """
                Intl.getCanonicalLocales(['EN-us', 'zh-hant-tw', 'iw', 'hy-SU', 'hy-arevela', 'ja-Latn-hepburn-heploc',
                    'sl-t-sl-rozaj-biske-1994', 'sh', 'sgn-BR', 'art-lojban', 'zh-guoyu']).join('|')""");
        assertEval(
                "und-u-ca-ethioaa|und-u-ks-level1|und-u-ms-uksystem|und-u-rg-no50|und-u-tz-cnsha|und-u-kb|"
                        + "und-Latn-t-und-hani-m0-prprname|und-Armn-AM|de-DE-1996|en-a-bb-x-private",
                """
                        Intl.getCanonicalLocales(['und-u-ca-ethiopic-amete-alem', 'und-u-ks-primary', 'und-u-ms-imperial',
                            'und-u-rg-no23', 'und-u-tz-cnckg', 'und-u-kb-yes', 'und-Latn-t-und-hani-m0-names', 'und-Armn-SU',
                            'de-DE-1996', 'EN-A-BB-X-PRIVATE']).join('|')""");
        assertEval("en,de", "Intl.getCanonicalLocales(['en', 'EN', 'de']).join()");
        assertEval("0", "Intl.getCanonicalLocales().length");
        for (final var tag : new String[]{"", "en_US", "en-", "x-only", "i-klingon", "en-u", "en-t", "en-a",
                "de-1996-1996", "en-u-ca-gregory-u-nu-latn", "123", "en-US-a-bb-a-cc"}) {
            error(RangeErrorException.class, "Intl.getCanonicalLocales('" + tag + "')");
        }
        error(TypeErrorException.class, "Intl.getCanonicalLocales([5])");
        error(TypeErrorException.class, "Intl.getCanonicalLocales(null)");
    }

    @Test
    public void test_supported_values_and_locales() {
        assertEval("gregory,iso8601|true|true|true|45|false|true", """
                [Intl.supportedValuesOf('calendar').join(), Intl.supportedValuesOf('currency').includes('EUR'),
                 Intl.supportedValuesOf('numberingSystem').includes('thai'),
                 Intl.supportedValuesOf('timeZone').includes('Europe/Madrid'),
                 Intl.supportedValuesOf('unit').length, Intl.supportedValuesOf('timeZone').includes('Etc/GMT'),
                 Intl.supportedValuesOf('collation').length === 0].join('|')""");
        error(RangeErrorException.class, "Intl.supportedValuesOf('colour')");
        assertEval("en-US,fr|de|en", """
                [Intl.NumberFormat.supportedLocalesOf(['en-US', 'xx-YY', 'fr']).join(),
                 Intl.Collator.supportedLocalesOf('de', { localeMatcher: 'lookup' }).join(),
                 Intl.ListFormat.supportedLocalesOf(['en-x-private']).map(t => t.split('-')[0]).join()].join('|')""");
        error(RangeErrorException.class, "Intl.PluralRules.supportedLocalesOf('en', { localeMatcher: 'any' })");
    }

    @Test
    public void test_object_model_tags_receivers_and_subclasses() {
        assertEval("[object Intl]|[object Intl.NumberFormat]|[object Intl.DateTimeFormat]|0|function", """
                [Object.prototype.toString.call(Intl), Object.prototype.toString.call(new Intl.NumberFormat()),
                 Object.prototype.toString.call(Intl.DateTimeFormat()), Intl.Collator.length,
                 typeof Object.getOwnPropertyDescriptor(Intl.NumberFormat.prototype, 'format').get].join('|')""");
        assertEval("true|1,234", """
                class Money extends Intl.NumberFormat { }
                const money = new Money('en');
                [money instanceof Intl.NumberFormat, ['1234'].map(money.format).join()].join('|')""");
        assertEval("true",
                "Object.getPrototypeOf(Reflect.construct(Intl.NumberFormat, [], Object)) === Object.prototype");
        assertTrue(error(TypeErrorException.class, "Intl.NumberFormat.prototype.resolvedOptions.call({})")
                .contains("incompatible receiver"));
        error(TypeErrorException.class, "Intl.Collator.prototype.compare");
    }

    @Test
    public void test_legacy_constructed_objects_unwrap_through_the_fallback_symbol() {
        assertEval("IntlLegacyConstructedSymbol|true|en|1,234", """
                const object = Object.create(Intl.NumberFormat.prototype);
                const returned = Intl.NumberFormat.call(object, 'en');
                const symbol = Object.getOwnPropertySymbols(returned)[0];
                [symbol.description, returned === object, Intl.NumberFormat.prototype.resolvedOptions.call(object)
                    .locale.slice(0, 2), object.format(1234)].join('|')""");
        assertEval("IntlLegacyConstructedSymbol", """
                let seen = null;
                const wrapped = Intl.DateTimeFormat.call(Object.create(Intl.DateTimeFormat.prototype));
                const proxy = new Proxy(wrapped, { get(target, key) { seen = key; return target[key]; } });
                Intl.DateTimeFormat.prototype.resolvedOptions.call(proxy);
                seen.description""");
    }

    @Test
    public void test_locale_case_mapping_honours_turkish_and_lithuanian() {
        assertEval("İ|ı|I|i̇|I|J̇|Ɉ|Ɉ̣",
                """
                        ['i'.toLocaleUpperCase('tr'), 'I'.toLocaleLowerCase('az'), 'i'.toLocaleUpperCase('en'),
                         'İ'.toLocaleLowerCase('en'), 'i\\u0307'.toLocaleUpperCase('lt'), 'J\\u0307'.toLocaleUpperCase('lt'),
                         '\\u0249\\u0307'.toLocaleUpperCase('lt'), '\\u0249\\u0323\\u0307'.toLocaleUpperCase('lt')].join('|')""");
        error(RangeErrorException.class, "'a'.toLocaleUpperCase('!')");
        error(RangeErrorException.class, "'a'.toLocaleLowerCase(['en', 'x'])");
    }

    @Test
    public void test_every_jdk_locale_formats_without_errors() {
        final var tags = new StringBuilder("[");
        for (final var locale : Locale.getAvailableLocales()) {
            final var tag = locale.toLanguageTag();
            if (!"und".equals(tag) && !tag.contains("-x-") && !tag.contains("-u-")) {
                tags.append('\'').append(tag).append("',");
            }
        }
        final var failures = eval(tags.append(']')
                + """
                        .filter(locale => {
                            try {
                                new Intl.NumberFormat(locale, { style: 'unit', unit: 'kilometer-per-hour', unitDisplay: 'long' })
                                    .format(2.5);
                                new Intl.NumberFormat(locale, { notation: 'compact', compactDisplay: 'long' }).format(-98765);
                                new Intl.DateTimeFormat(locale, { dateStyle: 'full', timeStyle: 'full', timeZone: 'UTC' })
                                    .format(0);
                                new Intl.RelativeTimeFormat(locale, { numeric: 'auto', style: 'narrow' }).format(-1, 'week');
                                new Intl.ListFormat(locale, { type: 'disjunction' }).format(['a', 'b', 'c']);
                                new Intl.PluralRules(locale, { type: 'ordinal' }).select(3);
                                return false;
                            } catch (e) {
                                return true;
                            }
                        }).join()""");
        assertEquals("", failures);
    }
}
