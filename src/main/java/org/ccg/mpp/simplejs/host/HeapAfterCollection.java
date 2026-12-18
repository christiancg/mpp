package org.ccg.mpp.simplejs.host;

import com.sun.management.GarbageCollectionNotificationInfo;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.lang.management.MemoryUsage;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import javax.management.Notification;
import javax.management.NotificationEmitter;
import javax.management.openmbean.CompositeData;

final class HeapAfterCollection {
    static final long UNKNOWN = -1L;
    private static final Set<String> COLLECTING_ACTIONS = Set.of("end of minor GC", "end of major GC",
            "end of GC cycle");
    private static final Set<String> HEAP_POOLS = ManagementFactory.getMemoryPoolMXBeans().stream()
            .filter(pool -> pool.getType() == MemoryType.HEAP).map(MemoryPoolMXBean::getName)
            .collect(Collectors.toUnmodifiableSet());
    private static final AtomicLong LAST = new AtomicLong(UNKNOWN);
    private static final AtomicBoolean LISTENING = new AtomicBoolean();

    private HeapAfterCollection() {
    }

    static void listen() {
        if (!LISTENING.compareAndSet(false, true)) {
            return;
        }
        for (final var collector : ManagementFactory.getGarbageCollectorMXBeans()) {
            if (collector instanceof NotificationEmitter emitter) {
                emitter.addNotificationListener((notification, _) -> record(notification),
                        HeapAfterCollection::isCollection, null);
            }
        }
    }

    static long lastBytes() {
        return LAST.get();
    }

    static boolean countsAsCollection(String action) {
        return COLLECTING_ACTIONS.contains(action);
    }

    static long heapBytes(Map<String, MemoryUsage> usageByPool) {
        var bytes = 0L;
        for (final var pool : usageByPool.entrySet()) {
            if (HEAP_POOLS.contains(pool.getKey())) {
                bytes += pool.getValue().getUsed();
            }
        }
        return bytes;
    }

    private static boolean isCollection(Notification notification) {
        return GarbageCollectionNotificationInfo.GARBAGE_COLLECTION_NOTIFICATION.equals(notification.getType());
    }

    private static void record(Notification notification) {
        final var info = GarbageCollectionNotificationInfo.from((CompositeData) notification.getUserData());
        if (countsAsCollection(info.getGcAction())) {
            LAST.set(heapBytes(info.getGcInfo().getMemoryUsageAfterGc()));
        }
    }
}
