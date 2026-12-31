package org.ccg.mpp.bckg_ops;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import org.ccg.mpp.bckg_ops.events.BulkDocumentEvent;
import org.ccg.mpp.bckg_ops.events.CollectionScopedEvent;
import org.ccg.mpp.bckg_ops.events.CollectionUsageCleanupEvent;
import org.ccg.mpp.bckg_ops.events.CollectionUsageFlushEvent;
import org.ccg.mpp.bckg_ops.events.DocumentEvent;
import org.ccg.mpp.bckg_ops.events.DocumentRef;
import org.ccg.mpp.bckg_ops.events.Event;
import org.ccg.mpp.bckg_ops.events.EventType;
import org.ccg.mpp.bckg_ops.events.IndexPriors;
import org.ccg.mpp.bckg_ops.events.IndexRepairEvent;
import org.ccg.mpp.bckg_ops.events.ScriptRunHistoryEvent;
import org.ccg.mpp.bckg_ops.events.WalCheckpointEvent;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cache.MemoryManagement;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ex.CollectionBusyException;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.IndexHelper;
import org.ccg.mpp.ops.ScriptRunHistory;
import org.ccg.mpp.ops.admin.CollectionIncarnation;
import org.ccg.mpp.ops.index.IndexRepairPass;

public class EventProcessorHelper {
    private static final Logger logger = Logger.logFor(EventProcessorHelper.class);
    private static final MemoryManagement memoryManagement = IocContainer.get(MemoryManagement.class);
    private static final PendingIndexWrites pendingIndexWrites = IocContainer.get(PendingIndexWrites.class);
    private static final Configuration configuration = Configuration.getInstance();
    private static final long IMMEDIATELY = 0L;

    private enum Outcome {
        DONE, BUSY, INTERRUPTED
    }

    private interface Work {
        void run(long lockBudgetMs) throws IOException, InterruptedException;
    }

    private record WorkUnit(String collection, List<? extends Event> events, boolean budgeted, Work work) {
    }

    public static List<Event> processBatch(List<Event> batch) throws IOException, InterruptedException {
        if (batch.size() == 1) {
            return processAlone(batch.getFirst());
        }
        final var units = workUnitsOf(batch);
        final var deferred = new ArrayList<Event>();
        final var busy = new ArrayList<WorkUnit>();
        for (var i = 0; i < units.size(); i++) {
            final var unit = units.get(i);
            final var outcome = attempt(unit, unit.budgeted() ? IMMEDIATELY : lockBudget());
            if (outcome == Outcome.INTERRUPTED) {
                withEventsOf(busy, deferred);
                return withEventsOf(units.subList(i, units.size()), deferred);
            }
            if (outcome == Outcome.BUSY) {
                busy.add(unit);
            }
        }
        if (busy.size() < units.size()) {
            return withEventsOf(busy, deferred);
        }
        for (var i = 0; i < busy.size(); i++) {
            final var unit = busy.get(i);
            final var outcome = unit.budgeted() ? attempt(unit, lockBudget()) : Outcome.BUSY;
            if (outcome == Outcome.INTERRUPTED) {
                return withEventsOf(busy.subList(i, busy.size()), deferred);
            }
            if (outcome == Outcome.BUSY) {
                deferred.addAll(unit.events());
            }
        }
        return deferred;
    }

    private static List<Event> processAlone(Event event) throws IOException {
        final var deferred = new ArrayList<Event>();
        try {
            if (isIndexMaintenance(event)) {
                processWaitingOnlyWhenBusy(event);
            } else {
                processEvent(event, lockBudget());
            }
        } catch (CollectionBusyException busy) {
            deferred.add(event);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            deferred.add(event);
        }
        return deferred;
    }

    private static void processWaitingOnlyWhenBusy(Event event) throws IOException, InterruptedException {
        try {
            processEvent(event, IMMEDIATELY);
        } catch (CollectionBusyException busy) {
            processEvent(event, lockBudget());
        }
    }

    private static boolean isIndexMaintenance(Event event) {
        return event instanceof DocumentEvent || event instanceof BulkDocumentEvent;
    }

