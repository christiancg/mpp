package org.ccg.mpp.unit.simplejs.builtins.intl;

import static org.ccg.mpp.unit.simplejs.builtins.intl.IntlScripts.assertEval;
import static org.ccg.mpp.unit.simplejs.builtins.intl.IntlScripts.error;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.junit.jupiter.api.Test;

public class IntlNumberFormatTest {

    @Test
    public void test_decimal_grouping_follows_the_locale() {
        assertEval("1,234,567.891", "new Intl.NumberFormat('en-US').format(1234567.891)");
        assertEval("1.234.567,891", "new Intl.NumberFormat('de-DE').format(1234567.891)");
        assertEval("1,23,45,678.9", "new Intl.NumberFormat('en-IN').format(12345678.9)");
        assertEval("1234|12.345",
                "[new Intl.NumberFormat('es').format(1234), new Intl.NumberFormat('es').format(12345)]" + ".join('|')");
        assertEval("1,234|1234|1,234|12,345", """
                [new Intl.NumberFormat('en', { useGrouping: 'always' }).format(1234),
                 new Intl.NumberFormat('en', { useGrouping: 'min2' }).format(1234),
                 new Intl.NumberFormat('en', { useGrouping: 'true' }).format(1234),
                 new Intl.NumberFormat('en', { useGrouping: 'min2' }).format(12345)].join('|')""");
        assertEval("1234", "new Intl.NumberFormat('en', { useGrouping: false }).format(1234)");
    }

    @Test
    public void test_currency_styles_signs_and_spacing() {
        assertEval("1.234,50\u00A0€",
                "new Intl.NumberFormat('de-DE', { style: 'currency', currency: 'EUR' }).format(1234.5)");
        assertEval("-$1,234.50",
                "new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD' }).format(-1234.5)");
        assertEval("($1,234.50)", "new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD', "
                + "currencySign: 'accounting' }).format(-1234.5)");
        assertEval("￥5,000", "new Intl.NumberFormat('ja-JP', { style: 'currency', currency: 'JPY' }).format(5000)");
        assertEval("USD 12.00", "new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD', "
                + "currencyDisplay: 'code' }).format(12)");
        assertEval("12.00 US Dollar", "new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD', "
                + "currencyDisplay: 'name' }).format(12)");
        assertEval("$12.00", "new Intl.NumberFormat('en-CA', { style: 'currency', currency: 'USD', "
                + "currencyDisplay: 'narrowSymbol' }).format(12)");
        assertEval("QQQ 1.00", "new Intl.NumberFormat('en', { style: 'currency', currency: 'qqq' }).format(1)");
    }

    @Test
    public void test_percent_compact_scientific_and_engineering() {
        assertEval("26%", "new Intl.NumberFormat('en', { style: 'percent' }).format(0.256)");
        assertEval("25,6\u00A0%",
                "new Intl.NumberFormat('de', { style: 'percent', maximumFractionDigits: 1 }).format(0.256)");
        assertEval("1.2M|1.2 million|1 millón|1M|9877万", """
                [new Intl.NumberFormat('en', { notation: 'compact' }).format(1234567),
                 new Intl.NumberFormat('en', { notation: 'compact', compactDisplay: 'long' }).format(1234567),
                 new Intl.NumberFormat('es', { notation: 'compact', compactDisplay: 'long' }).format(1000000),
                 new Intl.NumberFormat('en', { notation: 'compact' }).format(999999),
                 new Intl.NumberFormat('ja-JP', { notation: 'compact' }).format(98765432)].join('|')""");
        assertEval("1.235E5|123E-6|0E0", """
                [new Intl.NumberFormat('en', { notation: 'scientific' }).format(123456),
                 new Intl.NumberFormat('en', { notation: 'engineering' }).format(0.000123),
                 new Intl.NumberFormat('en', { notation: 'scientific' }).format(0)].join('|')""");
    }

