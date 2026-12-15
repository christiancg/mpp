package org.ccg.mpp.ops;

import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.ccg.mpp.bckg_ops.PendingIndexWrites;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.Transaction;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.index.IndexedValue;
import org.ccg.mpp.ops.req.agg.FieldOperatorType;
import org.ccg.mpp.ops.req.agg.operators.FieldOperator;
import org.ccg.mpp.ops.resp.OperationResponse;

public final class UniqueGuard {
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final PendingIndexWrites pendingIndexWrites = IocContainer.get(PendingIndexWrites.class);

    private final String projectName;
    private final String collName;
    private final String indexName;
    private final Map<String, JsonObject> overlay;
    private final Function<JsonObject, String> uniqueKeyReader;
    private final Map<String, String> writerByKey = new HashMap<>();
    private final Set<String> superseded;

    private UniqueGuard(String projectName, String collName, String indexName, Map<String, JsonObject> overlay) {
        this.projectName = projectName;
        this.collName = collName;
        this.indexName = indexName;
        this.overlay = overlay;
        this.uniqueKeyReader = IndexedValue.uniqueKeyReader(indexName);
        this.superseded = new HashSet<>(overlay.keySet());
    }

    static OperationResponse check(OperationType type, String projectName, String collName, List<JsonObject> documents)
            throws IOException {
        return check(type, projectName, collName, documents, null);
    }

    public static OperationResponse check(OperationType type, String projectName, String collName,
            List<JsonObject> documents, Map<String, JsonObject> overlay) throws IOException {
        for (final var indexName : new TreeSet<>(cache.getUniqueIndexes(projectName, collName))) {
            final var collision = new UniqueGuard(projectName, collName, indexName,
                    overlay == null ? Map.of() : overlay).firstCollision(documents);
            if (collision != null) {
                return new OperationResponse(type, ErrorCode.DUPLICATE_KEY, indexName + " (" + collision + ")");
            }
        }
        return null;
    }

    private String firstCollision(List<JsonObject> documents) throws IOException {
        for (final var document : documents) {
            final var id = idOf(document);
            superseded.add(id);
            final var key = uniqueKeyReader.apply(document);
            final var earlier = key == null ? null : writerByKey.putIfAbsent(key, id);
            if (earlier != null) {
                return collision(id, earlier);
            }
        }
        if (writerByKey.isEmpty()) {
            return null;
        }
        final var againstOverlay = collisionWithOverlay(documents);
        return againstOverlay != null ? againstOverlay : collisionWithCommitted(documents);
    }

    private String collisionWithOverlay(List<JsonObject> documents) {
        if (overlay.isEmpty()) {
            return null;
        }
        final var rewritten = new HashSet<String>();
        documents.forEach(document -> rewritten.add(idOf(document)));
        for (final var buffered : overlay.entrySet()) {
            if (!Transaction.isTombstone(buffered.getValue()) && !rewritten.contains(buffered.getKey())) {
                final var writer = writerOfKeyIn(buffered.getValue());
                if (writer != null) {
                    return collision(writer, buffered.getKey());
                }
            }
        }
        return null;
    }

    private String collisionWithCommitted(List<JsonObject> documents) throws IOException {
        final var suspects = new HashSet<>(pendingIndexWrites.idsFor(projectName, collName));
        final var held = idsHeldByIndex(documents);
        suspects.addAll(held == null ? idsFoundByScan() : held);
        suspects.removeAll(superseded);
        if (suspects.isEmpty()) {
            return null;
        }
        for (final var suspect : cache.getEntriesByIds(projectName, collName, suspects)) {
            final var writer = writerOfKeyIn(suspect.getData());
            if (writer != null) {
                return collision(writer, suspect.get_id());
            }
        }
        return null;
    }

    private Set<String> idsHeldByIndex(List<JsonObject> documents) throws IOException {
        if (cache.isIndexMissing(projectName, collName, indexName)) {
            return null;
        }
        final var keyReader = IndexedValue.keyReader(indexName);
        final var held = new HashSet<String>();
        for (final var document : documents) {
            final var key = keyReader.apply(document);
            if (!key.isJsonNull()) {
                final var ids = idsHolding(key);
                if (ids == null) {
                    return null;
                }
                held.addAll(ids);
            }
        }
        return held;
    }

    private Set<String> idsHolding(JsonBaseElement key) throws IOException {
        final var lookup = new FieldOperator(FieldOperatorType.EQUALS, indexName, key);
        final var ids = FilterOperatorHelper.idsHeldByIndex(lookup, projectName, collName);
        return ids == null && hasNoEntryOfTypeOf(key) ? Set.of() : ids;
    }

    private boolean hasNoEntryOfTypeOf(JsonBaseElement key) {
        final var indexed = IndexedValue.of(key);
        return !indexed.isHashed() && cache.isFieldIndexTypeAbsent(projectName, collName,
                Cache.memoizedIndexIdentifier(indexName, indexed.type()));
    }

    private Set<String> idsFoundByScan() throws IOException {
        try (var documents = cache.streamCollection(projectName, collName)) {
            return documents.filter(document -> writerOfKeyIn(document.getData()) != null).map(DbEntry::get_id)
                    .collect(Collectors.toSet());
        }
    }

    private String writerOfKeyIn(JsonObject holder) {
        final var key = uniqueKeyReader.apply(holder);
        return key == null ? null : writerByKey.get(key);
    }

    private static String collision(String refused, String holder) {
        return "document " + refused + " has the same value as " + holder;
    }

    private static String idOf(JsonObject document) {
        return document.get(Globals.PK_FIELD).asJsonString().getValue();
    }
}
