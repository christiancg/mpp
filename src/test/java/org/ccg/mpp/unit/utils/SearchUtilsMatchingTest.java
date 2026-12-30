package org.ccg.mpp.unit.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import org.ccg.mpp.cache.ChunkedList;
import org.ccg.mpp.data.FieldIndexEntry;
import org.ccg.mpp.fs.FieldIndexLoader;
import org.ccg.mpp.utils.CaseFolding;
import org.ccg.mpp.utils.SearchUtils;
import org.junit.jupiter.api.Test;

public class SearchUtilsMatchingTest {
    private static List<FieldIndexEntry<String>> sorted(String... keys) {
        final var entries = new ArrayList<FieldIndexEntry<String>>();
        for (final var key : keys) {
            entries.add(new FieldIndexEntry<>("project", "coll", key, Set.of("id-" + key)));
        }
        entries.sort(FieldIndexLoader.orderFor(String.class));
        return entries;
    }

    private static Set<String> fullWalk(List<FieldIndexEntry<String>> entries, Predicate<String> test) {
        final var ids = new HashSet<String>();
        for (final var entry : entries) {
            if (test.test(entry.getValue())) {
                ids.addAll(entry.getIds());
            }
        }
        return ids;
    }

    @Test
    public void test_a_prefix_slice_equals_a_full_walk() {
        final var entries = sorted("ann", "ANN", "Ann", "aNNa", "anb", "am", "b", "", "Kelvin", "kelvin", "ſun", "sun",
                "Sun", "zz");
        for (final var prefix : List.of("ann", "Ann", "an", "kel", "sun", "s", "zz", "zzz", "a")) {
            final Predicate<String> caseSensitive = key -> key.startsWith(prefix);
            assertEquals(fullWalk(entries, caseSensitive), SearchUtils.findingMatching(entries, caseSensitive, prefix),
                    prefix);
            final Predicate<String> caseInsensitive = key -> CaseFolding.startsWithFolded(key, prefix);
            assertEquals(fullWalk(entries, caseInsensitive),
                    SearchUtils.findingMatching(entries, caseInsensitive, prefix), prefix);
        }
    }

    @Test
    public void test_keys_differing_only_in_case_are_inside_the_slice_but_still_tested() {
        final var entries = sorted("ann", "ANN", "Ann", "aNNa");

        assertEquals(Set.of("id-Ann"), SearchUtils.findingMatching(entries, key -> key.startsWith("Ann"), "Ann"));
    }

    @Test
    public void test_a_prefix_past_the_end_gives_nothing() {
        assertEquals(Set.of(), SearchUtils.findingMatching(sorted("a", "b"), _ -> true, "c"));
        assertEquals(Set.of(), SearchUtils.findingMatching(List.of(), _ -> true, "c"));
    }

    @Test
    public void test_an_empty_prefix_walks_every_key() {
        final var entries = sorted("a", "B", "c");

        assertEquals(Set.of("id-a", "id-B", "id-c"), SearchUtils.findingMatching(entries, _ -> true, ""));
    }

    @Test
    public void test_chunked_lists_answer_like_plain_lists() {
        final var keys = new ArrayList<String>();
        for (var i = 0; i < 3_000; i++) {
            keys.add(String.format("%s%04d", i % 2 == 0 ? "k" : "K", i));
        }
        final var plain = sorted(keys.toArray(String[]::new));
        final var chunked = ChunkedList.copyOf(plain);
        final Predicate<String> test = key -> key.startsWith("k1");

        assertEquals(SearchUtils.findingMatching(plain, test, "k1"), SearchUtils.findingMatching(chunked, test, "k1"));
        assertEquals(fullWalk(plain, test), SearchUtils.findingMatching(chunked, test, "k1"));
    }

    @Test
    public void test_starts_with_folded() {
        assertTrue(CaseFolding.startsWithFolded("Annie", "aNN"));
        assertTrue(CaseFolding.startsWithFolded("anything", ""));
        assertTrue(CaseFolding.startsWithFolded("Kelvin", "kel"));
        assertFalse(CaseFolding.startsWithFolded("an", "ann"));
        assertFalse(CaseFolding.startsWithFolded("abc", "abd"));
        assertTrue(CaseFolding.startsWithFolded("😀x", "😀"));
    }
}
