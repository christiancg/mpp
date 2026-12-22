package io.github.christiancg.mpp.client.quotas;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

public enum Quota {
    // @formatter:off
    COLLECTIONS("collections"),
    PROCEDURES("procedures"),
    SCHEDULES("schedules"),
    ENTRYPOINTS("entrypoints"),
    MIDDLEWARES("middlewares"),
    STATIC_MOUNTS("staticMounts"),
    RESOURCES("resources"),
    CONCURRENT_SCRIPTS("concurrentScripts"),
    LIVE_STREAMS("liveStreams"),
    DATA_BYTES("dataBytes"),
    FILE_BYTES("fileBytes"),
    FILE_ENTRIES("fileEntries"),
    SERVICES("services"),
    SERVICE_MEMORY_BYTES("serviceMemoryBytes"),
    SERVICE_INSTRUCTIONS_PER_SECOND("serviceInstructionsPerSecond");
    // @formatter:on

    private static final Map<String, Quota> BY_WIRE_NAME = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(Quota::wireName, Function.identity()));

    private final String wireName;

    Quota(String wireName) {
        this.wireName = wireName;
    }

    public String wireName() {
        return wireName;
    }

    public static Optional<Quota> fromWireName(String wireName) {
        return Optional.ofNullable(wireName == null ? null : BY_WIRE_NAME.get(wireName));
    }
}
