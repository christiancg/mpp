package org.ccg.mpp.fs;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.PkIndexEntry;
import org.ccg.mpp.log.Logger;

final class PkIndexStore {
    private static final Logger logger = Logger.logFor(PkIndexStore.class);
    private static final long DELETED = -1L;
    private static final int VERSION_SCAN_CHUNK = 1 << 20;
    private static final Map<String, PkFileState> fileStates = new ConcurrentHashMap<>();
    private static final Set<String> behindAVacuum = ConcurrentHashMap.newKeySet();

    private final FilePaths paths;
    private final WriteAheadLog wal;
    private volatile RetiredCopies retiredCopies = RetiredCopies.NONE;

    record PkFileState(long length, FileTime modified, long liveRows, long deadRows, boolean written) {
        boolean missing() {
            return !written() && modified() == null;
        }

        boolean needsCompaction() {
            return deadRows >= Math.max(liveRows, Globals.PK_LOG_MIN_DEAD_ROWS);
        }
    }

    record Folded(List<PkIndexEntry> live, int rows, boolean malformed, boolean torn) {
        boolean unrecognised() {
            return malformed && rows == 0;
        }

        boolean needsRewrite() {
            return malformed || torn || rows - live.size() >= Math.max(live.size(), Globals.PK_LOG_MIN_DEAD_ROWS);
        }
    }

    PkIndexStore(FilePaths paths) {
        this.paths = paths;
        this.wal = new WriteAheadLog(paths);
    }

    WriteAheadLog wal() {
        return wal;
    }

    RetiredCopies retiredCopies() {
        return retiredCopies;
    }

    void onRetiredCopies(RetiredCopies listener) {
        this.retiredCopies = listener;
    }

    record PkAppend(File file, PkFileState before, long offset) {
    }

    void appendRows(String projectName, String collName, List<PkIndexEntry> rows) throws IOException {
        if (rows.isEmpty()) {
            return;
        }
        final var plan = new WalPlan(paths, this, projectName, collName);
        rows.forEach(plan::insertRow);
        plan.commit();
    }

    void appendReplacements(String projectName, String collName, List<PkIndexEntry> rows) throws IOException {
        if (rows.isEmpty()) {
            return;
        }
        final var plan = new WalPlan(paths, this, projectName, collName);
        rows.forEach(plan::replaceRow);
        plan.commit();
    }

    PkAppend prepareAppend(String projectName, String collName) throws IOException {
        final var indexFile = paths.pkIndexFile(projectName, collName);
        final var before = trustedOrHealed(projectName, collName, indexFile);
        if (before == null || before.missing()) {
            OwnerOnly.ensureOwnerOnlyFile(indexFile.toPath());
            return new PkAppend(indexFile, before, indexFile.length());
        }
        return new PkAppend(indexFile, before, before.length());
    }

    void appended(String projectName, String collName, PkAppend append, long bytes, int rowCount, long liveDelta) {
        final var before = append.before();
        if (before == null || before.length() != append.offset()) {
            forget(append.file());
            return;
        }
        final var after = new PkFileState(append.offset() + bytes, null, before.liveRows() + liveDelta,
                before.deadRows() + rowCount - liveDelta, true);
        fileStates.put(append.file().getAbsolutePath(), after);
        if (after.needsCompaction()) {
            compact(projectName, collName, append.file());
        }
    }

    private PkFileState trustedOrHealed(String projectName, String collName, File indexFile) throws IOException {
        final var known = trusted(indexFile);
        if (known != null) {
            return known;
        }
        var folded = fold(projectName, collName, indexFile);
        if (!folded.unrecognised() && folded.needsRewrite()) {
            folded = healed(projectName, collName, indexFile);
        }
        if (folded.unrecognised()) {
            throw new IOException(
                    "No line in " + indexFile.getName() + " could be read as a primary-key index entry, so it is"
                            + " not the file this write expects; refusing to append to it. Rebuild it with REINDEX and"
                            + " \"primaryKey\": true, or repair or restore it");
        }
        return trusted(indexFile);
    }

