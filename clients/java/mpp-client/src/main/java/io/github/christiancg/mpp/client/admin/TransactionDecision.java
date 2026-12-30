package io.github.christiancg.mpp.client.admin;

public enum TransactionDecision {
    COMMIT, ABORT;

    public String wireName() {
        return name();
    }
}
