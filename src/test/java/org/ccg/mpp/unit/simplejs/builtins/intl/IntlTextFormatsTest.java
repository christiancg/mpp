package org.ccg.mpp.unit.simplejs.builtins.intl;

import static org.ccg.mpp.unit.simplejs.builtins.intl.IntlScripts.assertEval;
import static org.ccg.mpp.unit.simplejs.builtins.intl.IntlScripts.error;

import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.junit.jupiter.api.Test;

public class IntlTextFormatsTest {

    @Test
    public void test_plural_rules_select_cardinal_ordinal_and_ranges() {
        assertEval("one|other|two|few|many|zero,one,two,few,many,other|other",
                """
                        [new Intl.PluralRules('en').select(1), new Intl.PluralRules('en').select(1.5),
                         new Intl.PluralRules('en', { type: 'ordinal' }).select(22), new Intl.PluralRules('ru').select(3),
                         new Intl.PluralRules('ru').select(5), new Intl.PluralRules('ar').resolvedOptions().pluralCategories.join(),
                         new Intl.PluralRules('en').selectRange(1, 5)].join('|')""");
        assertEval("other|one|many|many|other|other", """
                [new Intl.PluralRules('en', { minimumFractionDigits: 1 }).select(1),
                 new Intl.PluralRules('en', { maximumFractionDigits: 0 }).select(1.2),
                 new Intl.PluralRules('fr').select(1e6),
                 new Intl.PluralRules('fr', { notation: 'compact' }).select(1.5e6),
                 new Intl.PluralRules('en').select(Infinity),
                 new Intl.PluralRules('en', { notation: 'engineering' }).select(1500)].join('|')""");
        assertEval("""
                {"locale":"en","type":"ordinal","notation":"compact","compactDisplay":"long","minimumIntegerDigits":1,\
                "minimumFractionDigits":0,"maximumFractionDigits":0,"minimumSignificantDigits":1,\
                "maximumSignificantDigits":2,"pluralCategories":["one","two","few","other"],"roundingIncrement":1,\
                "roundingMode":"halfExpand","roundingPriority":"morePrecision","trailingZeroDisplay":"auto"}""", """
                JSON.stringify(new Intl.PluralRules('en', { type: 'ordinal', notation: 'compact',
                    compactDisplay: 'long' }).resolvedOptions())""");
        error(RangeErrorException.class, "new Intl.PluralRules('en').selectRange(NaN, 1)");
        error(TypeErrorException.class, "new Intl.PluralRules('en').selectRange(1)");
        error(TypeErrorException.class, "Intl.PluralRules()");
        error(RangeErrorException.class, "new Intl.PluralRules('en', { type: 'cardinals' })");
    }

    @Test
    public void test_relative_time_numeric_and_auto() {
        assertEval("1 day ago|yesterday|pasado mañana|in 3 mo.|in 1.5 hours|now|in 0 seconds|0 days ago", """
                [new Intl.RelativeTimeFormat('en').format(-1, 'day'),
                 new Intl.RelativeTimeFormat('en', { numeric: 'auto' }).format(-1, 'day'),
                 new Intl.RelativeTimeFormat('es', { numeric: 'auto' }).format(2, 'days'),
                 new Intl.RelativeTimeFormat('en', { style: 'short' }).format(3, 'months'),
                 new Intl.RelativeTimeFormat('en').format(1.5, 'hour'),
                 new Intl.RelativeTimeFormat('en', { numeric: 'auto' }).format(0, 'second'),
                 new Intl.RelativeTimeFormat('en').format(0, 'second'),
                 new Intl.RelativeTimeFormat('en').format(-0, 'day')].join('|')""");
        assertEval("literal:in ,integer:100:day,literal: days", """
                new Intl.RelativeTimeFormat('en').formatToParts(100, 'day')
                    .map(p => p.type + ':' + p.value + (p.unit ? ':' + p.unit : '')).join()""");
        assertEval("in ๓ days|thai", """
                const thai = new Intl.RelativeTimeFormat('en', { numberingSystem: 'thai' });
                [thai.format(3, 'day'), thai.resolvedOptions().numberingSystem].join('|')""");
        assertEval("""
                {"locale":"de","style":"narrow","numeric":"auto","numberingSystem":"latn"}""",
                "JSON.stringify(new Intl.RelativeTimeFormat('de', { style: 'narrow', numeric: 'auto' }).resolvedOptions())");
        error(RangeErrorException.class, "new Intl.RelativeTimeFormat('en').format(1, 'fortnight')");
        error(RangeErrorException.class, "new Intl.RelativeTimeFormat('en').format(Infinity, 'day')");
        error(RangeErrorException.class, "new Intl.RelativeTimeFormat('en', { numberingSystem: '!' })");
    }

