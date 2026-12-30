package org.ccg.mpp.ops.index;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.ccg.mpp.bckg_ops.PendingIndexWrites;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.data.PkIndexEntry;
import org.ccg.mpp.ex.PkIndexRebuildRefusedException;
import org.ccg.mpp.fault.FaultInjector;
import org.ccg.mpp.fault.FaultPoint;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.fs.PkIndexRebuildPlan;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.IndexHelper;
import org.ccg.mpp.ops.OperationLocks;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.admin.PageOccupancyReconciler;
import org.ccg.mpp.ops.req.CreateIndexRequest;
import org.ccg.mpp.ops.req.DropIndexRequest;
import org.ccg.mpp.ops.req.ReindexRequest;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.PkReindexResponse;
import org.ccg.mpp.ops.resp.ReindexResponse;
import org.ccg.mpp.ops.snapshot.SnapshotRegistry;
import org.ccg.mpp.utils.TextIndexName;

// Index files are built and the field registered in admin metadata under one held collection write lock,
// which stops a save landing mid-build from being skipped as "not a known index".
public final class IndexOperationHelper {
    private static final Cache cache = IocContainer.get(Cache.class);
    @SuppressWarnings("FieldMayBeFinal")
    private static FileSystem fs = IocContainer.get(FileSystem.class);
    private static final PendingIndexWrites pendingIndexWrites = IocContainer.get(PendingIndexWrites.class);
    private static final FaultInjector faultInjector = IocContainer.get(FaultInjector.class);
    private static final SnapshotRegistry snapshots = IocContainer.get(SnapshotRegistry.class);

    private IndexOperationHelper() {
    }

    public static OperationResponse processCreateIndex(CreateIndexRequest createIndexRequest) {
        return IndexCreation.process(createIndexRequest);
    }

    public static OperationResponse processDropIndex(DropIndexRequest dropIndexRequest) {
        final var projectName = dropIndexRequest.getProjectName();
        final var collName = dropIndexRequest.getCollectionName();
        final var fieldName = dropIndexRequest.indexName();
        final var label = dropIndexRequest.isText()
                ? "Text index '" + dropIndexRequest.getField() + "'"
                : "Index '" + fieldName + "'";
        // The collection write lock makes the file deletion and the unregistration atomic with respect to
        // saves and the background indexer.
        return OperationLocks.withCollectionLock(projectName, collName, OperationType.DROP_INDEX,
                ErrorCode.ERROR_DROPPING_INDEX, () -> {
                    if (cache.getIndexesForCollection(projectName, collName).contains(fieldName)) {
                        fs.indexMarkers().mark(projectName, collName, fieldName);
                    }
                    final var result = IndexHelper.dropIndex(projectName, collName, fieldName);
                    if (result) {
                        AdminOperationHelper.dropIndex(projectName, collName, fieldName);
                        fs.indexMarkers().clear(projectName, collName, fieldName);
                        return OperationResponse.ok(OperationType.DROP_INDEX, label + " dropped successfully");
                    } else {
                        return new OperationResponse(OperationType.DROP_INDEX, ErrorCode.INDEX_NOT_FOUND,
                                TextIndexName.displayName(fieldName));
                    }
                });
    }

    public static OperationResponse processReindex(ReindexRequest request) {
        return processReindex(request, false);
    }

    public static OperationResponse processReindex(ReindexRequest request, boolean bounded) {
        final var projectName = request.getProjectName();
        final var collName = request.getCollectionName();
        return OperationLocks.withCollectionLock(projectName, collName, OperationType.REINDEX,
                ErrorCode.ERROR_REINDEXING, bounded, () -> {
                    final var registeredIndexes = cache.getIndexesForCollection(projectName, collName);
                    final var requested = new ArrayList<String>();
                    for (var fieldName : request.getFields()) {
                        final var indexesOfField = indexesOf(fieldName, registeredIndexes);
                        if (indexesOfField.isEmpty()) {
                            return new OperationResponse(OperationType.REINDEX, ErrorCode.INDEX_NOT_FOUND, fieldName);
                        }
                        requested.addAll(indexesOfField);
                    }
                    if (request.isPrimaryKey()) {
                        return reindexWithPrimaryKey(request, requested, registeredIndexes);
                    }
                    final var targets = fieldTargets(requested, registeredIndexes, null);
                    rebuildFieldIndexes(projectName, collName, targets, registeredIndexes);
                    if (targets.isEmpty()) {
                        return new ReindexResponse("No indexes to rebuild", List.of());
                    }
                    return new ReindexResponse("Rebuilt " + targets.size() + " index(es)",
                            TextIndexName.displayNames(targets));
                });
    }