    private void compact(String projectName, String collName, File indexFile) {
        try {
            final var folded = checkpointedFold(projectName, collName, indexFile);
            if (folded.unrecognised()) {
                forget(indexFile);
                return;
            }
            writeRows(indexFile, folded.live());
        } catch (IOException e) {
            forget(indexFile);
            logger.warning("Appended to " + indexFile.getName() + " but could not compact it; the rows it holds are"
                    + " all valid, and the next append rewrites it first and is refused while that keeps failing: "
                    + e.getMessage());
        }
    }

    boolean rewriteRows(String projectName, String collectionName, UnaryOperator<List<PkIndexEntry>> change)
            throws IOException {
        final var indexFile = paths.pkIndexFile(projectName, collectionName);
        final var lock = FileLocks.lockWrite(indexFile);
        try {
            final var folded = checkpointedFold(projectName, collectionName, indexFile);
            if (folded.unrecognised()) {
                return false;
            }
            final var changed = change.apply(new ArrayList<>(folded.live()));
            changed.sort(Comparator.comparing(PkIndexEntry::getValue));
            writeRows(indexFile, changed);
            return true;
        } finally {
            lock.unlock();
        }
    }

    void replaceAll(String projectName, String collectionName, List<PkIndexEntry> entries) throws IOException {
        final var indexFile = paths.pkIndexFile(projectName, collectionName);
        final var lock = FileLocks.lockWrite(indexFile);
        try {
            final var sorted = new ArrayList<>(entries);
            sorted.sort(Comparator.comparing(PkIndexEntry::getValue));
            wal.checkpoint(projectName, collectionName);
            writeRows(indexFile, sorted);
            wal.checkpoint(projectName, collectionName);
        } finally {
            lock.unlock();
        }
    }

    private Folded checkpointedFold(String projectName, String collName, File indexFile) throws IOException {
        wal.checkpoint(projectName, collName);
        return indexFile.exists()
                ? fold(projectName, collName, indexFile)
                : new Folded(new ArrayList<>(), 0, false, false);
    }

    private Folded healed(String projectName, String collName, File indexFile) throws IOException {
        final var refolded = checkpointedFold(projectName, collName, indexFile);
        if (!refolded.unrecognised() && refolded.needsRewrite()) {
            writeRows(indexFile, refolded.live());
        }
        return refolded;
    }

    private static void writeRows(File indexFile, List<PkIndexEntry> rows) throws IOException {
        forget(indexFile);
        FileLocks.rewriteFileAtomically(indexFile.toPath(), out -> {
            final var lines = new PkLineWriter(out);
            for (final var row : rows) {
                lines.write(row);
            }
        });
        remember(indexFile, rows.size(), 0L);
    }

    List<PkIndexEntry> readWholePkIndexFile(String projectName, String collectionName) throws IOException {
        final var folded = readHealed(projectName, collectionName);
        if (folded.unrecognised()) {
            throw new IOException("No line in " + paths.pkIndexFile(projectName, collectionName).getName()
                    + " could be read as a primary-key index entry; it is left untouched. Rebuild it with REINDEX and"
                    + " \"primaryKey\": true, or repair or restore it, before reading or writing " + projectName + "|"
                    + collectionName);
        }
        return folded.live();
    }

    Map<String, PkIndexEntry> rowsFor(String projectName, String collectionName, Collection<String> ids)
            throws IOException {
        if (ids.isEmpty()) {
            return Map.of();
        }
        final var indexFile = paths.pkIndexFile(projectName, collectionName);
        requireCurrent(projectName, collectionName, indexFile);
        final var readLock = FileLocks.lockRead(indexFile);
        try (var in = Files.newInputStream(indexFile.toPath())) {
            return PkPointScan.rowsFor(in, indexFile, projectName, collectionName, ids);
        } catch (NoSuchFileException e) {
            return Map.of();
        } finally {
            readLock.unlock();
        }
    }

    OptionalLong trustedLiveRows(String projectName, String collectionName) {
        final var state = trusted(paths.pkIndexFile(projectName, collectionName));
        return state == null ? OptionalLong.empty() : OptionalLong.of(state.liveRows());
    }

    Optional<List<PkIndexEntry>> readRecognisedPkIndex(String projectName, String collectionName) throws IOException {
        final var folded = readHealed(projectName, collectionName);
        return folded.unrecognised() ? Optional.empty() : Optional.of(folded.live());
    }

