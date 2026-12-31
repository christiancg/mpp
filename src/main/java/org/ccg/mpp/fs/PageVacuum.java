package org.ccg.mpp.fs;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongFunction;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.PkIndexEntry;
import org.ccg.mpp.fault.FaultInjector;
import org.ccg.mpp.fault.FaultPoint;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;

final class PageVacuum {
    private static final Logger logger = Logger.logFor(PageVacuum.class);
    private final FaultInjector faultInjector = IocContainer.get(FaultInjector.class);
    private final Configuration configuration = Configuration.getInstance();

    private final FilePaths paths;
    private final PkIndexStore pkIndexStore;
    private final WriteIntentJournal journal;
    private final WalRewriteBarrier barrier;
    private volatile Consumer<VacuumedPage> listener = _ -> {
    };

    PageVacuum(FilePaths paths, PkIndexStore pkIndexStore, WriteIntentJournal journal) {
        this.paths = paths;
        this.pkIndexStore = pkIndexStore;
        this.journal = journal;
        this.barrier = new WalRewriteBarrier(new WriteAheadLog(paths));
    }

    void onVacuum(Consumer<VacuumedPage> vacuumListener) {
        this.listener = vacuumListener;
    }

    VacuumedPage vacuumIfNeeded(String projectName, String collName, long pageNumber, long appendedBytes,
            PagePlacement placement, List<PkIndexEntry> residentRows) throws IOException {
        return vacuumIfNeeded(projectName, collName, pageNumber, appendedBytes, placement, residentRows, null);
    }

    VacuumedPage vacuumIfNeeded(String projectName, String collName, long pageNumber, long appendedBytes,
            PagePlacement placement, List<PkIndexEntry> residentRows, LongFunction<PageOccupancy> occupancy)
            throws IOException {
        if (placement == PagePlacement.APPEND) {
            return null;
        }
        final var page = paths.collectionPage(projectName, collName, pageNumber);
        final var fileLength = PageLengths.lengthOf(page);
        final var maxPageBytes = configuration.getMaxPageBytes();
        final var compact = compactsBelowTheCap(projectName, residentRows);
        final var skippedUpTo = compact ? PagePlacement.compactFloor(maxPageBytes) : maxPageBytes;
        if (placement == null && fileLength + appendedBytes <= skippedUpTo) {
            return null;
        }
        final var known = residentRows == null || occupancy == null ? null : occupancy.apply(pageNumber);
        if (known != null) {
            if (placement == null && stayPlacement(compact, known.liveBytes(), fileLength, appendedBytes,
                    maxPageBytes) != PagePlacement.VACUUM_THEN_APPEND) {
                return null;
            }
            if (placement == null && compact && fileLength + appendedBytes <= maxPageBytes) {
                return compactUnlessRefused(projectName, collName, pageNumber, () -> vacuumAfterWrite(projectName,
                        collName, pageNumber, residentRows, known, WrittenRows.NONE));
            }
            return vacuumAfterWrite(projectName, collName, pageNumber, residentRows, known, WrittenRows.NONE);
        }
        final var pageRows = PagePkRows.of(pkIndexStore, residentRows, projectName, collName, pageNumber);
        if (placement == null && stayPlacement(compact, PagePkRows.liveBytes(pageRows), fileLength, appendedBytes,
                maxPageBytes) != PagePlacement.VACUUM_THEN_APPEND) {
            return null;
        }
        if (placement == null && compact && fileLength + appendedBytes <= maxPageBytes) {
            return compactUnlessRefused(projectName, collName, pageNumber,
                    () -> vacuum(projectName, collName, pageNumber, pageRows));
        }
        return vacuum(projectName, collName, pageNumber, pageRows);
    }

    private static boolean compactsBelowTheCap(String projectName, List<PkIndexEntry> residentRows) {
        return residentRows != null && (Globals.ADMIN_PROJECT_NAME.equals(projectName)
                || Globals.ADMIN_PAGES_PROJECT_NAME.equals(projectName));
    }

    private static PagePlacement stayPlacement(boolean compact, long liveBytes, long fileLength, long appendedBytes,
            long maxPageBytes) {
        return compact
                ? PagePlacement.forCompactStay(liveBytes, fileLength, appendedBytes, maxPageBytes)
                : PagePlacement.forStay(liveBytes, fileLength, appendedBytes, maxPageBytes);
    }

