package io.github.christiancg.mpp.client.scripting;

public enum TriggerMode {
    DOCUMENT, BATCH;

    public String wireName() {
        return name();
    }
}
