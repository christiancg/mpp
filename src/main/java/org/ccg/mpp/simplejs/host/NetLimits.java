package org.ccg.mpp.simplejs.host;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;

public record NetLimits(boolean enabled, List<String> allowlist, long connectTimeoutMillis, long readTimeoutMillis,
        int maxSockets, long maxBytes) {
    public static final long UNLIMITED_BYTES = -1;

    public NetLimits {
        allowlist = allowlist == null ? List.of() : List.copyOf(allowlist);
    }

    public static NetLimits fromConfiguration(Configuration configuration) {
        return new NetLimits(configuration.booleanValue(ConfigKey.SCRIPT_NET_ENABLED),
                entries(configuration.stringValue(ConfigKey.SCRIPT_NET_ALLOWLIST)),
                configuration.longValue(ConfigKey.SCRIPT_NET_CONNECT_TIMEOUT_MS),
                configuration.longValue(ConfigKey.SCRIPT_NET_READ_TIMEOUT_MS),
                configuration.intValue(ConfigKey.SCRIPT_NET_MAX_SOCKETS),
                configuration.sizeValue(ConfigKey.SCRIPT_NET_MAX_BYTES));
    }

    public static NetLimits forService(Configuration configuration) {
        final var base = fromConfiguration(configuration);
        return new NetLimits(base.enabled(), base.allowlist(), base.connectTimeoutMillis(), base.readTimeoutMillis(),
                configuration.intValue(ConfigKey.SERVICE_NET_MAX_SOCKETS), UNLIMITED_BYTES);
    }

    private static List<String> entries(String value) {
        final var entries = new ArrayList<String>();
        for (final var entry : (value == null ? "" : value).split(",")) {
            if (!entry.isBlank()) {
                entries.add(entry.trim());
            }
        }
        return entries;
    }
}
