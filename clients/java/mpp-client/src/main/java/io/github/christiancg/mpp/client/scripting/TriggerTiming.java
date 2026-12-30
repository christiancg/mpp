package io.github.christiancg.mpp.client.scripting;

public enum TriggerTiming {
    AFTER, BEFORE;

    public String wireName() {
        return name();
    }
}
