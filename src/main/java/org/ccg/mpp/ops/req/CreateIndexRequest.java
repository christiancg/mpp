package org.ccg.mpp.ops.req;

import java.util.LinkedHashSet;
import java.util.List;
import org.ccg.mpp.ops.OperationType;

public class CreateIndexRequest extends OperationRequest {
    private String field;
    private List<String> fields;
    private boolean unique;
    private boolean text;

    public CreateIndexRequest(String projectName, String collectionName, String field) {
        super(OperationType.CREATE_INDEX, projectName, collectionName);
        this.field = field;
    }

    public static CreateIndexRequest ofFields(String projectName, String collectionName, List<String> fields) {
        final var request = new CreateIndexRequest(projectName, collectionName, null);
        request.setFields(fields);
        return request;
    }

    public String getField() {
        return field;
    }

    public void setField(String field) {
        this.field = field;
    }

    public List<String> getFields() {
        return fields;
    }

    public void setFields(List<String> fields) {
        this.fields = fields;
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
        if (field != null) {
            targets.add(field);
        }
        if (fields != null) {
            targets.addAll(fields);
        }
        return List.copyOf(targets);
    }
}
