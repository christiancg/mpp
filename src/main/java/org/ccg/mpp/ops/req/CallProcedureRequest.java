package org.ccg.mpp.ops.req;

import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.OperationType;

public class CallProcedureRequest extends OperationRequest {
    private String name;
    private JsonObject args;

    public CallProcedureRequest() {
        super(OperationType.CALL_PROCEDURE, null, null);
    }

    public CallProcedureRequest(String projectName, String name, JsonObject args) {
        super(OperationType.CALL_PROCEDURE, projectName, null);
        this.name = name;
        this.args = args;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public JsonObject getArgs() {
        return args == null ? new JsonObject() : args;
    }

    public void setArgs(JsonObject args) {
        this.args = args;
    }
}