    @Test
    public void test_list_format_types_styles_and_parts() {
        assertEval("a, b, and c|a or b|a, b y c|x|", """
                [new Intl.ListFormat('en').format(['a', 'b', 'c']),
                 new Intl.ListFormat('en', { type: 'disjunction' }).format(['a', 'b']),
                 new Intl.ListFormat('es').format(['a', 'b', 'c']),
                 new Intl.ListFormat('en').format(['x']),
                 new Intl.ListFormat('en').format([])].join('|')""");
        assertEval("a b c d|5 ft, 2 in|a, b, & c", """
                [new Intl.ListFormat('en', { type: 'unit', style: 'narrow' }).format(['a', 'b', 'c', 'd']),
                 new Intl.ListFormat('en', { type: 'unit' }).format(['5 ft', '2 in']),
                 new Intl.ListFormat('en', { style: 'short' }).format(['a', 'b', 'c'])].join('|')""");
        assertEval("element:x,literal: and ,element:y",
                """
                        new Intl.ListFormat('en').formatToParts(new Set(['x', 'y'])).map(p => p.type + ':' + p.value).join()""");
        assertEval("{\"locale\":\"en\",\"type\":\"unit\",\"style\":\"short\"}",
                "JSON.stringify(new Intl.ListFormat('en', { type: 'unit', style: 'short' }).resolvedOptions())");
        assertEval("closed", """
                let state = 'open';
                const iterable = { [Symbol.iterator]() { return { next: () => ({ value: 1, done: false }),
                    return() { state = 'closed'; return {}; } }; } };
                try { new Intl.ListFormat('en').format(iterable); } catch (e) { }
                state""");
        error(TypeErrorException.class, "new Intl.ListFormat('en').format([1])");
        error(TypeErrorException.class, "new Intl.ListFormat('en').format(5)");
        error(TypeErrorException.class, "new Intl.ListFormat('en', 'short')");
        error(TypeErrorException.class, "Intl.ListFormat()");
    }

    @Test
    public void test_collator_sensitivity_numeric_case_first_and_punctuation() {
        assertEval("a,A,ä,b,B|1,9,10,100|0|-1|0|A,a,b|1", """
                [['a', 'B', 'b', 'A', 'ä'].sort(new Intl.Collator('en').compare).join(),
                 ['10', '9', '1', '100'].sort(new Intl.Collator('en', { numeric: true }).compare).join(),
                 'a'.localeCompare('á', 'en', { sensitivity: 'base' }),
                 'a'.localeCompare('A', 'en', { sensitivity: 'case' }),
                 'a'.localeCompare('á', 'en', { sensitivity: 'case' }),
                 ['b', 'a', 'A'].sort(new Intl.Collator('en', { caseFirst: 'upper' }).compare).join(),
                 'ä'.localeCompare('z', 'sv')].join('|')""");
        assertEval("0|0|-1|1", """
                [new Intl.Collator('en', { ignorePunctuation: true }).compare('a-b c', 'abc'),
                 new Intl.Collator('th').compare('ก ข', 'กข'),
                 new Intl.Collator('en-u-kn').compare('2', '10'),
                 new Intl.Collator('en', { numeric: true }).compare('a10b', 'a9')].join('|')""");
        assertEval("""
                {"locale":"de-u-kf-lower","usage":"search","sensitivity":"accent","ignorePunctuation":false,\
                "collation":"default","numeric":true,"caseFirst":"lower"}""", """
                JSON.stringify(new Intl.Collator('de-u-kf-lower', { usage: 'search', sensitivity: 'accent',
                    numeric: true }).resolvedOptions())""");
        assertEval("en-u-kn", "new Intl.Collator('en-u-kn').resolvedOptions().locale");
        assertEval("Item1,item9,item10|a1,A1", """
                [['item10', 'item9', 'Item1'].sort(new Intl.Collator('en', { numeric: true }).compare).join(),
                 ['A1', 'a1'].sort(new Intl.Collator('en', { numeric: true }).compare).join()].join('|')""");
        assertEval("true", "const collator = new Intl.Collator('en'); collator.compare === collator.compare");
        error(RangeErrorException.class, "new Intl.Collator('en', { collation: 'a' })");
        error(RangeErrorException.class, "new Intl.Collator('en', { usage: 'sideways' })");
    }

    @Test
    public void test_plural_rules_accept_big_ints_and_exact_strings() {
        assertEval("one|other|one|other|other|other", """
                const rules = new Intl.PluralRules('en');
                const up = new Intl.PluralRules('en', { maximumFractionDigits: 0, roundingMode: 'ceil' });
                [rules.select(1n), rules.select(2n), rules.select('1'), up.select('1.0000000000000001'),
                 rules.select('1e400'), rules.select('x')].join('|')""");
        assertEval("other", "new Intl.PluralRules('en').selectRange(1n, '2')");
        error(RangeErrorException.class, "new Intl.PluralRules('en').selectRange(1n, 'x')");
        error(TypeErrorException.class, "new Intl.PluralRules('en').selectRange(1n)");
        error(TypeErrorException.class, "new Intl.PluralRules('en').select(Symbol())");
    }
}
