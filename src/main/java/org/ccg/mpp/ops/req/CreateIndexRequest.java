package org.ccg.mpp.ops.req;

import java.util.LinkedHashSet;
import java.util.List;
import org.ccg.mpp.ops.OperationType;

public class CreateIndexRequest extends OperationRequest {
    private String fieldName;
    private List<String> fieldNames;
    private boolean unique;
    private boolean text;

    public CreateIndexRequest(String projectName, String collectionName, String fieldName) {
        super(OperationType.CREATE_INDEX, projectName, collectionName);
        this.fieldName = fieldName;
    }

    public static CreateIndexRequest ofFields(String projectName, String collectionName, List<String> fieldNames) {
        final var request = new CreateIndexRequest(projectName, collectionName, null);
        request.setFieldNames(fieldNames);
        return request;
    }

    public String getFieldName() {
        return fieldName;
    }

    public void setFieldName(String fieldName) {
        this.fieldName = fieldName;
    }

    public List<String> getFieldNames() {
        return fieldNames;
    }

    public void setFieldNames(List<String> fieldNames) {
        this.fieldNames = fieldNames;
    }

    public boolean isUnique() {
        return unique;
    }

    public void setUnique(boolean unique) {
        this.unique = unique;
    }

    public boolean isText() {
        return text;
    }

    public void setText(boolean text) {
        this.text = text;
    }

    public List<String> targetFieldNames() {
        final var targets = new LinkedHashSet<String>();
        if (fieldName != null) {
            targets.add(fieldName);
        }
        if (fieldNames != null) {
            targets.addAll(fieldNames);
        }
        return List.copyOf(targets);
    }
}
