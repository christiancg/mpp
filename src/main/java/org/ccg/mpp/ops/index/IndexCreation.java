package org.ccg.mpp.ops.index;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ex.DuplicateIndexKeyException;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.AdminOperationHelper;
import org.ccg.mpp.ops.CollectionReadinessGuard;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.IndexHelper;
import org.ccg.mpp.ops.OnDiskNameRegistry;
import org.ccg.mpp.ops.OperationLocks;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.req.CreateIndexRequest;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.utils.TextIndexName;

final class IndexCreation {
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final FileSystem fs = IocContainer.get(FileSystem.class);
    private static final Configuration configuration = Configuration.getInstance();

    private IndexCreation() {
    }

    static OperationResponse process(CreateIndexRequest request) {
        final var projectName = request.getProjectName();
        final var collName = request.getCollectionName();
        final var targets = indexNamesOf(request);
        final var tooMany = tooManyIndexes(targets.size());
        if (tooMany != null) {
            return tooMany;
        }
        return OperationLocks.withCollectionLock(projectName, collName, OperationType.CREATE_INDEX,
                ErrorCode.ERROR_CREATING_INDEX, () -> {
                    final var readinessError = CollectionReadinessGuard.check(OperationType.CREATE_INDEX, projectName,
                            collName);
                    if (readinessError != null) {
                        return readinessError;
                    }
                    final var missing = new ArrayList<String>();
                    for (final var fieldName : targets) {
                        if (cache.isIndexMissing(projectName, collName, fieldName)
                                || request.isUnique() && !isUnique(projectName, collName, fieldName)) {
                            missing.add(fieldName);
                        }
                    }
                    if (missing.isEmpty()) {
                        return OperationResponse.ok(OperationType.CREATE_INDEX,
                                "Index already exists for " + fieldsLabel(targets));
                    }
                    final var refusal = refusalOf(projectName, collName, missing);
                    if (refusal != null) {
                        return refusal;
                    }
                    final var unfinished = missing.stream()
                            .filter(fieldName -> fs.indexMarkers().isMarked(projectName, collName, fieldName)).toList();
                    for (final var fieldName : missing) {
                        fs.indexMarkers().mark(projectName, collName, fieldName);
                    }
                    try {
                        build(request, missing);
                    } catch (DuplicateIndexKeyException duplicates) {
                        missing.stream().filter(fieldName -> !unfinished.contains(fieldName))
                                .forEach(fieldName -> fs.indexMarkers().clear(projectName, collName, fieldName));
                        return new OperationResponse(OperationType.CREATE_INDEX, ErrorCode.DUPLICATE_KEY,
                                duplicates.getMessage());
                    }
                    for (final var fieldName : missing) {
                        AdminOperationHelper.saveNewIndex(projectName, collName, fieldName, request.isUnique());
                        fs.indexMarkers().clear(projectName, collName, fieldName);
                    }
                    return OperationResponse.ok(OperationType.CREATE_INDEX, createdMessage(request, targets, missing));
                });
    }

    private static List<String> indexNamesOf(CreateIndexRequest request) {
        final var fieldNames = request.targetFieldNames();
        return request.isText() ? fieldNames.stream().map(TextIndexName::of).toList() : fieldNames;
    }

    private static boolean isUnique(String projectName, String collName, String fieldName) {
        return cache.getUniqueIndexes(projectName, collName).contains(fieldName);
    }

    private static void build(CreateIndexRequest request, List<String> missing)
            throws IOException, InterruptedException {
        if (request.isUnique()) {
            IndexBuild.buildUnique(request.getProjectName(), request.getCollectionName(), missing.getFirst());
        } else {
            IndexHelper.createIndexes(request.getProjectName(), request.getCollectionName(), missing);
        }
    }

    private static OperationResponse refusalOf(String projectName, String collName, List<String> missing) {
        final var registered = cache.getIndexesForCollection(projectName, collName);
        final var unregistered = (int) missing.stream().filter(fieldName -> !registered.contains(fieldName)).count();
        final var tooMany = tooManyIndexes(registered.size() + unregistered);
        if (tooMany != null) {
            return tooMany;
        }
        final var byOnDiskKey = new HashMap<String, String>();
        for (final var fieldName : missing) {
            var colliding = OnDiskNameRegistry.collidingIndexField(projectName, collName, fieldName);
            if (colliding == null) {
                final var earlier = byOnDiskKey.putIfAbsent(OnDiskNameRegistry.onDiskKey(fieldName), fieldName);
                colliding = earlier == null || earlier.equals(fieldName) ? null : earlier;
            }
            if (colliding != null) {
                return new OperationResponse(OperationType.CREATE_INDEX, ErrorCode.NAME_COLLIDES_ON_DISK,
                        TextIndexName.displayName(colliding));
            }
        }
        return null;
    }

    private static OperationResponse tooManyIndexes(int indexCount) {
        final var maxIndexes = configuration.intValue(ConfigKey.MAX_INDEXES_PER_COLLECTION);
        if (indexCount <= maxIndexes) {
            return null;
        }
        return new OperationResponse(OperationType.CREATE_INDEX,
                ErrorCode.TOO_MANY_INDEXES_FOR_COLLECTION.getDefaultMessage() + " (" + maxIndexes + ")",
                ErrorCode.TOO_MANY_INDEXES_FOR_COLLECTION);
    }

    private static String createdMessage(CreateIndexRequest request, List<String> targets, List<String> missing) {
        final var created = createdPrefix(request) + fieldsLabel(missing);
        if (missing.size() == targets.size()) {
            return created;
        }
        final var existing = new ArrayList<>(targets);
        existing.removeAll(missing);
        return created + "; already existed for " + fieldsLabel(existing);
    }

    private static String createdPrefix(CreateIndexRequest request) {
        if (request.isText()) {
            return "Created text index for ";
        }
        return request.isUnique() ? "Created unique index for " : "Created index for ";
    }

    private static String fieldsLabel(List<String> indexNames) {
        final var fieldNames = indexNames.stream()
                .map(name -> TextIndexName.isText(name) ? TextIndexName.fieldOf(name) : name).toList();
        return fieldNames.size() == 1 ? "field: " + fieldNames.getFirst() : "fields: " + String.join(", ", fieldNames);
    }
}
