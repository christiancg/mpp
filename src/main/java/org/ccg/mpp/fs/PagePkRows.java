package org.ccg.mpp.fs;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import org.ccg.mpp.data.IdSearchable;
import org.ccg.mpp.data.PkIndexEntry;

final class PagePkRows {
    private PagePkRows() {
    }

    static List<PkIndexEntry> of(PkIndexStore store, List<PkIndexEntry> residentRows, String projectName,
            String collName, long page) throws IOException {
        return of(store, residentRows, projectName, collName, page, null);
    }

    static List<PkIndexEntry> of(PkIndexStore store, List<PkIndexEntry> residentRows, String projectName,
            String collName, long page, String excludedId) throws IOException {
        final var rows = residentRows != null && !(residentRows instanceof PointScannedRows)
                ? residentRows
                : store.readWholePkIndexFile(projectName, collName);
        final var onPage = new ArrayList<PkIndexEntry>();
        for (final var row : rows) {
            if (row.getPage() == page && !row.getValue().equals(excludedId)) {
                onPage.add(row);
            }
        }
        return onPage;
    }

    static List<PkIndexEntry> forLines(PkIndexStore store, List<PkIndexEntry> residentRows, String projectName,
            String collName, List<PageLines.Line> lines) throws IOException {
        if (!(residentRows instanceof PointScannedRows)) {
            return residentRows;
        }
        final var ids = new ArrayList<String>(lines.size());
        for (final var line : lines) {
            if (line.id() != null) {
                ids.add(line.id());
            }
        }
        final var rows = new ArrayList<>(store.rowsFor(projectName, collName, ids).values());
        rows.sort(Comparator.comparing(PkIndexEntry::getValue));
        return rows;
    }

    static PkIndexEntry rowOf(List<PkIndexEntry> rows, String id) {
        final var at = rows instanceof IdSearchable searchable
                ? searchable.search(id)
                : Collections.binarySearch(rows, id);
        return at < 0 ? null : rows.get(at);
    }

    static long liveBytes(List<PkIndexEntry> pageRows) {
        var live = 0L;
        for (final var row : pageRows) {
            live += row.getLength();
        }
        return live;
    }
}
