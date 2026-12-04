package org.ccg.mpp.ops.resp;

import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public class DebugEvaluateResponse extends OperationResponse {
    private final String value;
    private final String valueType;
    private final int variablesReference;
    private final int indexedVariables;

    public DebugEvaluateResponse(String value, String valueType, int variablesReference, int indexedVariables) {
        super(OperationType.DEBUG_EVALUATE, OperationStatus.OK, "Evaluated");
        this.value = value;
        this.valueType = valueType;
        this.variablesReference = variablesReference;
        this.indexedVariables = indexedVariables;
    }

    public String getValue() {
        return value;
    }

    public String getValueType() {
        return valueType;
    }

    public int getVariablesReference() {
        return variablesReference;
    }

    public int getIndexedVariables() {
        return indexedVariables;
    }
}
