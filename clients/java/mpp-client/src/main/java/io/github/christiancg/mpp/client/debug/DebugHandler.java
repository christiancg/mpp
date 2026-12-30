package io.github.christiancg.mpp.client.debug;

import io.github.christiancg.mpp.client.error.DebugSessionEndedException;

public interface DebugHandler {
    void onEvent(DebugEvent event);

    default void onEnded(DebugSessionEndedException reason) {
    }

    default void onError(Throwable error) {
    }
}
