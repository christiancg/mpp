package org.ccg.mpp.fs;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.locks.Lock;
import java.util.function.Function;
import java.util.function.LongFunction;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.IndexedDbEntry;
import org.ccg.mpp.data.PkIndexEntry;
import org.ccg.mpp.fault.FaultPoint;
import org.ccg.mpp.log.Logger;

final class RecordReplacer {
    private static final Logger logger = Logger.logFor(RecordReplacer.class);
    private final Configuration configuration = Configuration.getInstance();
    private final FilePaths paths;
    private final PkIndexStore pkIndexStore;
    private final PageVacuum vacuum;

    RecordReplacer(FilePaths paths, PkIndexStore pkIndexStore, PageVacuum vacuum) {
        this.paths = paths;
        this.pkIndexStore = pkIndexStore;
        this.vacuum = vacuum;
    }

    PkIndexEntry replace(DbEntry entry, byte[] line, PkIndexEntry oldRow, long targetPage, PagePlacement placement)
            throws IOException {
        return replace(entry, line, oldRow, targetPage, placement, null, null);
    }

    PkIndexEntry replace(DbEntry entry, byte[] line, PkIndexEntry oldRow, long targetPage, PagePlacement placement,
            List<PkIndexEntry> residentRows, LongFunction<PageOccupancy> occupancy) throws IOException {
        final var projectName = oldRow.getProjectName();
        final var collName = oldRow.getCollectionName();
        final var source = paths.collectionPage(projectName, collName, oldRow.getPage());
        final var target = paths.collectionPage(projectName, collName, targetPage);
        final var locks = lockInPageOrder(oldRow.getPage(), source, targetPage, target);
        try {
            var oldPosition = oldRow.getPosition();
            final var vacuumed = vacuum.vacuumIfNeeded(projectName, collName, targetPage, line.length, placement,
                    residentRows, occupancy);
            if (vacuumed != null && targetPage == oldRow.getPage()) {
                oldPosition = positionAfter(vacuumed, oldRow.getValue(), oldPosition);
            }
            final var sourceLength = PageLengths.lengthOf(source);
            requireWithinPage(oldRow, oldPosition, sourceLength);
            final var before = residentRows == null || occupancy == null ? null : occupancy.apply(oldRow.getPage());
            final var plan = new WalPlan(paths, pkIndexStore, projectName, collName).onPage(targetPage, target)
                    .onPage(oldRow.getPage(), source);
            final var newRow = new PkIndexEntry(projectName, collName, oldRow.getValue(), plan.append(targetPage, line),
                    line.length, targetPage, entry.getVersion());
            plan.replaceRow(newRow);
            plan.blank(oldRow.getValue(), oldRow.getPage(), oldPosition, oldRow.getLength());
            plan.commit(FaultPoint.PAGE_COPY_APPENDED, FaultPoint.PK_ROW_COMMITTED);
            entry.setPreviousByteSize(oldRow.getLength());
            if (before != null) {
                vacuumSourceAfterUpdate(oldRow, newRow, before, source, sourceLength, residentRows);
            }
            return newRow;
        } finally {
            unlock(locks);
        }
    }

    void delete(PkIndexEntry oldRow) throws IOException {
        delete(oldRow, null, null);
    }

    void delete(PkIndexEntry oldRow, List<PkIndexEntry> residentRows, LongFunction<PageOccupancy> occupancy)
            throws IOException {
        final var projectName = oldRow.getProjectName();
        final var collName = oldRow.getCollectionName();
        final var page = paths.collectionPage(projectName, collName, oldRow.getPage());
        final var lock = FileLocks.lockWrite(page);
        try {
            final var fileLength = PageLengths.lengthOf(page);
            requireWithinPage(oldRow, oldRow.getPosition(), fileLength);
            final var before = residentRows == null || occupancy == null ? null : occupancy.apply(oldRow.getPage());
            final var plan = new WalPlan(paths, pkIndexStore, projectName, collName).onPage(oldRow.getPage(), page);
            plan.deleteRow(oldRow.getValue());
            plan.blank(oldRow.getValue(), oldRow.getPage(), oldRow.getPosition(), oldRow.getLength());
            plan.commit(null, FaultPoint.PK_ROW_COMMITTED);
            if (before != null) {
                final var after = new PageOccupancy(before.liveBytes() - oldRow.getLength(), before.rows() - 1);
                if (PagePlacement.vacuumsAfterDelete(after.liveBytes(), fileLength, maxPageBytes())) {
                    vacuumWrittenPage(projectName, collName, oldRow.getPage(), residentRows, after, page,
                            WrittenRows.deleted(oldRow.getValue()), "Deleted '" + oldRow.getValue() + "'");
                }
            }
        } finally {
            lock.unlock();
        }
    }

