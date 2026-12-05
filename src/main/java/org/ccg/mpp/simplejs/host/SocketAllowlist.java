package org.ccg.mpp.simplejs.host;

import java.util.List;
import org.ccg.mpp.utils.HostPortPattern;

public final class SocketAllowlist {
    private SocketAllowlist() {
    }

    public static boolean allows(List<String> allowlist, String host, int port) {
        return anyEntry(allowlist, host, port, false);
    }

    public static boolean listsExactly(List<String> allowlist, String host, int port) {
        return anyEntry(allowlist, host, port, true);
    }

    public static boolean allowsEveryHost(List<String> allowlist) {
        for (final var entry : allowlist) {
            final var pattern = HostPortPattern.parse(entry);
            if (pattern != null && pattern.anyHost()) {
                return true;
            }
        }
        return false;
    }

    private static boolean anyEntry(List<String> allowlist, String host, int port, boolean exactHost) {
        if (allowlist == null || host == null || host.isBlank()) {
            return false;
        }
        for (final var entry : allowlist) {
            final var pattern = HostPortPattern.parse(entry);
            if (pattern != null && pattern.matchesPort(port) && hostMatches(pattern, host, exactHost)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hostMatches(HostPortPattern pattern, String host, boolean exactHost) {
        final var hosts = List.of(pattern.host());
        return exactHost ? HostAllowlist.listsExactly(hosts, host) : HostAllowlist.allows(hosts, host);
    }
}
