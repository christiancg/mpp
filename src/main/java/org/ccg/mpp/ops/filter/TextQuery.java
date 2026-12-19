package org.ccg.mpp.ops.filter;

import java.util.HashSet;
import java.util.List;
import org.ccg.mpp.ops.req.agg.TextMatchMode;
import org.ccg.mpp.utils.TextWords;

public final class TextQuery implements StringMatcher {
    private static final int WORDS_BEFORE_A_SET = 4;

    private final List<String> words;
    private final TextMatchMode mode;
    private final boolean prefix;

    private TextQuery(List<String> words, TextMatchMode mode, boolean prefix) {
        this.words = words;
        this.mode = mode;
        this.prefix = prefix;
    }

    static TextQuery of(String query, TextMatchMode mode, boolean prefix) {
        final var words = TextWords.words(query);
        if (words.isEmpty()) {
            throw new IllegalArgumentException("The TEXT query has no words");
        }
        return new TextQuery(List.copyOf(words), mode == null ? TextMatchMode.ALL : mode, prefix);
    }

    @Override
    public boolean test(String value) {
        final var fieldWords = TextWords.words(value);
        return switch (mode) {
            case ALL -> everyWordFound(fieldWords);
            case ANY -> anyWordFound(fieldWords);
            case PHRASE -> phraseFound(fieldWords);
        };
    }

    public List<String> words() {
        return words;
    }

    public TextMatchMode mode() {
        return mode;
    }

    public boolean prefix() {
        return prefix;
    }

    @Override
    public String literalPrefix() {
        return "";
    }

    private boolean everyWordFound(List<String> fieldWords) {
        if (usesSet()) {
            return new HashSet<>(fieldWords).containsAll(words);
        }
        for (final var word : words) {
            if (!found(word, fieldWords)) {
                return false;
            }
        }
        return true;
    }

    private boolean anyWordFound(List<String> fieldWords) {
        if (usesSet()) {
            final var present = new HashSet<>(fieldWords);
            return words.stream().anyMatch(present::contains);
        }
        for (final var word : words) {
            if (found(word, fieldWords)) {
                return true;
            }
        }
        return false;
    }

    private boolean phraseFound(List<String> fieldWords) {
        for (var start = 0; start + words.size() <= fieldWords.size(); start++) {
            if (phraseStartsAt(fieldWords, start)) {
                return true;
            }
        }
        return false;
    }

    private boolean phraseStartsAt(List<String> fieldWords, int start) {
        for (var offset = 0; offset < words.size(); offset++) {
            if (!wordMatches(words.get(offset), fieldWords.get(start + offset))) {
                return false;
            }
        }
        return true;
    }

    private boolean usesSet() {
        return !prefix && words.size() > WORDS_BEFORE_A_SET;
    }

    private boolean found(String word, List<String> fieldWords) {
        for (final var fieldWord : fieldWords) {
            if (wordMatches(word, fieldWord)) {
                return true;
            }
        }
        return false;
    }

    private boolean wordMatches(String queryWord, String fieldWord) {
        return prefix ? fieldWord.startsWith(queryWord) : fieldWord.equals(queryWord);
    }
}
