package org.ccg.mpp.unit.simplejs.builtins.intl;

import static org.junit.jupiter.api.Assertions.*;

import java.text.NumberFormat;
import java.util.Locale;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.host.ScriptResult;
import org.ccg.mpp.simplejs.host.SimpleHostBindings;
import org.junit.jupiter.api.Test;

public class IntlLocaleResolutionTest {
    private final SimpleJs engine = new SimpleJs();

    private ScriptResult run(String source) {
        return engine.run(source, SimpleHostBindings.empty());
    }

    @Test
    public void test_localecompare_honours_the_requested_locale() {
        assertEquals(1, run("return 'ä'.localeCompare('z', 'sv');").getValue().asJsonNumber().asInteger());
        assertEquals(-1, run("return 'ä'.localeCompare('z', 'en');").getValue().asJsonNumber().asInteger());
    }

    @Test
    public void test_an_array_of_locales_takes_the_first() {
        assertEquals(1, run("return 'ä'.localeCompare('z', ['sv', 'en']);").getValue().asJsonNumber().asInteger());
        assertEquals(-1, run("return 'ä'.localeCompare('z', ['en', 'sv']);").getValue().asJsonNumber().asInteger());
    }

    @Test
    public void test_base_sensitivity_ignores_accents() {
        assertEquals(0, run("return 'a'.localeCompare('á', 'en', { sensitivity: 'base' });").getValue().asJsonNumber()
                .asInteger());
        assertNotEquals(0, run("return 'a'.localeCompare('á', 'en');").getValue().asJsonNumber().asInteger());
    }

    @Test
    public void test_an_undefined_locale_still_uses_the_host_locale() {
        assertEquals(-1, run("return 'a'.localeCompare('b');").getValue().asJsonNumber().asInteger());
        assertEquals(-1, run("return 'a'.localeCompare('b', undefined);").getValue().asJsonNumber().asInteger());
    }

    @Test
    public void test_a_structurally_invalid_tag_is_a_range_error() {
        final var result = run("return 'a'.localeCompare('b', '!');");
        assertTrue(result.isError());
        assertEquals("RangeError", result.getErrorName());
    }

    @Test
    public void test_an_unknown_option_value_is_a_range_error() {
        final var result = run("return 'a'.localeCompare('b', 'en', { sensitivity: 'sideways' });");
        assertTrue(result.isError());
        assertEquals("RangeError", result.getErrorName());
    }

    @Test
    public void test_a_primitive_options_argument_is_coerced_to_an_object() {
        assertEquals(-1, run("return 'a'.localeCompare('b', 'en', 7);").getValue().asJsonNumber().asInteger());
    }

    @Test
    public void test_number_tolocalestring_honours_the_requested_locale() {
        assertEquals("1,234.5", run("return (1234.5).toLocaleString('en-US');").getValue().asJsonString().getValue());
        assertEquals("1.234,5", run("return (1234.5).toLocaleString('de-DE');").getValue().asJsonString().getValue());
    }

    @Test
    public void test_date_tolocalestring_honours_the_requested_locale() {
        final var us = run("return new Date(0).toLocaleDateString('en-US');").getValue().asJsonString().getValue();
        final var de = run("return new Date(0).toLocaleDateString('de-DE');").getValue().asJsonString().getValue();
        assertNotEquals(us, de, "expected the two locales to render differently, both were " + us);
    }

    @Test
    public void test_an_empty_locale_array_falls_back_to_the_host_locale() {
        assertEquals(-1, run("return 'a'.localeCompare('b', []);").getValue().asJsonNumber().asInteger());
        assertEquals("TypeError", run("return 'a'.localeCompare('b', [undefined]);").getErrorName());
    }

    @Test
    public void test_null_options_is_a_type_error_but_undefined_is_not() {
        assertTrue(run("return 'a'.localeCompare('b', 'en', null);").isError());
        assertEquals(-1, run("return 'a'.localeCompare('b', 'en', undefined);").getValue().asJsonNumber().asInteger());
    }

