package org.ccg.mpp.ops;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.admin.AdminTransactionEntry;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;

public final class TxCommitLog {
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final String COLLECTIONS_FIELD = "collections";
    private static final String OP_IDS_FIELD = "opIds";
    private static final String COMMITTED_AT_FIELD = "committedAt";

    public record LocalCommitMarker(List<String> opIds, List<String> collections, long committedAt) {
    }

    private TxCommitLog() {
    }

    public static String markerId(String transactionId) {
        return transactionId + Globals.COLL_IDENTIFIER_SEPARATOR + AdminTransactionEntry.MARKER_LOCAL_COMMIT;
    }

    public static void recordLocalCommit(String transactionId, List<String> opIds, List<String> collections)
            throws Exception {
        AdminOperationHelper.saveTransactionOp(localCommitMarker(transactionId, opIds, collections));
    }

    public static AdminTransactionEntry localCommitMarker(String transactionId, List<String> opIds,
            List<String> collections) {
        final var payload = new JsonObject();
        payload.add(OP_IDS_FIELD, stringArray(opIds));
        payload.add(COLLECTIONS_FIELD, stringArray(collections));
        payload.addProperty(COMMITTED_AT_FIELD, Long.toString(System.currentTimeMillis()));
        return AdminTransactionEntry.marker(transactionId, AdminTransactionEntry.MARKER_LOCAL_COMMIT,
                AdminTransactionEntry.OP_TYPE_LOCAL_COMMIT, payload);
    }

    public static void clearLocalCommit(String transactionId) throws Exception {
        AdminOperationHelper.deleteTransactionOps(List.of(markerId(transactionId)));
    }

    public static boolean isLocallyCommitted(String transactionId) {
        return cache.getPkIndexTransaction(markerId(transactionId)) != null;
    }

    public static List<String> localCommitTransactionIds() {
        final var tail = Globals.COLL_IDENTIFIER_SEPARATOR + AdminTransactionEntry.MARKER_LOCAL_COMMIT;
        final var result = new ArrayList<String>();
        for (final var key : cache.getTransactionPkIndexes().keySet()) {
            if (key.endsWith(tail)) {
                result.add(key.substring(0, key.length() - tail.length()));
            }
        }
        return result;
    }

    public static LocalCommitMarker readLocalCommitMarker(String transactionId) throws Exception {
        final var entries = AdminOperationHelper.readTransactionOps(List.of(markerId(transactionId)));
        if (entries.isEmpty()) {
            return null;
        }
        final var payload = entries.getFirst().getPayload();
        final var committedAt = payload.has(COMMITTED_AT_FIELD)
                ? Long.parseLong(payload.get(COMMITTED_AT_FIELD).asJsonString().getValue())
                : 0L;
        return new LocalCommitMarker(readStringArray(payload, OP_IDS_FIELD),
                readStringArray(payload, COLLECTIONS_FIELD), committedAt);
    }

    private static JsonArray stringArray(List<String> values) {
        final var array = new JsonArray();
        if (values != null) {
            for (final var value : values) {
                array.add(new JsonString(value));
            }
        }
        return array;
    }

    private static List<String> readStringArray(JsonObject payload, String field) {
        final var result = new ArrayList<String>();
        if (!payload.has(field)) {
            return result;
        }
        for (final var element : payload.get(field).asJsonArray().asList()) {
            result.add(element.asJsonString().getValue());
        }
        return result;
    }
}
