package org.ccg.mpp.ops.resp;

public class DebugVariable {
    private final String name;
    private final String value;
    private final String type;
    private final int variablesReference;
    private final int namedVariables;
    private final int indexedVariables;

    public DebugVariable(String name, String value, String type, int variablesReference, int namedVariables,
            int indexedVariables) {
        this.name = name;
        this.value = value;
        this.type = type;
        this.variablesReference = variablesReference;
        this.namedVariables = namedVariables;
        this.indexedVariables = indexedVariables;
    }

    public String getName() {
        return name;
    }

    public String getValue() {
        return value;
    }

    public String getType() {
        return type;
    }

    public int getVariablesReference() {
        return variablesReference;
    }

    public int getNamedVariables() {
        return namedVariables;
    }

    public int getIndexedVariables() {
        return indexedVariables;
    }
}
