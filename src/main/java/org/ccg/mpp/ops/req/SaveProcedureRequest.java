package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class SaveProcedureRequest extends VersionedDefinitionRequest {
    private String name;
    private String source;
    private String description;

    public SaveProcedureRequest() {
        super(OperationType.SAVE_PROCEDURE, null, null);
    }

    public SaveProcedureRequest(String projectName, String name, String source) {
        super(OperationType.SAVE_PROCEDURE, projectName, null);
        this.name = name;
        this.source = source;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

}
