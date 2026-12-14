package org.ccg.mpp.simplejs.builtins.net;

import org.ccg.mpp.simplejs.host.NetLimits;

final class NetRun {
    private final NetLimits limits;
    private int openSockets;
    private long bytesReserved;

    NetRun(NetLimits limits) {
        this.limits = limits;
    }

    NetLimits limits() {
        return limits;
    }

    boolean refusesNewSocket() {
        if (openSockets >= limits.maxSockets()) {
            return true;
        }
        openSockets++;
        return false;
    }

    void socketClosed() {
        openSockets--;
    }

    long bytesLeft() {
        return limits.maxBytes() < 0 ? Long.MAX_VALUE : Math.max(0, limits.maxBytes() - bytesReserved);
    }

    void reserve(long bytes) {
        if (limits.maxBytes() >= 0) {
            bytesReserved += bytes;
        }
    }

    void refund(long bytes) {
        if (limits.maxBytes() >= 0) {
            bytesReserved -= bytes;
        }
    }
}