    void vacuumAfterDeletes(String projectName, String collName, Collection<Long> pages,
            List<PkIndexEntry> residentRows, LongFunction<PageOccupancy> occupancy) {
        for (final var pageNumber : new TreeSet<>(pages)) {
            final var page = paths.collectionPage(projectName, collName, pageNumber);
            final var lock = FileLocks.lockWrite(page);
            try {
                final var after = occupancy.apply(pageNumber);
                if (after != null && PagePlacement.vacuumsAfterDelete(after.liveBytes(), PageLengths.lengthOf(page),
                        maxPageBytes())) {
                    vacuumWrittenPage(projectName, collName, pageNumber, residentRows, after, page, WrittenRows.NONE,
                            "Deleted records");
                }
            } finally {
                lock.unlock();
            }
        }
    }

    private void vacuumSourceAfterUpdate(PkIndexEntry oldRow, PkIndexEntry newRow, PageOccupancy before, File source,
            long sourceLength, List<PkIndexEntry> residentRows) {
        final var samePage = newRow.getPage() == oldRow.getPage();
        final var after = samePage
                ? new PageOccupancy(before.liveBytes() - oldRow.getLength() + newRow.getLength(), before.rows())
                : new PageOccupancy(before.liveBytes() - oldRow.getLength(), before.rows() - 1);
        final var fileLength = samePage
                ? Math.max(sourceLength, newRow.getPosition() + newRow.getLength())
                : sourceLength;
        if (PagePlacement.vacuumsAfterWrite(after.liveBytes(), fileLength, maxPageBytes())) {
            vacuumWrittenPage(oldRow.getProjectName(), oldRow.getCollectionName(), oldRow.getPage(), residentRows,
                    after, source, WrittenRows.replaced(List.of(newRow)), "Updated '" + oldRow.getValue() + "'");
        }
    }

    private long maxPageBytes() {
        return configuration.getMaxPageBytes();
    }

    private void vacuumWrittenPage(String projectName, String collName, long pageNumber,
            List<PkIndexEntry> residentRows, PageOccupancy after, File page, WrittenRows written, String write) {
        try {
            vacuum.vacuumAfterWrite(projectName, collName, pageNumber, residentRows, after, written);
        } catch (IOException e) {
            logger.warning(write + " on " + page.getName() + " but could not vacuum the page after it; the write"
                    + " stands and a later write vacuums the page: " + e.getMessage());
        }
    }

    List<IndexedDbEntry> bulkReplace(String projectName, String collName, List<IndexedDbEntry> entries,
            List<PkIndexEntry> residentRows, Function<? super IndexedDbEntry, byte[]> encodedLines,
            LongFunction<PageOccupancy> occupancy) throws IOException {
        if (entries.isEmpty()) {
            return List.of();
        }
        final var lines = new byte[entries.size()][];
        final var groups = new TreeMap<Long, List<Integer>>();
        for (var index = 0; index < entries.size(); index++) {
            final var entry = entries.get(index);
            final var line = encodedLines == null ? null : encodedLines.apply(entry);
            lines[index] = line == null ? entry.toDbEntry().encodeLine() : line;
            groups.computeIfAbsent(entry.getIndex().getPage(), _ -> new ArrayList<>()).add(index);
        }
        final var files = new TreeMap<Long, File>();
        final var locks = new ArrayList<Lock>(groups.size());
        for (final var page : groups.keySet()) {
            final var file = paths.collectionPage(projectName, collName, page);
            files.put(page, file);
            locks.add(FileLocks.lockWrite(file));
        }
        try {
            final var positions = positionsAfterVacuums(projectName, collName, entries, lines, groups, files,
                    residentRows, occupancy);
            final var plan = new WalPlan(paths, pkIndexStore, projectName, collName);
            final var newRows = new PkIndexEntry[entries.size()];
            for (final var group : groups.entrySet()) {
                final var page = group.getKey();
                for (final var index : group.getValue()) {
                    final var entry = entries.get(index);
                    newRows[index] = new PkIndexEntry(projectName, collName, entry.getIndex().getValue(),
                            plan.append(page, lines[index]), lines[index].length, page, entry.getVersion());
                    plan.replaceRow(newRows[index]);
                    plan.blank(entry.getIndex().getValue(), page, positions[index], entry.getIndex().getLength());
                }
            }
            plan.commit(FaultPoint.PAGE_COPY_APPENDED, FaultPoint.PK_ROW_COMMITTED);
            if (residentRows != null && occupancy != null) {
                vacuumUpdatedPages(projectName, collName, entries, groups, files, newRows, residentRows, occupancy);
            }
            return updatedEntries(projectName, collName, entries, newRows);
        } finally {
            for (var index = locks.size() - 1; index >= 0; index--) {
                locks.get(index).unlock();
            }
        }
    }