    @Test
    public void test_an_absent_option_key_is_ignored() {
        assertEquals(-1,
                run("return 'a'.localeCompare('b', 'en', { other: 1 });").getValue().asJsonNumber().asInteger());
        assertEquals(-1, run("return 'a'.localeCompare('b', 'en', { sensitivity: undefined });").getValue()
                .asJsonNumber().asInteger());
    }

    @Test
    public void test_unhonoured_options_are_still_validated() {
        assertEquals(-1,
                run("return 'a'.localeCompare('b', 'en', { usage: 'search' });").getValue().asJsonNumber().asInteger());
        assertTrue(run("return 'a'.localeCompare('b', 'en', { usage: 'sideways' });").isError());
        assertTrue(run("return 'a'.localeCompare('b', 'en', { caseFirst: 'sideways' });").isError());
    }

    @Test
    public void test_private_use_tags_resolve_to_the_base_locale() {
        assertEquals("1,234.5",
                run("return (1234.5).toLocaleString('en-x-abc');").getValue().asJsonString().getValue());
        assertEquals("1.234,5",
                run("return (1234.5).toLocaleString('de-DE-x-abc');").getValue().asJsonString().getValue());
    }

    @Test
    public void test_resolved_locales_come_from_the_available_set() {
        final var resolved = run("""
                const seen = new Set();
                for (let i = 0; i < 5000; i++) {
                    seen.add(new Intl.NumberFormat('en-x-' + i.toString(36)).resolvedOptions().locale);
                    seen.add(new Intl.NumberFormat('en-US-x-u' + i.toString(36)).resolvedOptions().locale);
                }
                return [...seen].sort().join();""").getValue().asJsonString().getValue();
        assertEquals("en,en-US", resolved);
    }

    @Test
    public void test_und_is_well_formed_and_resolves_to_the_host_locale() {
        final var host = run("return (1234.5).toLocaleString();").getValue().asJsonString().getValue();
        assertEquals(host, run("return (1234.5).toLocaleString('und');").getValue().asJsonString().getValue());
        assertEquals("und", run("return Intl.getCanonicalLocales('UND')[0];").getValue().asJsonString().getValue());
    }

    @Test
    public void test_unknown_languages_fall_back_to_the_host_locale() {
        final var host = run("return (1234.5).toLocaleString();").getValue().asJsonString().getValue();
        assertEquals(host, run("return (1234.5).toLocaleString('qqq');").getValue().asJsonString().getValue());
        assertEquals(host, run("return (1234.5).toLocaleString('abcdefgh');").getValue().asJsonString().getValue());
    }

    @Test
    public void test_a_malformed_tag_is_a_range_error() {
        for (final var tag : new String[]{"--", "en_US@@", "", "x-private", "en-US-u", "de-de-de-de"}) {
            final var result = run("return (1).toLocaleString('" + tag + "');");
            assertTrue(result.isError(), "expected a RangeError for '" + tag + "'");
            assertEquals("RangeError", result.getErrorName(), tag);
        }
    }

    @Test
    public void test_real_locales_format_as_before() {
        for (final var tag : new String[]{"de-DE", "ja-JP", "zh-Hant-TW", "ar-EG", "en-US", "fr"}) {
            final var expected = NumberFormat.getInstance(Locale.forLanguageTag(tag)).format(1234567.891);
            final var actual = run("return (1234567.891).toLocaleString('" + tag + "');").getValue().asJsonString()
                    .getValue();
            assertEquals(expected, actual, tag);
        }
        assertEquals(1, run("return 'ä'.localeCompare('z', 'sv-SE');").getValue().asJsonNumber().asInteger());
    }

    @Test
    public void test_case_is_normalised_before_the_lookup() {
        assertEquals("1.234,5", run("return (1234.5).toLocaleString('DE-de');").getValue().asJsonString().getValue());
        assertEquals("1,234.5",
                run("return (1234.5).toLocaleString('zh-hant-tw');").getValue().asJsonString().getValue());
    }
}