    private interface Compaction {
        VacuumedPage run() throws IOException;
    }

    private VacuumedPage compactUnlessRefused(String projectName, String collName, long pageNumber,
            Compaction compaction) throws IOException {
        try {
            return compaction.run();
        } catch (VacuumRefusedException refused) {
            logger.warning("Left " + projectName + "|" + collName + " page " + pageNumber + " uncompacted: "
                    + refused.getMessage());
            return null;
        }
    }

    VacuumedPage vacuum(String projectName, String collName, long pageNumber, List<PkIndexEntry> pageRows)
            throws IOException {
        final var page = paths.collectionPage(projectName, collName, pageNumber);
        return rewrite(projectName, collName, pageNumber, lines -> {
            requireEveryLineNamed(page, lines, pageRows);
            return pageRows;
        }, WrittenRows.NONE);
    }

    VacuumedPage vacuumAfterWrite(String projectName, String collName, long pageNumber, List<PkIndexEntry> residentRows,
            PageOccupancy after, WrittenRows written) throws IOException {
        final var page = paths.collectionPage(projectName, collName, pageNumber);
        return rewrite(projectName, collName, pageNumber, lines -> {
            final var rows = PagePkRows.forLines(pkIndexStore, residentRows, projectName, collName, lines);
            final var found = lines.isEmpty() ? null : rowsOfLines(lines, rows, pageNumber, after, written);
            if (found != null) {
                return found;
            }
            final var pageRows = written.rowsOn(pkIndexStore, residentRows, projectName, collName, pageNumber);
            requireEveryLineNamed(page, lines, pageRows);
            return pageRows;
        }, written);
    }

    static List<PkIndexEntry> rowsOfLines(List<PageLines.Line> lines, List<PkIndexEntry> residentRows, long pageNumber,
            PageOccupancy occupancy) {
        return rowsOfLines(lines, residentRows, pageNumber, occupancy, WrittenRows.NONE);
    }

    static List<PkIndexEntry> rowsOfLines(List<PageLines.Line> lines, List<PkIndexEntry> residentRows, long pageNumber,
            PageOccupancy occupancy, WrittenRows written) {
        if (occupancy == null || lines.size() != occupancy.rows()) {
            return null;
        }
        final var rows = new ArrayList<PkIndexEntry>(lines.size());
        for (final var line : lines) {
            final var row = line.id() == null ? null : written.rowOf(residentRows, line.id());
            if (row == null || row.getPage() != pageNumber || row.getPosition() != line.position()
                    || row.getLength() != line.length()) {
                return null;
            }
            rows.add(row);
        }
        return rows;
    }

    private VacuumedPage rewrite(String projectName, String collName, long pageNumber, RowsOfLines verified,
            WrittenRows written) throws IOException {
        final var page = paths.collectionPage(projectName, collName, pageNumber);
        barrier.settle(projectName, collName);
        final var bytes = Files.readAllBytes(page.toPath());
        final var lines = PageLines.verifiedRecordsOf(bytes, 0L);
        final var pageRows = verified.rowsOf(lines);
        if (lines.isEmpty() && pageRows.isEmpty()) {
            final var begun = barrier.begin(projectName, collName, pageNumber, bytes.length);
            try {
                faultInjector.at(FaultPoint.WAL_REWRITE_BEGUN, projectName, collName);
                truncateEmptied(page);
            } finally {
                barrier.renamed(begun);
            }
            return truncated(begun);
        }
        final var alongside = new ForceGroup();
        final var intent = journal.begin(projectName, collName, List.of(new WriteIntent.Vacuum(pageNumber)), alongside);
        final var temp = paths.vacuumFile(projectName, collName, pageNumber);
        final var moves = new LinkedHashMap<String, VacuumedPage.Move>();
        final long lengthAfter;
        final WalRewriteBarrier.Begun begun;
        try {
            lengthAfter = writeLiveRecords(temp, bytes, lines, moves);
            alongside.add(temp.toPath());
            begun = barrier.begin(projectName, collName, pageNumber, bytes.length, alongside);
            try {
                faultInjector.at(FaultPoint.WAL_REWRITE_BEGUN, projectName, collName);
                FileLocks.moveIntoPlaceUnsynced(temp.toPath(), page.toPath());
                PageLengths.cut(page, lengthAfter);
            } finally {
                barrier.renamed(begun);
            }
        } catch (IOException e) {
            Files.deleteIfExists(temp.toPath());
            journal.end(intent);
            throw e;
        }
        final var landed = barrier.landed(begun, page.toPath().toAbsolutePath().getParent());
        faultInjector.at(FaultPoint.PAGE_VACUUM_RENAMED, projectName, collName);
        final var vacuumed = new VacuumedPage(projectName, collName, pageNumber, moves);
        listener.accept(vacuumed);
        written.reposition(vacuumed);
        final var moved = movedRows(projectName, collName, pageNumber, pageRows, moves);
        try {
            if (landed) {
                barrier.end(begun, lengthAfter, moved.isEmpty());
            }
            pkIndexStore.appendReplacements(projectName, collName, moved);
        } catch (IOException e) {
            pkIndexStore.markBehindAVacuum(projectName, collName);
            DeferredApplies.flagBehindAVacuum(projectName, collName);
            logger.error("Vacuumed " + page.getName() + " but could not record where its records moved; its intent is"
                    + " kept and the next startup re-derives the rows from the page", e);
            throw e;
        }
        journal.end(intent);
        return vacuumed;
    }

