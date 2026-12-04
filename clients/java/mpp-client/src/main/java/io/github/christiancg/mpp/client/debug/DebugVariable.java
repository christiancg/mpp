package io.github.christiancg.mpp.client.debug;

public record DebugVariable(String name, String value, String type, long variablesReference, int namedVariables,
        int indexedVariables) {
}