    private static List<String> indexesOf(String fieldName, Set<String> registeredIndexes) {
        return Stream.of(fieldName, TextIndexName.of(fieldName)).filter(registeredIndexes::contains).toList();
    }

    private static OperationResponse reindexWithPrimaryKey(ReindexRequest request, List<String> requested,
            Set<String> registeredIndexes) throws Exception {
        final var projectName = request.getProjectName();
        final var collName = request.getCollectionName();
        final PkIndexRebuildPlan rebuild;
        cache.userCache().evictCollection(projectName, collName);
        try {
            rebuild = fs.planPkIndexRebuild(projectName, collName);
        } catch (PkIndexRebuildRefusedException refused) {
            return new OperationResponse(OperationType.REINDEX, ErrorCode.PRIMARY_KEY_REBUILD_REFUSED,
                    refused.getMessage());
        }
        final var targets = fieldTargets(requested, registeredIndexes, rebuild);
        recordFieldIndexWork(projectName, collName, rebuild, targets);
        snapshots.abortCollection(projectName, collName, "the primary-key index of " + collName + " was rebuilt");
        fs.applyPkIndexRebuild(projectName, collName, rebuild);
        faultInjector.at(FaultPoint.PK_INDEX_REPLACED, Cache.getCollectionIdentifier(projectName, collName));
        cache.userCache().evictPkIndex(projectName, collName);
        cache.userCache().evictCollectionDocuments(projectName, collName);
        PageOccupancyReconciler.rebuildRows(projectName, collName);
        rebuildFieldIndexes(projectName, collName, targets, registeredIndexes);
        final var rebuiltFields = targets.isEmpty() ? "" : " and " + targets.size() + " index(es)";
        return new PkReindexResponse(
                "Rebuilt the primary-key index (" + rebuild.entries() + " entries)" + rebuiltFields,
                TextIndexName.displayNames(targets), rebuild);
    }

    private static void recordFieldIndexWork(String projectName, String collName, PkIndexRebuildPlan rebuild,
            List<String> targets) throws IOException {
        for (var fieldName : targets) {
            fs.indexMarkers().mark(projectName, collName, fieldName);
        }
        if (!rebuild.previousReadable()) {
            return;
        }
        if (!rebuild.appeared().isEmpty()) {
            PageOccupancyReconciler.scheduleIndexRepairOf(projectName, collName,
                    rebuild.appeared().stream().map(PkIndexEntry::getValue).toList());
        }
        PageOccupancyReconciler.scheduleIndexCleanupFor(rebuild.vanished());
    }

    private static List<String> fieldTargets(List<String> requested, Set<String> registeredIndexes,
            PkIndexRebuildPlan rebuild) {
        final var everyIndex = new ArrayList<>(registeredIndexes);
        if (rebuild == null) {
            return requested.isEmpty() ? everyIndex : requested;
        }
        return rebuild.previousReadable() ? requested : everyIndex;
    }

    private static void rebuildFieldIndexes(String projectName, String collName, List<String> targets,
            Set<String> registeredIndexes) throws IOException, InterruptedException {
        for (var fieldName : targets) {
            fs.indexMarkers().mark(projectName, collName, fieldName);
        }
        for (var fieldName : targets) {
            IndexHelper.dropIndex(projectName, collName, fieldName);
        }
        IndexBuild.buildAll(projectName, collName, targets);
        for (var fieldName : targets) {
            fs.indexMarkers().clear(projectName, collName, fieldName);
        }
        clearDirtyMarkerIfFullyRebuilt(projectName, collName, targets, registeredIndexes);
    }

    private static void clearDirtyMarkerIfFullyRebuilt(String projectName, String collName, List<String> rebuiltFields,
            Set<String> registeredIndexes) {
        if (Set.copyOf(rebuiltFields).containsAll(registeredIndexes)) {
            pendingIndexWrites.clearCollection(projectName, collName);
            fs.indexMarkers().retireDirty(projectName, collName);
            fs.indexMarkers().clearUncleanStop(projectName, collName);
        }
    }
}
