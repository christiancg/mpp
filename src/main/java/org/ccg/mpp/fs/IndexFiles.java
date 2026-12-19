package org.ccg.mpp.fs;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import org.ccg.mpp.data.FieldIndexEntry;
import org.ccg.mpp.data.IndexKind;

public final class IndexFiles {
    private final FilePaths paths;
    private final FieldIndexStore store;

    IndexFiles(FilePaths paths) {
        this.paths = paths;
        this.store = new FieldIndexStore(paths);
    }

    public void writeRun(String projectName, String collName, String indexName, int run,
            List<? extends FieldIndexEntry<?>> sorted) throws IOException {
        store.writeIndexRun(projectName, collName, indexName, run, sorted);
    }

    public void mergeRuns(String projectName, String collName, String indexName, int runs) throws IOException {
        store.mergeIndexRuns(projectName, collName, indexName, runs);
    }

    public Set<String> equalsIds(String projectName, String collName, String fieldName, Class<?> type, List<?> values)
            throws IOException {
        final var index = paths.indexFile(projectName, collName, fieldName, IndexKind.fileLabel(type));
        return index == null ? null : IndexFileLookup.anyOfIds(index, type, values);
    }

    public Set<String> rangeIds(String projectName, String collName, String fieldName, Class<?> type,
            List<IndexFileLookup.Bound> bounds) throws IOException {
        final var index = paths.indexFile(projectName, collName, fieldName, IndexKind.fileLabel(type));
        return index == null ? null : IndexFileLookup.rangeIds(index, type, bounds);
    }

    public Set<String> complementIds(String projectName, String collName, String fieldName, Class<?> type,
            List<?> values) throws IOException {
        final var index = paths.indexFile(projectName, collName, fieldName, IndexKind.fileLabel(type));
        return index == null ? null : IndexFileLookup.complementIds(index, type, values);
    }

    public long equalsCount(String projectName, String collName, String fieldName, Class<?> type, List<?> values)
            throws IOException {
        final var index = paths.indexFile(projectName, collName, fieldName, IndexKind.fileLabel(type));
        return index == null ? IndexFileLookup.DECLINED : IndexFileLookup.anyOfCount(index, type, values);
    }

    public long rangeCount(String projectName, String collName, String fieldName, Class<?> type,
            List<IndexFileLookup.Bound> bounds) throws IOException {
        final var index = paths.indexFile(projectName, collName, fieldName, IndexKind.fileLabel(type));
        return index == null ? IndexFileLookup.DECLINED : IndexFileLookup.rangeCount(index, type, bounds);
    }

    public long idCount(String projectName, String collName, String fieldName, Class<?> type) throws IOException {
        final var index = paths.indexFile(projectName, collName, fieldName, IndexKind.fileLabel(type));
        return index == null ? IndexFileLookup.DECLINED : IndexFileLookup.idCount(index, type);
    }
}