    long highestVersion(String projectName, String collectionName) throws IOException {
        final var indexFile = paths.pkIndexFile(projectName, collectionName);
        if (!indexFile.exists()) {
            return 0L;
        }
        final var readLock = FileLocks.lockRead(indexFile);
        try (var in = Files.newInputStream(indexFile.toPath())) {
            final var scan = new VersionScan();
            var buffer = new byte[VERSION_SCAN_CHUNK];
            var filled = 0;
            while (true) {
                final var read = in.read(buffer, filled, buffer.length - filled);
                if (read < 0) {
                    break;
                }
                filled += read;
                final var consumed = scan.lines(buffer, filled);
                System.arraycopy(buffer, consumed, buffer, 0, filled - consumed);
                filled -= consumed;
                if (filled == buffer.length) {
                    buffer = Arrays.copyOf(buffer, buffer.length * 2);
                }
            }
            if (scan.malformed && scan.recognised == 0) {
                throw new IOException(
                        "No line in " + indexFile.getName() + " could be read as a primary-key index entry");
            }
            return scan.highest;
        } finally {
            readLock.unlock();
        }
    }

    private static final class VersionScan {
        private long highest;
        private long recognised;
        private boolean malformed;

        int lines(byte[] bytes, int filled) {
            var start = 0;
            for (var index = 0; index < filled; index++) {
                if (bytes[index] == '\n' || bytes[index] == '\r') {
                    line(bytes, start, index);
                    start = index + 1;
                }
            }
            return start;
        }

        private void line(byte[] bytes, int start, int end) {
            if (end == start) {
                return;
            }
            if (PkIndexEntry.isDeleteRow(bytes, start, end)) {
                recognised++;
                return;
            }
            try {
                highest = Math.max(highest, PkIndexEntry.versionOf(bytes, start, end));
                recognised++;
            } catch (IllegalArgumentException e) {
                malformed = true;
            }
        }
    }

    void markBehindAVacuum(String projectName, String collectionName) {
        behindAVacuum.add(paths.pkIndexFile(projectName, collectionName).getAbsolutePath());
    }

    boolean clearBehindAVacuum(String projectName, String collectionName) {
        return behindAVacuum.remove(paths.pkIndexFile(projectName, collectionName).getAbsolutePath());
    }

    private static void requireCurrent(String projectName, String collectionName, File indexFile) throws IOException {
        if (!behindAVacuum.isEmpty() && behindAVacuum.contains(indexFile.getAbsolutePath())) {
            throw new IOException("The primary-key index of " + projectName + "|" + collectionName
                    + " is behind a page vacuum whose"
                    + " moved rows could not be recorded, so its positions are stale; the collection's next use, or a"
                    + " restart, re-derives them from the vacuum's open intent");
        }
    }

    private Folded readHealed(String projectName, String collectionName) throws IOException {
        final var indexFile = paths.pkIndexFile(projectName, collectionName);
        requireCurrent(projectName, collectionName, indexFile);
        if (!indexFile.exists()) {
            return new Folded(new ArrayList<>(), 0, false, false);
        }
        final Folded folded;
        final var readLock = FileLocks.lockRead(indexFile);
        try {
            folded = fold(projectName, collectionName, indexFile);
        } finally {
            readLock.unlock();
        }
        if (folded.unrecognised()) {
            logger.error("No line in " + indexFile.getName()
                    + " could be read as a primary-key index entry, so it is not"
                    + " the file this loader expects; leaving it untouched, because it must never be rewritten from a"
                    + " read that understood none of it. REINDEX with \"primaryKey\": true rebuilds it from the pages.");
            return folded;
        }
        if (!folded.needsRewrite()) {
            return folded;
        }
        final var writeLock = FileLocks.lockWrite(indexFile);
        try {
            final var refolded = fold(projectName, collectionName, indexFile);
            if (refolded.unrecognised() || !refolded.needsRewrite()) {
                return refolded;
            }
            return healed(projectName, collectionName, indexFile);
        } catch (RewriteOpenException deferred) {
            logger.info("Left " + indexFile.getName() + " unhealed for now: " + deferred.getMessage());
            return fold(projectName, collectionName, indexFile);
        } finally {
            writeLock.unlock();
        }
    }