    @Test
    public void test_units_pick_the_plural_pattern_and_compound_units() {
        assertEval("50 km/h|1 liter|2 liters|3,5 Megabyte|5%", """
                [new Intl.NumberFormat('en', { style: 'unit', unit: 'kilometer-per-hour' }).format(50),
                 new Intl.NumberFormat('en', { style: 'unit', unit: 'liter', unitDisplay: 'long' }).format(1),
                 new Intl.NumberFormat('en', { style: 'unit', unit: 'liter', unitDisplay: 'long' }).format(2),
                 new Intl.NumberFormat('de', { style: 'unit', unit: 'megabyte', unitDisplay: 'long' }).format(3.5),
                 new Intl.NumberFormat('en', { style: 'unit', unit: 'percent' }).format(5)].join('|')""");
        assertEval("3 bytes per second|2 gal/ac", """
                [new Intl.NumberFormat('en', { style: 'unit', unit: 'byte-per-second', unitDisplay: 'long' }).format(3),
                 new Intl.NumberFormat('en', { style: 'unit', unit: 'gallon-per-acre' }).format(2)].join('|')""");
        assertEval("-987 公里/小時",
                "new Intl.NumberFormat('zh-TW', { style: 'unit', unit: 'kilometer-per-hour' }).format(-987)");
    }

    @Test
    public void test_digit_options_and_every_rounding_mode() {
        assertEval("123,000|5.00|1.25|1.2|1.20", """
                [new Intl.NumberFormat('en', { maximumSignificantDigits: 3 }).format(123456),
                 new Intl.NumberFormat('en', { minimumFractionDigits: 2 }).format(5),
                 new Intl.NumberFormat('en', { roundingIncrement: 5, maximumFractionDigits: 2,
                     minimumFractionDigits: 2 }).format(1.234),
                 new Intl.NumberFormat('en', { maximumFractionDigits: 1, maximumSignificantDigits: 3,
                     roundingPriority: 'lessPrecision' }).format(1.234),
                 new Intl.NumberFormat('en', { minimumFractionDigits: 2, trailingZeroDisplay: 'auto' }).format(1.2)]
                    .join('|')""");
        assertEval("1|2|-1,-2,-2,-1,-1,-2,-2,-1,-2", """
                const modes = ['ceil', 'floor', 'expand', 'trunc', 'halfCeil', 'halfFloor', 'halfExpand',
                    'halfTrunc', 'halfEven'];
                [new Intl.NumberFormat('en', { trailingZeroDisplay: 'stripIfInteger', minimumFractionDigits: 2 })
                    .format(1),
                 new Intl.NumberFormat('en', { roundingMode: 'halfEven', maximumFractionDigits: 0 }).format(2.5),
                 modes.map(mode => new Intl.NumberFormat('en', { roundingMode: mode, maximumFractionDigits: 0 })
                    .format(-1.5)).join()].join('|')""");
        assertEval("007|0.000|1.23", """
                [new Intl.NumberFormat('en', { minimumIntegerDigits: 3 }).format(7),
                 new Intl.NumberFormat('en', { minimumSignificantDigits: 4 }).format(0),
                 new Intl.NumberFormat('en', { maximumFractionDigits: 1, maximumSignificantDigits: 3,
                     roundingPriority: 'morePrecision' }).format(1.234)].join('|')""");
    }

    @Test
    public void test_sign_display_and_special_values() {
        assertEval("+5|0|-0|NaN|-∞|5|-5|0|+NaN", """
                [new Intl.NumberFormat('en', { signDisplay: 'always' }).format(5),
                 new Intl.NumberFormat('en', { signDisplay: 'exceptZero' }).format(0),
                 new Intl.NumberFormat('en').format(-0),
                 new Intl.NumberFormat('en').format(NaN),
                 new Intl.NumberFormat('en').format(-Infinity),
                 new Intl.NumberFormat('en', { signDisplay: 'never' }).format(-5),
                 new Intl.NumberFormat('en', { signDisplay: 'negative' }).format(-5),
                 new Intl.NumberFormat('en', { signDisplay: 'negative' }).format(-0.0001),
                 new Intl.NumberFormat('en', { signDisplay: 'always' }).format(NaN)].join('|')""");
    }

