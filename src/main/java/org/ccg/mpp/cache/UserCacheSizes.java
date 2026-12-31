package org.ccg.mpp.cache;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.FieldIndexEntry;

final class UserCacheSizes {
    static final long DRIFT_FRACTION = 10L;

    private final Footprint footprint = new Footprint();
    private final Map<String, SizeCell> fieldIndexCells = new ConcurrentHashMap<>();
    private final Map<String, Drift> fieldIndexDrift = new ConcurrentHashMap<>();
    private final Map<String, RefusedPk> refusedPk = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Long>> refusedFieldIndexes = new ConcurrentHashMap<>();

    record RefusedPk(long bytesPerEntry, long rows, boolean displaced) {
        long bytes() {
            return bytesPerEntry * rows;
        }
    }

    private record Drift(long measuredIds, long changedIds) {
        boolean isDue() {
            return changedIds >= Math.max(1L, measuredIds / DRIFT_FRACTION);
        }
    }

    Footprint footprint() {
        return footprint;
    }

    long measureFieldIndex(String collIdentifier, String indexKey, List<FieldIndexEntry<?>> entries) {
        final var measured = CacheSizeEstimator.estimateFieldIndexSize(entries) - SharedIdLists.sharedBytesOf(entries);
        final var cell = fieldIndexCells.get(fieldIndexKey(collIdentifier, indexKey));
        if (cell != null) {
            cell.set(measured);
            rememberDrift(collIdentifier, indexKey, entries);
        }
        return measured;
    }

    void rememberMeasuredFieldIndex(String collIdentifier, String indexKey, long bytes,
            List<FieldIndexEntry<?>> entries) {
        cellOf(collIdentifier, indexKey).set(bytes);
        rememberDrift(collIdentifier, indexKey, entries);
    }

    private void rememberDrift(String collIdentifier, String indexKey, List<FieldIndexEntry<?>> entries) {
        var ids = 0L;
        for (final var entry : entries) {
            final var entryIds = entry.getIds();
            ids += entryIds == null ? 0 : entryIds.size();
        }
        fieldIndexDrift.put(fieldIndexKey(collIdentifier, indexKey), new Drift(ids, 0L));
    }

    private SizeCell cellOf(String collIdentifier, String indexKey) {
        return fieldIndexCells.computeIfAbsent(fieldIndexKey(collIdentifier, indexKey),
                _ -> footprint.newCell(AccessKind.FIELD_INDEX));
    }

    boolean needsMeasure(String collIdentifier, String indexKey) {
        final var drift = fieldIndexDrift.get(fieldIndexKey(collIdentifier, indexKey));
        return drift == null || drift.isDue();
    }

    void adjustFieldIndex(String collIdentifier, String indexKey, int previousCount, int entryCount, long deltaBytes,
            int changedIds) {
        final var total = rememberedFieldIndexBytes(collIdentifier, indexKey, previousCount) + deltaBytes;
        cellOf(collIdentifier, indexKey).set(Math.max(0L, total));
        final var changed = Math.abs((long) entryCount - previousCount) + changedIds;
        fieldIndexDrift.computeIfPresent(fieldIndexKey(collIdentifier, indexKey),
                (_, drift) -> new Drift(drift.measuredIds(), drift.changedIds() + changed));
    }

    long rememberedFieldIndexBytes(String collIdentifier, String indexKey, int entryCount) {
        final var cell = fieldIndexCells.get(fieldIndexKey(collIdentifier, indexKey));
        return cell != null ? cell.bytes() : CacheSizeEstimator.estimateFieldIndexSizeByCount(entryCount);
    }

    void forgetFieldIndex(String collIdentifier, String indexKey) {
        final var key = fieldIndexKey(collIdentifier, indexKey);
        retire(fieldIndexCells.remove(key));
        fieldIndexDrift.remove(key);
    }

    void forgetFieldIndexAllTypes(String collIdentifier, String fieldName) {
        final var fieldKey = fieldIndexKey(collIdentifier, fieldName);
        final var typePrefix = fieldKey + Globals.COLL_IDENTIFIER_SEPARATOR;
        forgetWhere(key -> key.equals(fieldKey) || key.startsWith(typePrefix));
    }

    void forgetCollection(String collIdentifier) {
        refusedPk.remove(collIdentifier);
        refusedFieldIndexes.remove(collIdentifier);
        forgetByPrefix(collIdentifier + Globals.COLL_IDENTIFIER_SEPARATOR);
    }

    void forgetByPrefix(String prefix) {
        refusedPk.keySet().removeIf(key -> key.startsWith(prefix));
        refusedFieldIndexes.keySet().removeIf(key -> key.startsWith(prefix));
        forgetWhere(key -> key.startsWith(prefix));
    }

    private void forgetWhere(Predicate<String> forgotten) {
        for (final var key : List.copyOf(fieldIndexCells.keySet())) {
            if (forgotten.test(key)) {
                retire(fieldIndexCells.remove(key));
            }
        }
        fieldIndexDrift.keySet().removeIf(forgotten);
    }

    private static void retire(SizeCell cell) {
        if (cell != null) {
            cell.retire();
        }
    }

    void refusePk(String collIdentifier, long bytesPerEntry, long rows) {
        refusedPk.put(collIdentifier, new RefusedPk(bytesPerEntry, rows, false));
    }

    void displacePk(String collIdentifier, long bytesPerEntry, long rows) {
        refusedPk.put(collIdentifier, new RefusedPk(bytesPerEntry, rows, true));
    }

    RefusedPk refusedPk(String collIdentifier) {
        return refusedPk.get(collIdentifier);
    }

    void clearRefusedPk(String collIdentifier) {
        refusedPk.remove(collIdentifier);
    }

    void refuseFieldIndex(String collIdentifier, String indexKey, long bytes) {
        refusedFieldIndexes.computeIfAbsent(collIdentifier, _ -> new ConcurrentHashMap<>()).put(indexKey, bytes);
    }

    Long refusedFieldIndexBytes(String collIdentifier, String indexKey) {
        final var refused = refusedFieldIndexes.get(collIdentifier);
        return refused == null ? null : refused.get(indexKey);
    }

    Set<String> fieldsWithRefusedTypes(String collIdentifier) {
        final var refused = refusedFieldIndexes.get(collIdentifier);
        if (refused == null || refused.isEmpty()) {
            return Set.of();
        }
        final var fields = new HashSet<String>();
        for (final var indexKey : refused.keySet()) {
            fields.add(CachedItem.indexedFieldOf(indexKey));
        }
        return fields;
    }

    void clearRefusedFieldIndex(String collIdentifier, String indexKey) {
        final var refused = refusedFieldIndexes.get(collIdentifier);
        if (refused != null) {
            refused.remove(indexKey);
        }
    }

    void clearRefusedField(String collIdentifier, String fieldName) {
        final var refused = refusedFieldIndexes.get(collIdentifier);
        if (refused != null) {
            refused.keySet().removeIf(indexKey -> CachedItem.indexedFieldOf(indexKey).equals(fieldName));
        }
    }

    private static String fieldIndexKey(String collIdentifier, String indexKey) {
        return collIdentifier + Globals.COLL_IDENTIFIER_SEPARATOR + indexKey;
    }
}
