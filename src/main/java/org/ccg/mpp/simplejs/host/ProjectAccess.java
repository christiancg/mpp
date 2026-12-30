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

    JsonObject findById(String projectName, String collName, String id);

    List<JsonObject> aggregate(String projectName, String collName, JsonArray pipeline);

    default boolean ordersResults(String projectName, String collName, JsonArray pipeline) {
        return true;
    }

    default int firstUnorderedCut(String projectName, String collName, JsonArray pipeline) {
        return -1;
    }

    JsonObject save(String projectName, String collName, JsonObject document);

    JsonObject insert(String projectName, String collName, JsonObject document);

    BulkSaveOutcome bulkSave(String projectName, String collName, List<JsonObject> documents);

    BulkSaveOutcome bulkInsert(String projectName, String collName, List<JsonObject> documents);

    void delete(String projectName, String collName, String id);

    long deleteWhere(String projectName, String collName, JsonObject condition);

    long updateWhere(String projectName, String collName, JsonObject condition, JsonObject fields);

    long update(String projectName, String collName, JsonObject condition, JsonObject changes);

    boolean updateById(String projectName, String collName, String id, JsonObject changes);

    List<String> listCollections(String projectName);

    List<String> listProjects();

    void beginTransaction();

    void commitTransaction();

    void rollbackTransaction();
}
