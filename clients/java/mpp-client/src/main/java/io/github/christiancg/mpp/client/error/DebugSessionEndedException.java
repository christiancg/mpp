package io.github.christiancg.mpp.client.error;

import io.github.christiancg.mpp.client.protocol.Status;

public class DebugSessionEndedException extends MppException {
    public DebugSessionEndedException(String message, String rawCode, Status status) {
        super(message, rawCode, status);
    }
}
