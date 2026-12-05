package org.ccg.mpp.simplejs.host;

public record SocketTarget(String host, int port, long connectTimeoutMillis, long readTimeoutMillis,
        boolean privateAllowed) {
}
