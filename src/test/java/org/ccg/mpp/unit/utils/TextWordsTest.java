package org.ccg.mpp.unit.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.ccg.mpp.utils.TextWords;
import org.junit.jupiter.api.Test;

public class TextWordsTest {
    @Test
    public void test_splits_on_punctuation_and_whitespace() {
        assertEquals(List.of("red", "shoes", "size", "42"), TextWords.words("Red-shoes, size 42!"));
    }

    @Test
    public void test_folds_case_and_diacritics() {
        assertEquals(List.of("cafe", "creme"), TextWords.words("Café CRÈME"));
    }

    @Test
    public void test_keeps_non_latin_letters() {
        assertEquals(List.of("αθηνα", "москва", "東京"), TextWords.words("Αθήνα Москва 東京"));
    }

    @Test
    public void test_empty_and_punctuation_only_give_no_words() {
        assertEquals(List.of(), TextWords.words(""));
        assertEquals(List.of(), TextWords.words(" ,.;-!? "));
    }

    @Test
    public void test_surrogate_pairs_stay_whole() {
        assertEquals(List.of("𝒜b", "c"), TextWords.words("𝒜b 😀 c"));
    }
}
