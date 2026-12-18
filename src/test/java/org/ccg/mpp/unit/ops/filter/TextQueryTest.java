package org.ccg.mpp.unit.ops.filter;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ops.filter.StringMatcher;
import org.ccg.mpp.ops.req.agg.TextMatchMode;
import org.ccg.mpp.ops.req.agg.operators.TextFieldOperator;
import org.junit.jupiter.api.Test;

public class TextQueryTest {
    private static StringMatcher text(String query, TextMatchMode mode, boolean prefix) {
        return StringMatcher.of(new TextFieldOperator("f", new JsonString(query), mode, prefix));
    }

    @Test
    public void test_all_needs_every_word() {
        final var query = text("red shoe", null, false);
        assertTrue(query.test("A shoe, bright RED"));
        assertFalse(query.test("red boot"));
    }

    @Test
    public void test_any_needs_one_word() {
        final var query = text("red shoe", TextMatchMode.ANY, false);
        assertTrue(query.test("red boot"));
        assertFalse(query.test("blue boot"));
    }

    @Test
    public void test_phrase_needs_consecutive_order() {
        final var query = text("red shoe", TextMatchMode.PHRASE, false);
        assertTrue(query.test("a red, shoe!"));
        assertFalse(query.test("shoe red"));
        assertFalse(query.test("red big shoe"));
        assertFalse(query.test("red"));
    }

    @Test
    public void test_prefix_matches_word_starts() {
        assertTrue(text("sho re", null, true).test("Red shoes"));
        assertFalse(text("hoe", null, true).test("Red shoes"));
        assertTrue(text("red sho", TextMatchMode.PHRASE, true).test("redder shoes"));
        assertTrue(text("bl sho", TextMatchMode.ANY, true).test("shoes"));
    }

    @Test
    public void test_word_boundaries_not_substrings() {
        assertFalse(text("cat", null, false).test("concatenate"));
    }

    @Test
    public void test_diacritics_and_case_are_ignored() {
        assertTrue(text("CAFE creme", null, false).test("Café crème"));
    }

    @Test
    public void test_many_words_use_the_same_rules() {
        final var all = text("one two three four five", null, false);
        assertTrue(all.test("five four three two one six"));
        assertFalse(all.test("one two three four"));
        final var any = text("one two three four five", TextMatchMode.ANY, false);
        assertTrue(any.test("five"));
        assertFalse(any.test("six"));
    }

    @Test
    public void test_query_without_words_refused() {
        assertNotNull(StringMatcher.refusalOf(new TextFieldOperator("f", new JsonString(" ,.! "), null, false)));
        assertNull(StringMatcher.refusalOf(new TextFieldOperator("f", new JsonString("ok"), null, false)));
    }
}