    private static List<WorkUnit> workUnitsOf(List<Event> batch) {
        final var entityGroups = new LinkedHashMap<String, List<DocumentEvent>>();
        final var historyGroups = new LinkedHashMap<String, List<ScriptRunHistoryEvent>>();
        final var others = new ArrayList<Event>();
        for (final var event : batch) {
            if (event instanceof DocumentEvent entityEvent) {
                final var key = entityEvent.getProjectName() + Globals.COLL_IDENTIFIER_SEPARATOR
                        + entityEvent.getCollName() + Globals.COLL_IDENTIFIER_SEPARATOR + entityEvent.getIncarnation();
                entityGroups.computeIfAbsent(key, _ -> new ArrayList<>()).add(entityEvent);
            } else if (event instanceof ScriptRunHistoryEvent history && history.getRecord() != null
                    && history.getRecord().project() != null) {
                final var key = Cache.getCollectionIdentifier(history.getRecord().project(),
                        Globals.SCRIPT_RUNS_COLLECTION_NAME);
                historyGroups.computeIfAbsent(key, _ -> new ArrayList<>()).add(history);
            } else {
                others.add(event);
            }
        }
        final var units = new ArrayList<WorkUnit>(entityGroups.size() + historyGroups.size() + others.size());
        for (final var group : entityGroups.entrySet()) {
            final var events = group.getValue();
            units.add(new WorkUnit(group.getKey(), events, true, budget -> processDocumentGroup(events, budget)));
        }
        for (final var group : historyGroups.entrySet()) {
            final var events = group.getValue();
            units.add(new WorkUnit(group.getKey(), events, false, _ -> ScriptRunHistory.writeAll(events)));
        }
        for (final var event : others) {
            units.add(new WorkUnit(collectionOf(event), List.of(event), isIndexMaintenance(event),
                    budget -> processEvent(event, budget)));
        }
        return units;
    }

    private static Outcome attempt(WorkUnit unit, long lockBudgetMs) {
        try {
            unit.work().run(lockBudgetMs);
        } catch (CollectionBusyException busy) {
            return Outcome.BUSY;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Outcome.INTERRUPTED;
        } catch (Exception e) {
            logger.warning(abandonedWork(unit.collection(), e));
        }
        return Outcome.DONE;
    }

    private static List<Event> withEventsOf(List<WorkUnit> units, List<Event> deferred) {
        for (final var unit : units) {
            deferred.addAll(unit.events());
        }
        return deferred;
    }

    private static long lockBudget() {
        return configuration.getTransactionLockTimeoutMs();
    }

    private interface IndexMaintenance {
        void run() throws IOException, InterruptedException;
    }

    private static IOException indexFailureOf(IndexMaintenance maintenance) throws InterruptedException {
        try {
            maintenance.run();
            return null;
        } catch (IOException failure) {
            return failure;
        }
    }

    private static String abandonedWork(String collIdentifier, Exception cause) {
        final var target = collIdentifier == null ? "" : " on " + collIdentifier;
        return "Failed to process a background event" + target + ": " + cause.getMessage()
                + ". Its field indexes may be stale - run REINDEX on that collection.";
    }

    private static String collectionOf(Event event) {
        return switch (event) {
            case DocumentEvent entityEvent ->
                entityEvent.getProjectName() + Globals.COLL_IDENTIFIER_SEPARATOR + entityEvent.getCollName();
            case BulkDocumentEvent bulkEvent ->
                bulkEvent.getProjectName() + Globals.COLL_IDENTIFIER_SEPARATOR + bulkEvent.getCollName();
            default -> null;
        };
    }

    private static void processDocumentGroup(List<DocumentEvent> group, long lockBudgetMs)
            throws IOException, InterruptedException {
        if (group.size() == 1) {
            processDocumentEvent(group.getFirst(), lockBudgetMs);
            return;
        }
        final var first = group.getFirst();
        final var projectName = first.getProjectName();
        final var collName = first.getCollName();
        if (belongsToAnotherIncarnation(first)) {
            clearPendingEvents(group);
            return;
        }
        final var ids = new LinkedHashSet<String>();
        final var refs = new ArrayList<DocumentRef>(group.size());
        for (final var event : group) {
            ids.add(event.getId());
            refs.add(event.getEntity());
        }
        final var indexFailure = indexFailureOf(() -> IndexHelper.bulkUpdateIndexes(projectName, collName,
                new ArrayList<>(ids), lockBudgetMs, IndexPriors.of(refs)));
        bookGroupPages(projectName, collName, group, first.getIncarnation());
        if (indexFailure != null) {
            throw indexFailure;
        }
        clearPendingEvents(group);
    }

    private static void bookGroupPages(String projectName, String collName, List<DocumentEvent> group, long incarnation)
            throws InterruptedException {
        final var created = new ArrayList<DocumentRef>(group.size());
        final var others = new ArrayList<DocumentRef>(group.size());
        for (final var event : group) {
            (event.getType() == EventType.CREATED ? created : others).add(event.getEntity());
        }
        AdminOperationHelper.bookWritePathPages(projectName, collName, created, others, incarnation);
    }

    private static void clearPendingEvents(List<DocumentEvent> group) {
        for (final var event : group) {
            clearPendingEvent(event);
        }
    }

