package org.ccg.mpp.ops.resp;

public class DebugScope {
    private final String name;
    private final int variablesReference;
    private final boolean expensive;

    public DebugScope(String name, int variablesReference, boolean expensive) {
        this.name = name;
        this.variablesReference = variablesReference;
        this.expensive = expensive;
    }

    public String getName() {
        return name;
    }

    public int getVariablesReference() {
        return variablesReference;
    }

    public boolean isExpensive() {
        return expensive;
    }
}
