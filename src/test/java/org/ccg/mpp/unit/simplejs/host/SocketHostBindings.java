package org.ccg.mpp.unit.simplejs.host;

import java.util.List;
import java.util.function.Consumer;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.simplejs.host.HostBindings;
import org.ccg.mpp.simplejs.host.JdkSocketAccess;
import org.ccg.mpp.simplejs.host.NetLimits;
import org.ccg.mpp.simplejs.host.ProjectAccess;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.SocketAccess;

public record SocketHostBindings(JsonObject args, ProjectAccess project, Consumer<String> console,
        ResourceLimits limits, SocketAccess sockets) implements HostBindings {
    public static final long WALL_CLOCK_MILLIS = 5000;

    public static NetLimits loopbackLimits(int maxSockets, long maxBytes, long readTimeoutMillis) {
        return new NetLimits(true, List.of("127.0.0.1:*"), 2000, readTimeoutMillis, maxSockets, maxBytes);
    }

    public static SocketHostBindings of(JsonObject args, NetLimits netLimits, long wallClockMillis) {
        return new SocketHostBindings(args, null, null, new ResourceLimits(-1, wallClockMillis, -1, false),
                netLimits == null ? null : new JdkSocketAccess(netLimits));
    }

    public static SocketHostBindings of(JsonObject args, NetLimits netLimits) {
        return of(args, netLimits, WALL_CLOCK_MILLIS);
    }
}
