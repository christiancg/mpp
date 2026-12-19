package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.utils.TextIndexName;

public class DropIndexRequest extends OperationRequest {
    private String fieldName;
    private boolean text;

    public DropIndexRequest(String projectName, String collectionName, String fieldName) {
        super(OperationType.DROP_INDEX, projectName, collectionName);
        this.fieldName = fieldName;
    }

    public String getFieldName() {
        return fieldName;
    }

    public void setFieldName(String fieldName) {
        this.fieldName = fieldName;
    }

    public boolean isText() {
        return text;
    }

    public void setText(boolean text) {
        this.text = text;
    }

    public String indexName() {
        return text ? TextIndexName.of(fieldName) : fieldName;
    }
}