    @Test
    public void test_bigints_and_numeric_strings_keep_every_digit() {
        assertEval("12,345,678,901,234,567,890", "new Intl.NumberFormat('en').format(12345678901234567890n)");
        assertEval("1,234,567,890,123,456,789.988",
                "new Intl.NumberFormat('en').format('1234567890123456789.987654321')");
        assertEval("255|8|5|NaN|∞|0|-∞", """
                [new Intl.NumberFormat('en').format('0xff'), new Intl.NumberFormat('en').format('0o10'),
                 new Intl.NumberFormat('en').format('0b101'), new Intl.NumberFormat('en').format('nope'),
                 new Intl.NumberFormat('en').format('1e100000'), new Intl.NumberFormat('en').format('1e-100000'),
                 new Intl.NumberFormat('en').format('-Infinity')].join('|')""");
        assertEval("65536",
                "new Intl.NumberFormat('en', { useGrouping: false }).format(BigInt('9'.repeat(65536))).length");
        assertEval("300", "new Intl.NumberFormat('en', { useGrouping: false }).format('9'.repeat(300)).length");
        error(RangeErrorException.class, "new Intl.NumberFormat('en').format('9'.repeat(65539))");
        assertEval("NaN|0", "[new Intl.NumberFormat('en').format('0xzz'), new Intl.NumberFormat('en').format('  ')]"
                + ".join('|')");
    }

    @Test
    public void test_numbering_systems() {
        assertEval("١٬٢٣٤٫٥|๑,๒๓๔.๕|١٬٢٣٤٫٥|1,234.5", """
                [new Intl.NumberFormat('ar-EG').format(1234.5),
                 new Intl.NumberFormat('en-u-nu-thai').format(1234.5),
                 new Intl.NumberFormat('en-US-u-nu-arab').format(1234.5),
                 new Intl.NumberFormat('ar-EG', { numberingSystem: 'latn' }).format(1234.5)].join('|')""");
        assertEval("ar-EG-u-nu-latn", "new Intl.NumberFormat('ar-EG-u-nu-latn').resolvedOptions().locale");
        error(RangeErrorException.class, "new Intl.NumberFormat('en', { numberingSystem: 'x' })");
    }

    @Test
    public void test_format_to_parts_names_every_piece() {
        assertEval("minusSign:-,currency:$,integer:1,group:,,integer:234,decimal:.,fraction:50", """
                new Intl.NumberFormat('en', { style: 'currency', currency: 'USD' }).formatToParts(-1234.5)
                    .map(p => p.type + ':' + p.value).join()""");
        assertEval("integer:1,decimal:.,fraction:2,literal: ,compact:thousand", """
                new Intl.NumberFormat('en', { notation: 'compact', compactDisplay: 'long' }).formatToParts(1200)
                    .map(p => p.type + ':' + p.value).join()""");
        assertEval("integer:1,decimal:.,fraction:5,exponentSeparator:E,exponentMinusSign:-,exponentInteger:3", """
                new Intl.NumberFormat('en', { notation: 'scientific' }).formatToParts(0.0015)
                    .map(p => p.type + ':' + p.value).join()""");
        assertEval("minusSign:-,integer:987,literal: ,unit:kilometers per hour", """
                new Intl.NumberFormat('en', { style: 'unit', unit: 'kilometer-per-hour', unitDisplay: 'long' })
                    .formatToParts(-987).map(p => p.type + ':' + p.value).join()""");
    }

    @Test
    public void test_ranges_collapse_like_icu() {
        assertEval("$3 – $5|~$3|+$2.90–3.10|3–5|3 - 5 €", """
                [new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD', maximumFractionDigits: 0 })
                    .formatRange(3, 5),
                 new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD', maximumFractionDigits: 0 })
                    .formatRange(2.9, 3.1),
                 new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD', signDisplay: 'always' })
                    .formatRange(2.9, 3.1),
                 new Intl.NumberFormat('en').formatRange(3, 5),
                 new Intl.NumberFormat('pt-PT', { style: 'currency', currency: 'EUR', maximumFractionDigits: 0 })
                    .formatRange(3, 5)].join('|')""");
        assertEval("integer:3:startRange,literal:–:shared,integer:5:endRange", """
                new Intl.NumberFormat('en').formatRangeToParts(3, 5).map(p => p.type + ':' + p.value + ':' + p.source)
                    .join()""");
        error(RangeErrorException.class, "new Intl.NumberFormat('en').formatRange(NaN, 1)");
        error(TypeErrorException.class, "new Intl.NumberFormat('en').formatRange(1)");
    }

