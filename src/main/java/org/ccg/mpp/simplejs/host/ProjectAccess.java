package org.ccg.mpp.simplejs.host;

import java.util.List;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.simplejs.builtins.Intrinsics;

public interface ProjectAccess {
    default void useIntrinsics(Intrinsics intrinsics) {
    }

    default String scopedProject() {
        return null;
    }

    default boolean mayReadProcedureSource() {
        return false;
    }

    JsonObject findById(String db, String coll, String id);

    List<JsonObject> aggregate(String db, String coll, JsonArray pipeline);

    default boolean ordersResults(String db, String coll, JsonArray pipeline) {
        return true;
    }

    default int firstUnorderedCut(String db, String coll, JsonArray pipeline) {
        return -1;
    }

    JsonObject save(String db, String coll, JsonObject document);

    JsonObject insert(String db, String coll, JsonObject document);

    BulkSaveOutcome bulkSave(String db, String coll, List<JsonObject> documents);

    BulkSaveOutcome bulkInsert(String db, String coll, List<JsonObject> documents);

    void delete(String db, String coll, String id);

    long deleteWhere(String db, String coll, JsonObject condition);

    long updateWhere(String db, String coll, JsonObject condition, JsonObject patch);

    long update(String db, String coll, JsonObject condition, JsonObject changes);

    boolean updateById(String db, String coll, String id, JsonObject changes);

    List<String> listCollections(String db);

    List<String> listProjects();

    void beginTransaction();

    void commitTransaction();

    void rollbackTransaction();
}
