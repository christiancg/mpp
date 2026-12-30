package org.ccg.mpp.ops;

import java.io.IOException;
import java.util.List;
import java.util.Objects;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.req.BulkSaveRequest;
import org.ccg.mpp.ops.req.SaveRequest;
import org.ccg.mpp.ops.resp.OperationResponse;

public final class InsertOnlyGuard {
    private static final int MAX_NAMED_IDS = 10;
    private static final Cache cache = IocContainer.get(Cache.class);

    private InsertOnlyGuard() {
    }

    static OperationResponse check(SaveRequest request) throws IOException {
        if (!request.isFailOnUpdate()) {
            return null;
        }
        final var id = unambiguousId(request);
        if (id == null) {
            return null;
        }
        final var rows = cache.pkRowsForWriter(request.getProjectName(), request.getCollectionName(), List.of(id));
        return rows.row(id) == null
                ? null
                : new OperationResponse(OperationType.SAVE, ErrorCode.DOCUMENT_ALREADY_EXISTS);
    }

    static OperationResponse check(BulkSaveRequest request) throws IOException {
        if (!request.isFailOnUpdate()) {
            return null;
        }
        final var ids = request.getDocuments().stream().map(InsertOnlyGuard::idOf).filter(Objects::nonNull).distinct()
                .toList();
        if (ids.isEmpty()) {
            return null;
        }
        final var rows = cache.pkRowsForWriter(request.getProjectName(), request.getCollectionName(), ids);
        return bulkRefusal(ids.stream().filter(id -> rows.row(id) != null).toList());
    }

    public static OperationResponse bulkRefusal(List<String> existingIds) {
        if (existingIds.isEmpty()) {
            return null;
        }
        final var named = String.join(", ", existingIds.subList(0, Math.min(existingIds.size(), MAX_NAMED_IDS)));
        final var unnamed = existingIds.size() - MAX_NAMED_IDS;
        return new OperationResponse(OperationType.BULK_SAVE, ErrorCode.DOCUMENT_ALREADY_EXISTS,
                unnamed > 0 ? named + " and " + unnamed + " more" : named);
    }

    private static String idOf(JsonObject object) {
        return object.get(Globals.PK_FIELD) instanceof JsonString id ? id.getValue() : null;
    }

    private static String unambiguousId(SaveRequest request) {
        final var requestId = request.get_id();
        final var objectId = idOf(request.getDocument());
        if (objectId == null) {
            return requestId;
        }
        return requestId == null || requestId.equals(objectId) ? objectId : null;
    }
}
