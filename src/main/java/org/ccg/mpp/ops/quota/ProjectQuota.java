package org.ccg.mpp.ops.quota;

import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.ccg.mpp.config.ConfigKey;

public enum ProjectQuota {
    // @formatter:off
    COLLECTIONS("collections", ConfigKey.MAX_COLLECTIONS_PER_PROJECT, false),
    PROCEDURES("procedures", ConfigKey.MAX_PROCEDURES_PER_PROJECT, false),
    SCHEDULES("schedules", ConfigKey.MAX_SCHEDULES_PER_PROJECT, false),
    ENTRYPOINTS("entrypoints", ConfigKey.MAX_ENTRYPOINTS_PER_PROJECT, false),
    MIDDLEWARES("middlewares", ConfigKey.MAX_MIDDLEWARES_PER_PROJECT, false),
    STATIC_MOUNTS("staticMounts", ConfigKey.MAX_STATIC_MOUNTS_PER_PROJECT, false),
    RESOURCES("resources", ConfigKey.MAX_RESOURCES_PER_PROJECT, false),
    CONCURRENT_SCRIPTS("concurrentScripts", ConfigKey.MAX_CONCURRENT_SCRIPTS_PER_PROJECT, true),
    LIVE_STREAMS("liveStreams", ConfigKey.LIVE_MAX_STREAMS_PER_PROJECT, true),
    DATA_BYTES("dataBytes", ConfigKey.DATA_MAX_BYTES_PER_PROJECT, true),
    FILE_BYTES("fileBytes", ConfigKey.FILES_MAX_BYTES_PER_PROJECT, true),
    FILE_ENTRIES("fileEntries", ConfigKey.FILES_MAX_ENTRIES_PER_PROJECT, false),
    SERVICES("services", ConfigKey.MAX_SERVICES_PER_PROJECT, false),
    SERVICE_MEMORY_BYTES("serviceMemoryBytes", ConfigKey.SERVICE_MAX_MEMORY_BYTES_PER_PROJECT, false),
    SERVICE_INSTRUCTIONS_PER_SECOND("serviceInstructionsPerSecond",
            ConfigKey.SERVICE_MAX_INSTRUCTIONS_PER_SECOND_PER_PROJECT, false);
    // @formatter:on

    private static final Map<String, ProjectQuota> BY_WIRE_NAME = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(ProjectQuota::wireName, Function.identity()));

    private final String wireName;
    private final ConfigKey defaultKey;
    private final boolean zeroIsUnlimited;

    ProjectQuota(String wireName, ConfigKey defaultKey, boolean zeroIsUnlimited) {
        this.wireName = wireName;
        this.defaultKey = defaultKey;
        this.zeroIsUnlimited = zeroIsUnlimited;
    }

    public static ProjectQuota byWireName(String wireName) {
        return BY_WIRE_NAME.get(wireName);
    }

    public String wireName() {
        return wireName;
    }

    public ConfigKey defaultKey() {
        return defaultKey;
    }

    public boolean isUnlimited(long limit) {
        return zeroIsUnlimited && limit == 0L;
    }

    public boolean withinDefault(long value, long defaultValue) {
        if (isUnlimited(defaultValue)) {
            return true;
        }
        return !isUnlimited(value) && value <= defaultValue;
    }

    public String invalidValue(long value) {
        return defaultKey.validate(Long.toString(value));
    }
}
