package org.ccg.mpp.fs;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

final class WalLogState {
    private static final Map<String, WalLogState> states = new ConcurrentHashMap<>();

    private final String projectName;
    private final String collName;
    private final String path;
    private final Set<Long> touchedPages = new HashSet<>();
    private final Set<Long> openRewrites = ConcurrentHashMap.newKeySet();
    private long nextSeq = 1L;
    private volatile long knownLength;
    private long allocatedLength;
    private int recordsSinceCheckpoint;
    private boolean unapplied;
    private boolean groupBaseLogged;
    private boolean pendingLogged;
    private volatile long pendingFrameBytes;
    private WalWriteGroup group;
    private volatile long lastWriteMillis;
    private int checkpointFailures;
    private volatile long checkpointRetryAtMillis;
    private volatile boolean seeded;

    private WalLogState(String projectName, String collName, String path) {
        this.projectName = projectName;
        this.collName = collName;
        this.path = path;
    }

    String getProjectName() {
        return projectName;
    }

    String getCollName() {
        return collName;
    }

    String getPath() {
        return path;
    }

    long getNextSeq() {
        return nextSeq;
    }

    long getKnownLength() {
        return knownLength;
    }

    long getAllocatedLength() {
        return allocatedLength;
    }

    void setAllocatedLength(long allocatedLength) {
        this.allocatedLength = allocatedLength;
    }

    WalWriteGroup getGroup() {
        return group;
    }

    boolean isGroupBaseLogged() {
        return groupBaseLogged;
    }

    boolean isUnapplied() {
        return unapplied;
    }

    void markUnapplied() {
        unapplied = true;
    }

    void markApplied() {
        unapplied = false;
    }

    long getLastWriteMillis() {
        return lastWriteMillis;
    }

    Set<Long> getTouchedPages() {
        return Collections.unmodifiableSet(touchedPages);
    }

    void appended(int length) {
        //noinspection NonAtomicOperationOnVolatileField
        knownLength += length;
        lastWriteMillis = System.currentTimeMillis();
    }

    void recordedFrame() {
        nextSeq++;
        recordsSinceCheckpoint++;
    }

    void recordedChange(Collection<Long> pages) {
        recordedFrame();
        touchedPages.addAll(pages);
    }

    void recordedGroupBase() {
        nextSeq++;
        groupBaseLogged = true;
        group.rebase(knownLength);
    }

    void rewriteOpened(long page) {
        openRewrites.add(page);
    }

    void rewriteLanded(long page) {
        openRewrites.remove(page);
    }

    void openGroup() {
        if (group == null) {
            group = new WalWriteGroup(knownLength);
        }
    }

    void tookBack(int records, long lengthBefore) {
        recordsSinceCheckpoint = Math.max(0, recordsSinceCheckpoint - records);
        knownLength = lengthBefore;
    }

    void checkpointed(long length, boolean pendingLogged, long pendingFrameBytes) {
        nextSeq += pendingLogged ? 2 : 1;
        knownLength = length;
        allocatedLength = length;
        recordsSinceCheckpoint = 0;
        groupBaseLogged = false;
        this.pendingLogged = pendingLogged;
        this.pendingFrameBytes = pendingFrameBytes;
        touchedPages.clear();
        if (group != null) {
            group.restartFrom(knownLength);
        }
    }

    boolean isDirty(CheckpointGuard guard) {
        return recordsSinceCheckpoint > 0 || groupBaseLogged || knownLength == 0L
                || pendingLogged && !guard.holdsIndexWork(projectName, collName)
                || ForceFailures.hasFailed(Path.of(path));
    }

    long getCheckpointRetryAtMillis() {
        return checkpointRetryAtMillis;
    }

    int getCheckpointFailures() {
        return checkpointFailures;
    }

    int countCheckpointFailure() {
        return ++checkpointFailures;
    }

    void retryCheckpointAt(long atMillis) {
        checkpointRetryAtMillis = atMillis;
    }

    int resetCheckpointFailures() {
        final var streak = checkpointFailures;
        checkpointFailures = 0;
        checkpointRetryAtMillis = 0L;
        return streak;
    }

    void refuseWhileRewriting(String subject) throws RewriteOpenException {
        if (!openRewrites.isEmpty()) {
            throw new RewriteOpenException("Did not checkpoint " + subject + " while page(s) " + openRewrites
                    + " are rewritten: it would drop their REWRITE_BEGIN");
        }
    }

    long lengthBeyondPending() {
        return knownLength - pendingFrameBytes;
    }

    boolean endGroup() {
        if (group != null) {
            group.dropChannel();
        }
        group = null;
        return true;
    }

    static WalLogState known(String path) {
        return states.get(path);
    }

    static Collection<WalLogState> all() {
        return states.values();
    }

    static WalLogState of(File log, String path, String projectName, String collName) throws IOException {
        final var known = states.get(path);
        if (known != null && known.seeded) {
            return known;
        }
        final var state = states.computeIfAbsent(path, _ -> new WalLogState(projectName, collName, path));
        if (!state.seeded) {
            state.reseed(log);
        }
        return state;
    }

    void reseedOnNextUse() {
        seeded = false;
    }

    static void forgetUnder(File folder) {
        final var prefix = folder.getAbsolutePath() + File.separator;
        states.entrySet().removeIf(entry -> entry.getKey().startsWith(prefix) && entry.getValue().endGroup());
    }

    private void reseed(File log) throws IOException {
        if (group != null) {
            group.dropChannel();
        }
        touchedPages.clear();
        final var bytes = log.exists() ? Files.readAllBytes(log.toPath()) : null;
        final var decoded = bytes == null ? null : WalCodec.decodeAll(bytes);
        if (decoded == null || decoded.checkpoint() == null) {
            recordsSinceCheckpoint = 0;
            pendingLogged = false;
            pendingFrameBytes = 0L;
            knownLength = 0L;
            allocatedLength = 0L;
            seeded = true;
            return;
        }
        final var cleanLength = decoded.cleanLength();
        if (!WalWriteGroup.erase(log, cleanLength, WalWriteGroup.writtenEnd(bytes, cleanLength),
                "Could not erase the torn end of the write-ahead log " + log.getPath())) {
            throw new IOException("The torn end of the write-ahead log " + log.getPath() + " could not be erased, so"
                    + " no write is appended to it");
        }
        for (final var record : decoded.records()) {
            for (final var change : record.changes()) {
                if (change.target() != WalTarget.PK_WRITE) {
                    touchedPages.add(change.page());
                }
            }
        }
        recordsSinceCheckpoint = decoded.framesSinceCheckpoint();
        groupBaseLogged = decoded.groupBase() != WalCodec.NO_GROUP_BASE;
        pendingLogged = decoded.pendingLogged();
        pendingFrameBytes = pendingLogged ? WalCodec.encodePending(0L, decoded.pendingIds()).length : 0L;
        nextSeq = Math.max(nextSeq, decoded.lastSeq() + 1);
        knownLength = cleanLength;
        allocatedLength = bytes.length;
        seeded = true;
    }
}
