package org.ccg.mpp.ops.debug;

import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;
import org.ccg.mpp.simplejs.debug.StopKind;

public class DebugMetrics {
    private final Map<StopKind, LongAdder> pauses = new EnumMap<>(StopKind.class);

    public DebugMetrics() {
        for (final var kind : StopKind.values()) {
            pauses.put(kind, new LongAdder());
        }
    }

    void notePause(StopKind kind) {
        pauses.get(kind).increment();
    }

    public long pauses(StopKind kind) {
        return pauses.get(kind).sum();
    }
}
