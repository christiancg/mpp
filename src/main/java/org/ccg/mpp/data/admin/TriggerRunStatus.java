package org.ccg.mpp.data.admin;

public enum TriggerRunStatus {
    PENDING, DEAD_LETTERED, STAGED;

    public TriggerRunStatus reported() {
        return this == STAGED ? PENDING : this;
    }
}