    @Test
    public void test_resolved_options_report_only_what_applies() {
        assertEval("""
                {"locale":"de-DE","numberingSystem":"latn","style":"currency","currency":"EUR",\
                "currencyDisplay":"symbol","currencySign":"standard","minimumIntegerDigits":1,\
                "minimumFractionDigits":2,"maximumFractionDigits":2,"useGrouping":"auto","notation":"standard",\
                "signDisplay":"auto","roundingIncrement":1,"roundingMode":"halfExpand","roundingPriority":"auto",\
                "trailingZeroDisplay":"auto"}""",
                "JSON.stringify(new Intl.NumberFormat('de-DE', { style: 'currency', currency: 'eur' }).resolvedOptions())");
        assertEval("""
                {"locale":"en","numberingSystem":"latn","style":"unit","unit":"meter","unitDisplay":"short",\
                "minimumIntegerDigits":1,"minimumFractionDigits":0,"maximumFractionDigits":0,\
                "minimumSignificantDigits":1,"maximumSignificantDigits":2,"useGrouping":false,"notation":"compact",\
                "compactDisplay":"short","signDisplay":"auto","roundingIncrement":1,"roundingMode":"halfExpand",\
                "roundingPriority":"morePrecision","trailingZeroDisplay":"auto"}""", """
                JSON.stringify(new Intl.NumberFormat('en', { style: 'unit', unit: 'meter', notation: 'compact',
                    useGrouping: false }).resolvedOptions())""");
        assertEval("3", "new Intl.NumberFormat('en', { style: 'currency', currency: 'JPY', notation: 'engineering' })"
                + ".resolvedOptions().maximumFractionDigits");
    }

    @Test
    public void test_invalid_options_throw_in_spec_order() {
        assertTrue(error(TypeErrorException.class, "new Intl.NumberFormat([], { style: 'currency', unit: 'test' })")
                .contains("Currency code is required"));
        error(RangeErrorException.class, "new Intl.NumberFormat([], { style: 'unit', currency: 'test' })");
        error(TypeErrorException.class, "new Intl.NumberFormat([], { style: 'unit' })");
        error(RangeErrorException.class, "new Intl.NumberFormat([], { style: 'unit', unit: 'parsec' })");
        error(RangeErrorException.class, "new Intl.NumberFormat([], { style: 'sideways' })");
        error(RangeErrorException.class,
                "new Intl.NumberFormat([], { minimumFractionDigits: 3, " + "maximumFractionDigits: 1 })");
        error(RangeErrorException.class, "new Intl.NumberFormat([], { roundingIncrement: 3 })");
        error(TypeErrorException.class,
                "new Intl.NumberFormat([], { roundingIncrement: 5, " + "maximumSignificantDigits: 2 })");
        error(RangeErrorException.class,
                "new Intl.NumberFormat([], { roundingIncrement: 5, " + "maximumFractionDigits: 2 })");
        error(RangeErrorException.class, "new Intl.NumberFormat([], { useGrouping: 'sometimes' })");
        error(RangeErrorException.class, "new Intl.NumberFormat([], { maximumSignificantDigits: 0 })");
    }

    @Test
    public void test_to_locale_string_delegates_to_number_format() {
        assertEval("1.234,5|12.345|$5.00", """
                [(1234.5).toLocaleString('de-DE'), (12345n).toLocaleString('de'),
                 (5).toLocaleString('en', { style: 'currency', currency: 'USD' })].join('|')""");
        assertEval("1,2,3|1.5,2.5", """
                [[1, 2, 3].toLocaleString('en'), new Float64Array([1.5, 2.5]).toLocaleString('en')].join('|')""");
        assertEval("1,5,2,5", "[1.5, 2.5].toLocaleString('de')");
    }

    @Test
    public void test_strings_are_limited_to_the_double_range_and_big_ints_are_not() {
        assertEval("∞|-∞|∞|0|-0", """
                const format = new Intl.NumberFormat('en');
                [format.format('1e400'), format.format('-1' + '0'.repeat(309)), format.format('0x1' + '0'.repeat(300)),
                 format.format('1e-400'), format.format('-1e-400')].join('|')""");
        assertEval("400|123,456,789,012,345,678,901.5", """
                const format = new Intl.NumberFormat('en');
                [format.format(10n ** 399n).replaceAll(',', '').length, format.format('123456789012345678901.5')]
                    .join('|')""");
    }
}
