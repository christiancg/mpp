package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.utils.TextIndexName;

public class DropIndexRequest extends OperationRequest {
    private String field;
    private boolean text;

    public DropIndexRequest(String projectName, String collectionName, String field) {
        super(OperationType.DROP_INDEX, projectName, collectionName);
        this.field = field;
    }

    public String getField() {
        return field;
    }

    public void setField(String field) {
        this.field = field;
    }

    public boolean isText() {
        return text;
    }

    public void setText(boolean text) {
        this.text = text;
    }

    public String indexName() {
        return text ? TextIndexName.of(field) : field;
    }
}
