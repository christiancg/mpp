package org.ccg.mpp.unit.simplejs.internal;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.simplejs.exceptions.SyntaxErrorException;
import org.ccg.mpp.simplejs.internal.RegexTranslator;
import org.ccg.mpp.simplejs.internal.regex.RegexMatcher;
import org.junit.jupiter.api.Test;

public class RegexTranslatorVFlagTest {
    private static final String KELVIN = Character.toString(0x212A);
    private static final String LONG_S = Character.toString(0x017F);
    private static final String DOTTED_I = Character.toString(0x0130);
    private static final String DOTLESS_I = Character.toString(0x0131);

    private static boolean find(String source, String probe) {
        return findFlags(source, "v", probe);
    }

    private static boolean findFlags(String source, String flags, String probe) {
        return RegexMatcher.exec(RegexTranslator.compile(source, flags).getProgram(), probe, 0, false) != null;
    }

    @Test
    public void test_subtraction() {
        assertTrue(find("[\\p{L}--[a-z]]", "Q"));
        assertFalse(find("[\\p{L}--[a-z]]", "q"));
    }

    @Test
    public void test_intersection() {
        assertTrue(find("[\\p{Lu}&&\\p{L}]", "Q"));
        assertFalse(find("[\\p{Lu}&&\\p{L}]", "q"));
    }

    @Test
    public void test_nested_union() {
        assertTrue(find("[[a-z][A-Z]]", "M"));
        assertFalse(find("[[a-z][A-Z]]", "5"));
    }

    @Test
    public void test_string_literal_single_char() {
        assertTrue(find("[\\q{a|b}]", "b"));
        assertFalse(find("[\\q{a|b}]", "c"));
    }

    @Test
    public void test_string_literal_multi_char_matches() {
        assertTrue(find("[\\q{ab}]", "ab"));
        assertFalse(find("^[\\q{ab}]$", "a"));
    }

    @Test
    public void test_property_escape_in_class() {
        assertTrue(find("[\\p{Nd}]", "7"));
    }

    @Test
    public void test_u_and_v_together_rejected() {
        assertThrows(SyntaxErrorException.class, () -> RegexTranslator.compile("a", "uv"));
    }

    @Test
    public void test_unterminated_class_rejected() {
        assertThrows(SyntaxErrorException.class, () -> RegexTranslator.compile("[a-z", "v"));
    }

    @Test
    public void test_mixed_operators_rejected() {
        assertThrows(SyntaxErrorException.class, () -> RegexTranslator.compile("[\\p{L}&&[a-z]--[b]]", "v"));
    }

    @Test
    public void test_negated_class() {
        assertFalse(find("[^[a-z][A-Z]]", "M"));
        assertTrue(find("[^[a-z][A-Z]]", "5"));
    }

    @Test
    public void test_ascii_binary_property() {
        assertTrue(findFlags("\\p{ASCII}", "u", "A"));
        assertFalse(findFlags("\\p{ASCII}", "u", "é"));
        assertTrue(findFlags("\\P{ASCII}", "u", "é"));
    }

    @Test
    public void test_ascii_in_set_subtraction() {
        assertTrue(find("[\\p{ASCII}--[a-z]]", "A"));
        assertFalse(find("[\\p{ASCII}--[a-z]]", "a"));
    }

    @Test
    public void test_any_binary_property() {
        assertTrue(findFlags("\\p{Any}", "u", "é"));
    }

    @Test
    public void test_unsupported_property_still_throws() {
        assertThrows(SyntaxErrorException.class, () -> RegexTranslator.compile("\\p{Emoji}", "u"));
        assertThrows(SyntaxErrorException.class, () -> RegexTranslator.compile("\\p{Nope}", "u"));
    }

    @Test
    public void test_existing_properties_unchanged() {
        assertTrue(findFlags("\\p{Lu}", "u", "A"));
        assertTrue(findFlags("\\p{Script=Greek}", "u", "α"));
    }

    @Test
    public void test_ascii_hex_digit_binary_property() {
        assertTrue(findFlags("\\p{ASCII_Hex_Digit}", "u", "f"));
        assertFalse(findFlags("\\p{ASCII_Hex_Digit}", "u", "g"));
        assertTrue(findFlags("\\P{ASCII_Hex_Digit}", "u", "g"));
        assertTrue(find("[\\p{ASCII_Hex_Digit}]", "A"));
        assertFalse(find("[\\p{ASCII_Hex_Digit}]", "G"));
    }

    @Test
    public void test_ignore_case_folds_before_set_operations() {
        assertFalse(findFlags("[\\p{Any}--\\q{\\u212A}]", "iv", "k"));
        assertTrue(findFlags("[\\p{ASCII}&&\\q{\\u212A}]", "iv", "k"));
        assertFalse(findFlags("^[\\q{sk}--\\q{\\u017F\\u212A}]$", "iv", "sk"));
        assertTrue(findFlags("^[\\q{SK}&&\\q{\\u017F\\u212A}]$", "iv", "sk"));
        assertTrue(findFlags("^[\\q{sk}--\\q{\\u017F\\u212A}]$", "v", "sk"));
        assertTrue(findFlags("[\\p{gc=Lu}&&a]", "iv", "a"));
        assertFalse(findFlags("[[a-z]--[A-Z]]", "iv", "q"));
        assertTrue(findFlags("[[a-z]--[A-Z]]", "v", "q"));
        assertFalse(findFlags("[^\\q{a}]", "iv", "A"));
    }

    @Test
    public void test_a_complemented_property_folds_first_only_with_the_v_flag() {
        for (final var folded : new String[]{LONG_S, KELVIN, "S", "k"}) {
            assertFalse(findFlags("\\P{ASCII}", "iv", folded));
            assertFalse(findFlags("[\\P{ASCII}]", "iv", folded));
        }
        assertTrue(findFlags("\\P{ASCII}", "iv", "É"));
        assertTrue(findFlags("\\P{ASCII}", "iu", "S"));
        assertTrue(findFlags("\\P{ASCII}", "v", KELVIN));
    }

    @Test
    public void test_the_turkish_i_letters_have_no_simple_case_folding() {
        for (final var flags : new String[]{"i", "iu", "iv"}) {
            assertFalse(findFlags(DOTLESS_I, flags, "I"));
            assertFalse(findFlags(DOTLESS_I, flags, "i"));
            assertFalse(findFlags("i", flags, DOTTED_I));
            assertTrue(findFlags(DOTTED_I, flags, DOTTED_I));
            assertTrue(findFlags("I", flags, "i"));
        }
    }

    @Test
    public void test_buffer_boundaries_are_assertions_only_in_unicode_mode() {
        for (final var letter : new String[]{"A", "z", "Z"}) {
            assertTrue(findFlags("\\" + letter, "", letter));
            for (final var flags : new String[]{"u", "v"}) {
                assertTrue(findFlags("\\" + letter, flags, ""));
                assertThrows(SyntaxErrorException.class, () -> RegexTranslator.compile("\\" + letter + "+", flags));
                assertThrows(SyntaxErrorException.class, () -> RegexTranslator.compile("[\\" + letter + "]", flags));
            }
        }
    }
}