    private static void truncateEmptied(File page) throws IOException {
        if (!FileLocks.truncateTo(page, 0L, "Could not truncate the emptied page " + page.getPath())) {
            throw new IOException("Could not truncate the emptied page " + page.getName());
        }
    }

    private VacuumedPage truncated(WalRewriteBarrier.Begun begun) throws IOException {
        final var vacuumed = new VacuumedPage(begun.projectName(), begun.collName(), begun.page(), Map.of());
        listener.accept(vacuumed);
        barrier.end(begun, 0L, true);
        return vacuumed;
    }

    @FunctionalInterface
    private interface RowsOfLines {
        List<PkIndexEntry> rowsOf(List<PageLines.Line> lines) throws IOException;
    }

    private static void requireEveryLineNamed(File page, List<PageLines.Line> lines, List<PkIndexEntry> pageRows)
            throws IOException {
        final var byPosition = new HashMap<Long, PkIndexEntry>(pageRows.size() * 2);
        for (final var row : pageRows) {
            byPosition.put(row.getPosition(), row);
        }
        for (final var line : lines) {
            final var row = byPosition.get(line.position());
            if (row == null || row.getLength() != line.length() || !row.getValue().equals(line.id())) {
                throw new VacuumRefusedException("Refusing to vacuum " + page.getName() + ": the record at offset "
                        + line.position() + " is not the one its primary-key index names there; run REINDEX with"
                        + " \"primaryKey\": true on this collection");
            }
        }
        if (lines.size() != pageRows.size()) {
            throw new VacuumRefusedException("Refusing to vacuum " + page.getName() + ": its primary-key index names "
                    + pageRows.size() + " record(s) on it but the page holds " + lines.size()
                    + "; run REINDEX with \"primaryKey\": true on this collection");
        }
    }

    private static long writeLiveRecords(File temp, byte[] bytes, List<PageLines.Line> lines,
            LinkedHashMap<String, VacuumedPage.Move> moves) throws IOException {
        OwnerOnly.ensureOwnerOnlyFileMovedLater(temp.toPath());
        try (var out = new BufferedOutputStream(new FileOutputStream(temp), Globals.BUFFER_SIZE)) {
            var next = 0L;
            for (final var line : lines) {
                out.write(bytes, (int) line.position(), line.length());
                if (line.position() != next) {
                    moves.put(line.id(), new VacuumedPage.Move(line.position(), next));
                }
                next += line.length();
            }
            out.flush();
            return next;
        }
    }

    private static List<PkIndexEntry> movedRows(String projectName, String collName, long pageNumber,
            List<PkIndexEntry> pageRows, LinkedHashMap<String, VacuumedPage.Move> moves) {
        final var moved = new ArrayList<PkIndexEntry>(moves.size());
        for (final var row : pageRows) {
            final var move = moves.get(row.getValue());
            if (move != null) {
                moved.add(new PkIndexEntry(projectName, collName, row.getValue(), move.to(), row.getLength(),
                        pageNumber, row.getVersion()));
            }
        }
        return moved;
    }
}