    private long[] positionsAfterVacuums(String projectName, String collName, List<IndexedDbEntry> entries,
            byte[][] lines, TreeMap<Long, List<Integer>> groups, TreeMap<Long, File> files,
            List<PkIndexEntry> residentRows, LongFunction<PageOccupancy> occupancy) throws IOException {
        final var positions = new long[entries.size()];
        for (final var group : groups.entrySet()) {
            var appended = 0L;
            for (final var index : group.getValue()) {
                positions[index] = entries.get(index).getIndex().getPosition();
                appended += lines[index].length;
            }
            final var vacuumed = vacuum.vacuumIfNeeded(projectName, collName, group.getKey(), appended, null,
                    residentRows, occupancy);
            final var pageLength = PageLengths.lengthOf(files.get(group.getKey()));
            for (final var index : group.getValue()) {
                final var oldRow = entries.get(index).getIndex();
                if (vacuumed != null) {
                    positions[index] = positionAfter(vacuumed, oldRow.getValue(), positions[index]);
                }
                requireWithinPage(oldRow, positions[index], pageLength);
            }
        }
        return positions;
    }

    private void vacuumUpdatedPages(String projectName, String collName, List<IndexedDbEntry> entries,
            TreeMap<Long, List<Integer>> groups, TreeMap<Long, File> files, PkIndexEntry[] newRows,
            List<PkIndexEntry> residentRows, LongFunction<PageOccupancy> occupancy) {
        for (final var group : groups.entrySet()) {
            final var before = occupancy.apply(group.getKey());
            if (before == null) {
                continue;
            }
            var liveAfter = before.liveBytes();
            var fileLength = 0L;
            for (final var index : group.getValue()) {
                final var newRow = newRows[index];
                liveAfter += newRow.getLength() - entries.get(index).getIndex().getLength();
                fileLength = Math.max(fileLength, newRow.getPosition() + newRow.getLength());
            }
            if (!PagePlacement.vacuumsAfterWrite(liveAfter, fileLength, maxPageBytes())) {
                continue;
            }
            final var written = new ArrayList<PkIndexEntry>(group.getValue().size());
            for (final var index : group.getValue()) {
                written.add(newRows[index]);
            }
            vacuumWrittenPage(projectName, collName, group.getKey(), residentRows,
                    new PageOccupancy(liveAfter, before.rows()), files.get(group.getKey()),
                    WrittenRows.replaced(written), "Updated records");
        }
    }

    private static List<IndexedDbEntry> updatedEntries(String projectName, String collName,
            List<IndexedDbEntry> entries, PkIndexEntry[] newRows) {
        final var updated = new ArrayList<IndexedDbEntry>(entries.size());
        for (var index = 0; index < entries.size(); index++) {
            final var entry = entries.get(index);
            final var updatedEntry = new IndexedDbEntry();
            updatedEntry.setIndex(newRows[index]);
            updatedEntry.set_id(newRows[index].getValue());
            updatedEntry.setCollectionName(collName);
            updatedEntry.setProjectName(projectName);
            updatedEntry.setData(entry.getData());
            updatedEntry.setVersion(newRows[index].getVersion());
            updatedEntry.setPreviousByteSize(entry.getIndex().getLength());
            updated.add(updatedEntry);
        }
        return updated;
    }

    static long positionAfter(VacuumedPage vacuumed, String id, long position) {
        final var move = vacuumed.moves().get(id);
        return move != null && move.from() == position ? move.to() : position;
    }

    static void requireWithinPage(PkIndexEntry entry, long position, long pageLength) throws IOException {
        if (position + entry.getLength() > pageLength) {
            throw new IOException("The primary-key index places '" + entry.getValue() + "' at " + position + "+"
                    + entry.getLength() + " on page " + entry.getPage() + ", past its " + pageLength
                    + "-byte end; refusing to write around a record that is not there");
        }
    }

    private static Lock[] lockInPageOrder(long firstPage, File first, long secondPage, File second) {
        if (firstPage == secondPage) {
            return new Lock[]{FileLocks.lockWrite(first)};
        }
        final var lowerLock = FileLocks.lockWrite(firstPage < secondPage ? first : second);
        return new Lock[]{lowerLock, FileLocks.lockWrite(firstPage < secondPage ? second : first)};
    }

    private static void unlock(Lock[] locks) {
        for (var index = locks.length - 1; index >= 0; index--) {
            locks[index].unlock();
        }
    }
}
