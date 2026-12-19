package org.ccg.mpp.utils;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;

public final class TextWords {
    private TextWords() {
    }

    public static List<String> words(String text) {
        final var decomposed = Normalizer.normalize(text, Normalizer.Form.NFD);
        final var words = new ArrayList<String>();
        final var word = new StringBuilder();
        var i = 0;
        while (i < decomposed.length()) {
            final var codePoint = decomposed.codePointAt(i);
            i += Character.charCount(codePoint);
            if (Character.getType(codePoint) == Character.NON_SPACING_MARK) {
                continue;
            }
            if (Character.isLetterOrDigit(codePoint)) {
                word.appendCodePoint(CaseFolding.fold(codePoint));
            } else {
                emit(word, words);
            }
        }
        emit(word, words);
        return words;
    }

    private static void emit(StringBuilder word, List<String> words) {
        if (!word.isEmpty()) {
            words.add(word.toString());
            word.setLength(0);
        }
    }
}