    private static Folded fold(String projectName, String collectionName, File indexFile) throws IOException {
        final var bytes = Files.readAllBytes(indexFile.toPath());
        final var rows = new ArrayList<PkIndexEntry>();
        var malformed = false;
        var torn = false;
        var start = 0;
        while (start < bytes.length) {
            final var end = FileLocks.lineEnd(bytes, start);
            if (end >= bytes.length) {
                torn = true;
                logger.warning("Dropping the unterminated last line of " + indexFile.getName()
                        + ": it was torn by an interrupted append");
                break;
            }
            if (end > start) {
                final var row = parseRow(projectName, collectionName, bytes, start, end, indexFile);
                if (row == null) {
                    malformed = true;
                } else {
                    rows.add(row);
                }
            }
            start = FileLocks.nextLineStart(bytes, end);
        }
        final var rowCount = rows.size();
        rows.sort(Comparator.comparing(PkIndexEntry::getValue));
        keepLastLiveRowOfEachId(rows);
        if (malformed || torn) {
            forget(indexFile);
        } else {
            remember(indexFile, rows.size(), rowCount - rows.size());
        }
        return new Folded(rows, rowCount, malformed, torn);
    }

    private static PkIndexEntry parseRow(String projectName, String collectionName, byte[] bytes, int start, int end,
            File indexFile) {
        try {
            final var deletedId = PkIndexEntry.deletedIdOf(bytes, start, end);
            if (deletedId != null) {
                return new PkIndexEntry(projectName, collectionName, deletedId, 0L, DELETED, 0L, 0L);
            }
            return PkIndexEntry.fromIndexFileBytes(projectName, collectionName, bytes, start, end);
        } catch (Exception e) {
            logger.warning(
                    "Removing malformed primary-key index entry in " + indexFile.getName() + ": " + e.getMessage());
            return null;
        }
    }

    private static void keepLastLiveRowOfEachId(List<PkIndexEntry> sortedInFileOrder) {
        var kept = 0;
        for (final var row : sortedInFileOrder) {
            if (kept > 0 && sortedInFileOrder.get(kept - 1).getValue().equals(row.getValue())) {
                sortedInFileOrder.set(kept - 1, row);
            } else {
                sortedInFileOrder.set(kept++, row);
            }
        }
        var live = 0;
        for (var index = 0; index < kept; index++) {
            final var row = sortedInFileOrder.get(index);
            if (row.getLength() != DELETED) {
                sortedInFileOrder.set(live++, row);
            }
        }
        sortedInFileOrder.subList(live, sortedInFileOrder.size()).clear();
    }

    private static PkFileState trusted(File indexFile) {
        final var known = fileStates.get(indexFile.getAbsolutePath());
        if (known != null && known.written()) {
            return known;
        }
        final BasicFileAttributes attributes;
        try {
            attributes = Files.readAttributes(indexFile.toPath(), BasicFileAttributes.class);
        } catch (NoSuchFileException e) {
            return new PkFileState(0L, null, 0L, 0L, false);
        } catch (IOException e) {
            return null;
        }
        if (known == null || known.modified() == null) {
            return null;
        }
        return attributes.size() == known.length() && attributes.lastModifiedTime().equals(known.modified())
                ? known
                : null;
    }

    private static void remember(File indexFile, long liveRows, long deadRows) {
        try {
            final var attributes = Files.readAttributes(indexFile.toPath(), BasicFileAttributes.class);
            fileStates.put(indexFile.getAbsolutePath(),
                    new PkFileState(attributes.size(), attributes.lastModifiedTime(), liveRows, deadRows, false));
        } catch (IOException e) {
            forget(indexFile);
        }
    }

    private static void forget(File indexFile) {
        fileStates.remove(indexFile.getAbsolutePath());
    }

    static void forgetState(File indexFile) {
        forget(indexFile);
    }

    static void forgetUnder(File folder) {
        final var prefix = folder.getAbsolutePath() + File.separator;
        fileStates.keySet().removeIf(path -> path.startsWith(prefix));
        behindAVacuum.removeIf(path -> path.startsWith(prefix));
    }
}
