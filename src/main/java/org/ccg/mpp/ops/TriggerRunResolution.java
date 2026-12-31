package org.ccg.mpp.ops;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import org.ccg.mpp.bckg_ops.TriggerExecutor;
import org.ccg.mpp.cluster.msg.TriggerRunRow;
import org.ccg.mpp.data.admin.AdminTriggerRunEntry;
import org.ccg.mpp.data.admin.TriggerRunStatus;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.req.ResolveTriggerRunRequest;

public final class TriggerRunResolution {
    private static final Logger logger = Logger.logFor(TriggerRunResolution.class);
    private static final TriggerExecutor triggerExecutor = IocContainer.get(TriggerExecutor.class);
    private static final ReentrantLock RESOLUTION_LOCK = new ReentrantLock();

    private TriggerRunResolution() {
    }

    public static List<TriggerRunRow> localRows(TriggerRunStatus filter) {
        if (!TriggerRunLog.isEnabled()) {
            return List.of();
        }
        final var rows = new ArrayList<TriggerRunRow>();
        for (final var chunks : byRun().values()) {
            final var first = chunks.getFirst();
            if (filter != null && first.getStatus().reported() != filter) {
                continue;
            }
            rows.add(new TriggerRunRow(first.getTriggerRunId(), first.getStatus().reported().name(),
                    first.getTargetProject(), first.getCollName(), first.getTriggerName(), first.getProcedureName(),
                    first.getEventType().name(), first.getAttempts(), first.getLastError(), first.getFiredAt(),
                    first.getNextAttemptAt()));
        }
        return rows;
    }

    public static boolean resolveLocal(String triggerRunId, String decision) {
        if (triggerRunId == null || !TriggerRunLog.isEnabled()) {
            return false;
        }
        RESOLUTION_LOCK.lock();
        try {
            return resolveRun(triggerRunId, decision);
        } finally {
            RESOLUTION_LOCK.unlock();
        }
    }

    private static boolean resolveRun(String triggerRunId, String decision) {
        try {
            final var chunks = AdminOperationHelper.readTriggerRuns(TriggerRunLog.recordIdsFor(triggerRunId));
            if (chunks.isEmpty()) {
                return false;
            }
            if (ResolveTriggerRunRequest.DECISION_DISCARD.equals(decision)) {
                AdminOperationHelper.deleteTriggerRuns(TriggerRunLog.recordIdsFor(triggerRunId));
                logger.info("Discarded trigger run '" + triggerRunId + "' on operator request");
                return true;
            }
            if (!ResolveTriggerRunRequest.DECISION_REPLAY.equals(decision)) {
                logger.warning("Ignoring trigger run '" + triggerRunId + "': unknown decision '" + decision + "'");
                return false;
            }
            if (chunks.getFirst().getStatus() != TriggerRunStatus.DEAD_LETTERED) {
                logger.warning("Refusing to replay trigger run '" + triggerRunId + "': it is "
                        + chunks.getFirst().getStatus() + ", not dead-lettered");
                return false;
            }
            final var event = TriggerRunRecovery.toEvent(chunks, 1);
            if (event == null) {
                AdminOperationHelper.deleteTriggerRuns(TriggerRunLog.recordIdsFor(triggerRunId));
                logger.info("Discarded trigger run '" + triggerRunId + "': the documents it applied to are gone");
                return true;
            }
            TriggerRunLog.markAttempt(triggerRunId, TriggerRunStatus.PENDING, 0, null, 0L);
            triggerExecutor.submit(event);
            logger.info("Re-queued trigger run '" + triggerRunId + "' on operator request");
            return true;
        } catch (Exception e) {
            throw failed("Failed to resolve trigger run '" + triggerRunId + "'", e);
        }
    }

    private static LinkedHashMap<String, List<AdminTriggerRunEntry>> byRun() {
        final var grouped = new LinkedHashMap<String, List<AdminTriggerRunEntry>>();
        try {
            for (final var entry : TriggerRunLog.pending()) {
                grouped.computeIfAbsent(entry.getTriggerRunId(), _ -> new ArrayList<>()).add(entry);
            }
        } catch (Exception e) {
            throw failed("Failed to read the recorded trigger runs", e);
        }
        return grouped;
    }

    private static IllegalStateException failed(String what, Exception cause) {
        if (cause instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
        return new IllegalStateException(what + ": " + cause.getMessage(), cause);
    }
}
