package org.ccg.mpp.ops.req;

import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.OperationType;

public class SaveResourceRequest extends VersionedDefinitionRequest {
    private String name;
    private String kind;
    private String description;
    private JsonBaseElement value;
    private String source;
    private JsonObject options;
    private transient JsonObject presealed;

    @SuppressWarnings("unused")
    public SaveResourceRequest() {
        super(OperationType.SAVE_RESOURCE, null, null);
    }

    public SaveResourceRequest(String projectName, String name, String kind) {
        super(OperationType.SAVE_RESOURCE, projectName, null);
        this.name = name;
        this.kind = kind;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getKind() {
        return kind;
    }

    public void setKind(String kind) {
        this.kind = kind;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public JsonBaseElement getValue() {
        return value;
    }

    public void setValue(JsonBaseElement value) {
        this.value = value;
    }

    public boolean hasValue() {
        return value != null && !value.isJsonNull();
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public JsonObject getOptions() {
        return options;
    }

    public void setOptions(JsonObject options) {
        this.options = options;
    }

    public JsonObject getPresealed() {
        return presealed;
    }

    public void setPresealed(JsonObject presealed) {
        this.presealed = presealed;
    }
}
