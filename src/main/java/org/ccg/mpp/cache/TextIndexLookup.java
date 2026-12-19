package org.ccg.mpp.cache;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.data.FieldIndexEntry;
import org.ccg.mpp.fs.FieldIndexLoader;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.filter.TextQuery;
import org.ccg.mpp.ops.req.agg.TextMatchMode;
import org.ccg.mpp.utils.SearchUtils;

final class TextIndexLookup {
    private static final ResourceLocking rl = IocContainer.get(ResourceLocking.class);
    private static final Comparator<FieldIndexEntry<String>> ORDER = FieldIndexLoader.orderFor(String.class);

    private TextIndexLookup() {
    }

    static Set<String> ids(UserCache userCache, String projectName, String collName, String indexName, TextQuery query)
            throws IOException {
        try {
            rl.lockIndexRead(projectName, collName, indexName);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while acquiring index read lock", e);
        }
        try {
            final var result = lockedIds(userCache, projectName, collName, indexName, query);
            if (result != null) {
                userCache.recordFieldIndexAccess(projectName, collName, indexName);
            }
            return result;
        } finally {
            rl.releaseIndexRead(projectName, collName, indexName);
        }
    }

    private static Set<String> lockedIds(UserCache userCache, String projectName, String collName, String indexName,
            TextQuery query) throws IOException {
        if (IndexFileReads.fromFile(userCache, projectName, collName, indexName, String.class)) {
            return query.prefix() ? null : fromFile(projectName, collName, indexName, query);
        }
        final var index = userCache.getFieldIndexAndLoadIfNecessary(projectName, collName, indexName, String.class);
        if (index == null) {
            return null;
        }
        final var perWord = new ArrayList<Set<String>>(query.words().size());
        for (final var word : query.words()) {
            perWord.add(query.prefix() ? withPrefix(index, word) : exactly(index, word));
        }
        return combined(perWord, query.mode());
    }

    private static Set<String> exactly(List<FieldIndexEntry<String>> index, String word) {
        final var at = ChunkedList.binarySearch(index, new FieldIndexEntry<>(null, null, word, Set.of()), ORDER);
        return at < 0 ? Set.of() : index.get(at).getIds();
    }

    private static Set<String> withPrefix(List<FieldIndexEntry<String>> index, String prefix) {
        return SearchUtils.findingMatching(index, word -> word.startsWith(prefix), prefix);
    }

    private static Set<String> fromFile(String projectName, String collName, String indexName, TextQuery query)
            throws IOException {
        final var perWord = new ArrayList<Set<String>>(query.words().size());
        for (final var word : query.words()) {
            final var ids = IndexFileReads.anyOfIds(projectName, collName, indexName, String.class, List.of(word));
            if (ids == null) {
                return null;
            }
            perWord.add(ids);
        }
        return combined(perWord, query.mode());
    }

    private static Set<String> combined(List<Set<String>> perWord, TextMatchMode mode) {
        if (mode == TextMatchMode.ANY) {
            final var union = new HashSet<String>();
            perWord.forEach(union::addAll);
            return union;
        }
        perWord.sort(Comparator.comparingInt(Set::size));
        final var intersection = new HashSet<>(perWord.getFirst());
        for (var i = 1; i < perWord.size() && !intersection.isEmpty(); i++) {
            intersection.retainAll(perWord.get(i));
        }
        return intersection;
    }
}
