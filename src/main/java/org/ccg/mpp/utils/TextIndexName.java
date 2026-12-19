package org.ccg.mpp.utils;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class TextIndexName {
    public static final String SUFFIX = "~text";

    private TextIndexName() {
    }

    public static String of(String fieldName) {
        return fieldName + SUFFIX;
    }

    public static boolean isText(String indexName) {
        return indexName != null && indexName.endsWith(SUFFIX);
    }

    public static Set<String> namesIn(Collection<String> indexNames) {
        Set<String> textNames = null;
        for (final var indexName : indexNames) {
            if (isText(indexName)) {
                if (textNames == null) {
                    textNames = new HashSet<>();
                }
                textNames.add(indexName);
            }
        }
        return textNames == null ? Set.of() : textNames;
    }

    public static String fieldOf(String indexName) {
        return indexName.substring(0, indexName.length() - SUFFIX.length());
    }

    public static String displayName(String indexName) {
        return isText(indexName) ? fieldOf(indexName) : indexName;
    }

    public static List<String> displayNames(List<String> indexNames) {
        return indexNames.stream().map(TextIndexName::displayName).toList();
    }
}
