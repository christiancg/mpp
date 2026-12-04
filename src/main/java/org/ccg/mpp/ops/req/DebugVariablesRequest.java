package org.ccg.mpp.ops.req;

import org.ccg.mpp.ops.OperationType;

public class DebugVariablesRequest extends DebugRunRequest {
    private int variablesReference;
    private String filter;
    private int start;
    private int count;

    public DebugVariablesRequest() {
        super(OperationType.DEBUG_VARIABLES);
    }

    public int getVariablesReference() {
        return variablesReference;
    }

    public void setVariablesReference(int variablesReference) {
        this.variablesReference = variablesReference;
    }

    public String getFilter() {
        return filter;
    }

    public void setFilter(String filter) {
        this.filter = filter;
    }

    public int getStart() {
        return start;
    }

    public void setStart(int start) {
        this.start = start;
    }

    public int getCount() {
        return count;
    }

    public void setCount(int count) {
        this.count = count;
    }
}
