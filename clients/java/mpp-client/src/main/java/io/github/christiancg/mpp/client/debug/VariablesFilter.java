package io.github.christiancg.mpp.client.debug;

import java.util.Locale;

public enum VariablesFilter {
    INDEXED, NAMED;

    public String wireName() {
        return name().toLowerCase(Locale.ROOT);
    }
}
