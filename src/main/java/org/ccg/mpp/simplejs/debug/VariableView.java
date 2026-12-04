package org.ccg.mpp.simplejs.debug;

public record VariableView(String name, String value, String type, int variablesReference, int namedVariables,
        int indexedVariables) {
}
