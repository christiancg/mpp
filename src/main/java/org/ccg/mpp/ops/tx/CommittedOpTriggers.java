package org.ccg.mpp.ops.tx;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.DbEntry;
import org.ccg.mpp.data.Transaction;
import org.ccg.mpp.data.admin.AdminTransactionEntry;
import org.ccg.mpp.ops.StagedTriggerRuns;
import org.ccg.mpp.ops.TriggerHelper;
import org.ccg.mpp.ops.WriteEffects;
import org.ccg.mpp.ops.tx.VersionedApply.ApplyOutcome;

public final class CommittedOpTriggers {
    private static final String DELETED_DOCUMENT_FIELD = "deletedDocument";
    private static final String TRANSACTION_SUBJECT = "transaction ";

    private CommittedOpTriggers() {
    }

    public static StagedTriggerRuns stage(List<AdminTransactionEntry> ops, String actingUser, int triggerDepth,
            Transaction transaction, Map<String, ApplyOutcome> outcomes, String transactionId) {
        final var saveWrites = new LinkedHashMap<TargetKey, LinkedHashMap<String, Boolean>>();
        final var deletes = new LinkedHashMap<TargetKey, List<DbEntry>>();
        for (final var op : ops) {
            final var target = new TargetKey(op.getTargetProject(), op.getTargetCollection());
            final var inserted = transaction.insertedIdsFor(op.getSeq());
            switch (op.getOpType()) {
                case AdminTransactionEntry.OP_TYPE_SAVE, AdminTransactionEntry.OP_TYPE_BULK_SAVE -> {
                    for (final var object : op.savedObjects()) {
                        final var id = object.get(Globals.PK_FIELD).asJsonString().getValue();
                        recordSaveWrite(saveWrites, target, id, inserted.contains(id), outcomes);
                    }
                }
                case AdminTransactionEntry.OP_TYPE_DELETE -> {
                    final var deleted = deletedEntryOf(op, target, saveWrites, outcomes);
                    if (deleted != null) {
                        deletes.computeIfAbsent(target, _ -> new ArrayList<>()).add(deleted);
                    }
                }
                default -> {
                }
            }
        }
        final var batch = WriteEffects.batched();
        var staged = StagedTriggerRuns.none();
        for (final var entry : deletes.entrySet()) {
            final var target = entry.getKey();
            staged = StagedTriggerRuns.combine(staged,
                    TriggerHelper.stageCommitted(target.projectName(), target.collName(), EventType.DELETED,
                            entry.getValue(), actingUser, triggerDepth, transactionId, batch));
        }
        for (final var entry : saveWrites.entrySet()) {
            final var target = entry.getKey();
            final var createdIds = new ArrayList<String>();
            final var updatedIds = new ArrayList<String>();
            entry.getValue().forEach((id, wasInserted) -> (wasInserted ? createdIds : updatedIds).add(id));
            staged = StagedTriggerRuns.combine(staged, TriggerHelper.stageCommittedIds(target.projectName(),
                    target.collName(), EventType.CREATED, createdIds, actingUser, triggerDepth, transactionId, batch));
            staged = StagedTriggerRuns.combine(staged, TriggerHelper.stageCommittedIds(target.projectName(),
                    target.collName(), EventType.UPDATED, updatedIds, actingUser, triggerDepth, transactionId, batch));
        }
        batch.flushStaging(TRANSACTION_SUBJECT + transactionId);
        return staged;
    }

    private static void recordSaveWrite(Map<TargetKey, LinkedHashMap<String, Boolean>> saveWrites, TargetKey target,
            String id, boolean wasInserted, Map<String, ApplyOutcome> outcomes) {
        if (skippedByReplay(outcomes, target, id)) {
            return;
        }
        saveWrites.computeIfAbsent(target, _ -> new LinkedHashMap<>()).merge(id, wasInserted,
                (existing, now) -> existing || now);
    }

    private static DbEntry deletedEntryOf(AdminTransactionEntry op, TargetKey target,
            Map<TargetKey, LinkedHashMap<String, Boolean>> saveWrites, Map<String, ApplyOutcome> outcomes) {
        final var payload = op.getPayload();
        final var id = op.targetId();
        final var writesToTarget = saveWrites.get(target);
        final var createdInThisTransaction = writesToTarget != null && Boolean.TRUE.equals(writesToTarget.remove(id));
        if (createdInThisTransaction || !payload.has(DELETED_DOCUMENT_FIELD) || skippedByReplay(outcomes, target, id)) {
            return null;
        }
        return DbEntry.fromJsonObject(target.projectName(), target.collName(),
                payload.get(DELETED_DOCUMENT_FIELD).asJsonObject());
    }

    private record TargetKey(String projectName, String collName) {
    }

    private static boolean skippedByReplay(Map<String, ApplyOutcome> outcomes, TargetKey target, String id) {
        return !outcomes
                .getOrDefault(VersionedApply.key(target.projectName(), target.collName(), id), ApplyOutcome.APPLIED)
                .firesTriggers();
    }
}
