package io.github.christiancg.mpp.client.admin;

public enum TriggerRunDecision {
    REPLAY, DISCARD;

    public String wireName() {
        return name();
    }
}
