package org.ccg.mpp.ops.req;

import java.util.List;
import org.ccg.mpp.ops.OperationType;

public class ReindexRequest extends OperationRequest {
    private List<String> fields;
    private boolean primaryKey;

    public ReindexRequest() {
        super(OperationType.REINDEX, null, null);
    }

    public ReindexRequest(String projectName, String collectionName, List<String> fields) {
        this(projectName, collectionName, fields, false);
    }

    public ReindexRequest(String projectName, String collectionName, List<String> fields, boolean primaryKey) {
        super(OperationType.REINDEX, projectName, collectionName);
        this.fields = fields;
        this.primaryKey = primaryKey;
    }

    public List<String> getFields() {
        return fields != null ? fields : List.of();
    }

    public void setFields(List<String> fields) {
        this.fields = fields;
    }

    public boolean isPrimaryKey() {
        return primaryKey;
    }

    public void setPrimaryKey(boolean primaryKey) {
        this.primaryKey = primaryKey;
    }
}
