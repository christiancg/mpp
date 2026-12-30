package org.ccg.mpp.unit.ops.filter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ops.AggregateLimitException;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.filter.StringMatcher;
import org.ccg.mpp.ops.req.agg.FieldOperatorType;
import org.ccg.mpp.ops.req.agg.operators.FieldOperator;
import org.ccg.mpp.ops.req.agg.operators.RegexFieldOperator;
import org.ccg.mpp.simplejs.internal.regex.RegexParser;
import org.ccg.mpp.utils.CaseFolding;
import org.junit.jupiter.api.Test;

public class RegexStringMatcherTest {
    private static final Configuration configuration = Configuration.getInstance();
    private static final List<Integer> PINNED_DISAGREEING_CODE_POINTS = List.of(0x0390, 0x03B0, 0x1FD3, 0x1FE3, 0xFB05,
            0xFB06);

    private static StringMatcher regex(String pattern, String flags) {
        return StringMatcher.of(new RegexFieldOperator("f", new JsonString(pattern), flags));
    }

    private static String prefixOf(String pattern, String flags) {
        return regex(pattern, flags).literalPrefix();
    }

    @Test
    public void test_tests_unanchored_like_javascript() {
        assertTrue(regex("b.d", null).test("abcde"));
        assertTrue(regex("", null).test("anything"));
        assertFalse(regex("^b", null).test("abc"));
        assertTrue(regex("c$", null).test("abc"));
        assertTrue(regex("\\p{Script=Greek}", null).test("x α y"));
    }

    @Test
    public void test_honours_flags_i_m_s() {
        assertFalse(regex("^ann", "").test("Anna"));
        assertTrue(regex("^ann", "i").test("Anna"));
        assertTrue(regex("^two", "m").test("one\ntwo"));
        assertFalse(regex("^two", "").test("one\ntwo"));
        assertTrue(regex("a.b", "s").test("a\nb"));
        assertFalse(regex("a.b", "").test("a\nb"));
    }

    @Test
    public void test_a_plain_field_operator_of_type_regex_has_no_flags() {
        final var matcher = StringMatcher.of(new FieldOperator(FieldOperatorType.REGEX, "f", new JsonString("^a")));
        assertTrue(matcher.test("ab"));
        assertFalse(matcher.test("Ab"));
    }

    @Test
    public void test_refuses_unknown_and_repeated_flags() {
        for (final var flags : new String[]{"g", "y", "u", "v", "d", "ii", "x"}) {
            final var refusal = StringMatcher.refusalOf(new RegexFieldOperator("f", new JsonString("a"), flags));
            assertNotNull(refusal, flags);
            final var thrown = assertThrows(AggregateLimitException.class, () -> regex("a", flags));
            assertEquals(ErrorCode.INVALID_TEXT_SEARCH, thrown.getErrorCode());
        }
        assertNull(StringMatcher.refusalOf(new RegexFieldOperator("f", new JsonString("a"), "ims")));
    }

    @Test
    public void test_refuses_invalid_patterns_and_unicode_mode_identity_escapes() {
        for (final var pattern : new String[]{"(", "[a", "a{2,1}", "\\_", "\\-"}) {
            assertNotNull(StringMatcher.refusalOf(new RegexFieldOperator("f", new JsonString(pattern), null)), pattern);
        }
        assertNull(StringMatcher.refusalOf(new RegexFieldOperator("f", new JsonString("\\.\\(\\/"), null)));
    }

    @Test
    public void test_refuses_a_non_string_value() {
        assertNotNull(StringMatcher.refusalOf(new RegexFieldOperator("f", new JsonNumber(1), null)));
    }

    @Test
    public void test_refuses_a_pattern_past_the_configured_length() {
        final var max = configuration.intValue(ConfigKey.FILTER_MAX_PATTERN_LENGTH);
        assertNull(StringMatcher.refusalOf(new RegexFieldOperator("f", new JsonString("a".repeat(max)), null)));
        assertNotNull(StringMatcher.refusalOf(new RegexFieldOperator("f", new JsonString("a".repeat(max + 1)), null)));
    }

    @Test
    public void test_step_budget_throws_400_62_on_a_catastrophic_pattern() {
        configuration.override(ConfigKey.FILTER_REGEX_STEP_BUDGET, "1000");
        try {
            final var matcher = regex("(a+)+$", null);
            final var thrown = assertThrows(AggregateLimitException.class, () -> matcher.test("a".repeat(40) + "b"));
            assertEquals(ErrorCode.REGEX_STEP_BUDGET_EXCEEDED, thrown.getErrorCode());
            assertTrue(matcher.test("aaa"));
        } finally {
            configuration.override(ConfigKey.FILTER_REGEX_STEP_BUDGET,
                    ConfigKey.FILTER_REGEX_STEP_BUDGET.defaultValue());
        }
    }

    @Test
    public void test_a_recursion_deeper_than_the_stack_throws_400_62() {
        final var matcher = regex("(a|aa)+\\1x", null);
        final var thrown = assertThrows(AggregateLimitException.class, () -> matcher.test("a".repeat(200_000)));
        assertEquals(ErrorCode.REGEX_STEP_BUDGET_EXCEEDED, thrown.getErrorCode());
    }

    @Test
    public void test_literal_prefix() {
        assertEquals("abc", prefixOf("^abc", ""));
        assertEquals("abc", prefixOf("^abc.*", ""));
        assertEquals("ab", prefixOf("^abc?", ""));
        assertEquals("ab", prefixOf("^abc*", ""));
        assertEquals("ab", prefixOf("^abc{0,2}", ""));
        assertEquals("abc", prefixOf("^abc+", ""));
        assertEquals("a", prefixOf("^a(b)", ""));
        assertEquals("", prefixOf("^a|b", ""));
        assertEquals("", prefixOf("^\\.", ""));
        assertEquals("", prefixOf("abc", ""));
        assertEquals("", prefixOf("^", ""));
        assertEquals("", prefixOf("^ab", "m"));
        assertEquals("Ann", prefixOf("^Ann", "i"));
        assertEquals("Ann", prefixOf("^Ann", "s"));
    }

    @Test
    public void test_text_has_no_literal_prefix() {
        assertEquals("",
                StringMatcher.of(new FieldOperator(FieldOperatorType.TEXT, "f", new JsonString("ab"))).literalPrefix());
    }

    @Test
    public void test_case_insensitive_prefix_stops_at_a_code_point_whose_case_class_folds_apart() {
        final var codePoint = PINNED_DISAGREEING_CODE_POINTS.getFirst();
        final var pattern = "^ab" + Character.toString(codePoint) + "c";
        assertEquals("ab", prefixOf(pattern, "i"));
        assertEquals("ab" + Character.toString(codePoint) + "c", prefixOf(pattern, ""));
    }

    @Test
    public void test_case_folding_agrees_with_the_regex_case_classes() {
        assertEquals(PINNED_DISAGREEING_CODE_POINTS, disagreeingCodePoints(),
                "the code points whose regex case class spans several CaseFolding.fold values changed:"
                        + " re-check the case-insensitive prefix slice");
    }

    private static List<Integer> disagreeingCodePoints() {
        final var found = new ArrayList<Integer>();
        for (var codePoint = 0; codePoint <= Character.MAX_CODE_POINT; codePoint++) {
            final var folded = CaseFolding.fold(codePoint);
            for (final var equivalent : RegexParser.caseEquivalents(codePoint)) {
                if (CaseFolding.fold(equivalent) != folded) {
                    found.add(codePoint);
                    break;
                }
            }
        }
        return found;
    }
}
