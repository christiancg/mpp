package org.ccg.mpp.cache;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.ccg.mpp.config.Globals;

final class AbsentIndexTypes {
    private final Map<String, Set<String>> byCollection = new ConcurrentHashMap<>();

    boolean isAbsent(String collIdentifier, String indexIdentifier) {
        final var absent = byCollection.get(collIdentifier);
        return absent != null && absent.contains(indexIdentifier);
    }

    void remember(String collIdentifier, String indexIdentifier) {
        byCollection.computeIfAbsent(collIdentifier, _ -> ConcurrentHashMap.newKeySet()).add(indexIdentifier);
    }

    void forget(String collIdentifier, String indexIdentifier) {
        final var absent = byCollection.get(collIdentifier);
        if (absent != null) {
            absent.remove(indexIdentifier);
        }
    }

    void forgetField(String collIdentifier, String fieldName) {
        final var absent = byCollection.get(collIdentifier);
        if (absent != null) {
            final var prefix = fieldName + Globals.COLL_IDENTIFIER_SEPARATOR;
            absent.removeIf(identifier -> identifier.startsWith(prefix));
        }
    }

    void forgetCollection(String collIdentifier) {
        byCollection.remove(collIdentifier);
    }

    void forgetProject(String projectName) {
        final var prefix = projectName + Globals.COLL_IDENTIFIER_SEPARATOR;
        byCollection.keySet().removeIf(key -> key.startsWith(prefix));
    }
}
