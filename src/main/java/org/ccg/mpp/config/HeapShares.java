package org.ccg.mpp.config;

public final class HeapShares {
    public static final String AUTO = "auto";

    private HeapShares() {
    }

    public static boolean isAuto(String value) {
        return value != null && AUTO.equalsIgnoreCase(value.trim());
    }

    static long sizeOf(ConfigKey key, String value) {
        final var bytes = isAuto(value) ? shareOfHeap(autoFraction(key)) : SizeParser.parse(value);
        return key == ConfigKey.CACHE_MAX_BYTES ? Math.min(bytes, cacheMaxBytesCeiling()) : bytes;
    }

    public static boolean clampsCacheMaxBytes(String value) {
        return !isAuto(value) && SizeParser.parse(value) > cacheMaxBytesCeiling();
    }

    public static long cacheMaxBytesCeiling() {
        return shareOfHeap(Globals.CACHE_HEAP_CEILING);
    }

    private static double autoFraction(ConfigKey key) {
        return switch (key) {
            case CACHE_MAX_BYTES -> Globals.AUTO_CACHE_HEAP_FRACTION;
            case MAX_UNSENT_RESPONSE_BYTES -> Globals.AUTO_UNSENT_RESPONSE_HEAP_FRACTION;
            case AGGREGATE_MAX_RESULT_BYTES -> Globals.AUTO_AGGREGATE_RESULT_HEAP_FRACTION;
            case AGGREGATE_TOTAL_MAX_BYTES -> Globals.AUTO_AGGREGATE_TOTAL_HEAP_FRACTION;
            case TRANSACTION_TOTAL_MAX_BYTES -> Globals.AUTO_TRANSACTION_TOTAL_HEAP_FRACTION;
            case SERVICE_MAX_MEMORY_BYTES_PER_PROJECT -> Globals.AUTO_SERVICE_MEMORY_HEAP_FRACTION;
            default -> throw new IllegalArgumentException(key.key() + " has no auto value");
        };
    }

    private static long shareOfHeap(double fraction) {
        return (long) (Runtime.getRuntime().maxMemory() * fraction);
    }
}
