package org.ccg.mpp.simplejs.host;

import org.ccg.mpp.simplejs.exceptions.ScriptMemoryException;

public final class ScriptHeapGuard {
    public static final String CEILING_MESSAGE = "Script stopped: the server heap is above its scripting ceiling";
    private static final long PERCENT = 100L;
    private static final Runtime RUNTIME = Runtime.getRuntime();
    public static final int OFF = 0;
    private static volatile int ceilingPercent = OFF;

    private ScriptHeapGuard() {
    }

    public static void setCeilingPercent(int percent) {
        if (percent != OFF) {
            HeapAfterCollection.listen();
        }
        ceilingPercent = percent;
    }

    public static void check(long pendingBytes) {
        final var percent = ceilingPercent;
        if (percent == OFF) {
            return;
        }
        final var ceiling = RUNTIME.maxMemory() / PERCENT * percent;
        if (usedBytes() + pendingBytes <= ceiling) {
            return;
        }
        if (admits(HeapAfterCollection.lastBytes(), pendingBytes, ceiling)) {
            return;
        }
        throw new ScriptMemoryException(CEILING_MESSAGE);
    }

    static long usedBytes() {
        return RUNTIME.totalMemory() - RUNTIME.freeMemory();
    }

    static boolean admits(long liveBytes, long pendingBytes, long ceiling) {
        return liveBytes != HeapAfterCollection.UNKNOWN && liveBytes + pendingBytes <= ceiling;
    }
}
