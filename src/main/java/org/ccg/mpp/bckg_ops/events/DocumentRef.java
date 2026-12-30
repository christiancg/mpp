package org.ccg.mpp.bckg_ops.events;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.ops.index.IndexedValue;

public record DocumentRef(String id, long page, long byteSize, long previousByteSize,
        Map<String, IndexedValue> priorIndexed) {
    public DocumentRef(String id, long page, long byteSize, long previousByteSize) {
        this(id, page, byteSize, previousByteSize, null);
    }

    public static DocumentRef of(DbEntry entry) {
        return of(entry, null);
    }

    public static DocumentRef of(DbEntry entry, Map<String, IndexedValue> priorIndexed) {
        final long byteSize = entry.byteSize();
        return new DocumentRef(entry.get_id(), entry.getPage(), byteSize, entry.getPreviousByteSize(), priorIndexed);
    }

    public static List<DocumentRef> allOf(List<DbEntry> entries) {
        return allOf(entries, null);
    }

    public static List<DocumentRef> allOf(List<DbEntry> entries, Map<String, Map<String, IndexedValue>> priorsById) {
        final var refs = new ArrayList<DocumentRef>(entries.size());
        for (final var entry : entries) {
            refs.add(of(entry, priorsById == null ? null : priorsById.get(entry.get_id())));
        }
        return refs;
    }
}