    private static void clearPendingEvent(DocumentEvent event) {
        pendingIndexWrites.clear(event.getProjectName(), event.getCollName(), event.getId(),
                event.getPendingGeneration());
    }

    public static void processEvent(Event event) throws IOException, InterruptedException {
        processEvent(event, lockBudget());
    }

    private static void processEvent(Event event, long lockBudgetMs) throws IOException, InterruptedException {
        switch (event) {
            case DocumentEvent entityEvent -> processDocumentEvent(entityEvent, lockBudgetMs);
            case BulkDocumentEvent bulkDocumentEvent -> processBulkDocumentEvent(bulkDocumentEvent, lockBudgetMs);
            case ScriptRunHistoryEvent historyEvent -> ScriptRunHistory.writeAll(List.of(historyEvent));
            default -> throw new IllegalStateException("Unexpected value: " + event);
        }
    }

    public static void processMaintenance(Event event) throws IOException, InterruptedException {
        switch (event) {
            case CollectionUsageFlushEvent _ -> flushUsage();
            case CollectionUsageCleanupEvent _ ->
                AdminOperationHelper.cleanupCollectionUsage(memoryManagement.usageRetentionMillis());
            case WalCheckpointEvent _ -> IdleLogCheckpoint.runRequested();
            case IndexRepairEvent repair -> IndexRepairPass.run(repair);
            default -> throw new IllegalStateException("Unexpected maintenance event: " + event);
        }
    }

    private static void flushUsage() throws IOException, InterruptedException {
        final var dirty = memoryManagement.takeDirtyUsage();
        try {
            AdminOperationHelper.flushCollectionUsage(dirty);
        } catch (IOException | InterruptedException | RuntimeException e) {
            memoryManagement.requeueUsage(dirty);
            throw e;
        }
    }

    private static void processBulkDocumentEvent(BulkDocumentEvent event, long lockBudgetMs)
            throws IOException, InterruptedException {
        final var projectName = event.getProjectName();
        final var collName = event.getCollName();
        if (belongsToAnotherIncarnation(event)) {
            clearPending(event, event.getInserted());
            clearPending(event, event.getUpdated());
            return;
        }
        final var indexFailure = indexFailureOf(() -> IndexHelper.bulkUpdateIndexes(projectName, collName,
                idsOf(event.getInserted(), event.getUpdated()), lockBudgetMs,
                IndexPriors.of(event.getInserted(), event.getUpdated())));
        AdminOperationHelper.bookWritePathPages(projectName, collName, event.getInserted(), event.getUpdated(),
                event.getIncarnation());
        if (indexFailure != null) {
            throw indexFailure;
        }
        clearPending(event, event.getInserted());
        clearPending(event, event.getUpdated());
    }

    private static void clearPending(BulkDocumentEvent event, List<DocumentRef> entries) {
        final var ids = new ArrayList<String>(entries.size());
        for (var entry : entries) {
            ids.add(entry.id());
        }
        pendingIndexWrites.clear(event.getProjectName(), event.getCollName(), ids, event.getPendingGeneration());
    }

    private static List<String> idsOf(List<DocumentRef> inserted, List<DocumentRef> updated) {
        final var ids = new ArrayList<String>(inserted.size() + updated.size());
        for (var entry : inserted) {
            ids.add(entry.id());
        }
        for (var entry : updated) {
            ids.add(entry.id());
        }
        return ids;
    }

    private static void processDocumentEvent(DocumentEvent event, long lockBudgetMs)
            throws IOException, InterruptedException {
        final var projectName = event.getProjectName();
        final var collName = event.getCollName();
        final var id = event.getId();
        if (belongsToAnotherIncarnation(event)) {
            pendingIndexWrites.clear(projectName, collName, id, event.getPendingGeneration());
            return;
        }
        final var indexFailure = indexFailureOf(() -> IndexHelper.bulkUpdateIndexes(projectName, collName,
                Collections.singletonList(id), lockBudgetMs, IndexPriors.of(List.of(event.getEntity()))));
        AdminOperationHelper.updateEntryCount(projectName, collName, event.getType(), event.getEntity(),
                event.getIncarnation());
        if (indexFailure != null) {
            throw indexFailure;
        }
        pendingIndexWrites.clear(projectName, collName, id, event.getPendingGeneration());
    }

    private static boolean belongsToAnotherIncarnation(CollectionScopedEvent event) {
        final var entry = AdminOperationHelper.getCollectionEntry(event.getProjectName(), event.getCollName());
        return entry == null || !CollectionIncarnation.sameLife(event.getIncarnation(), entry.getIncarnation());
    }

}
