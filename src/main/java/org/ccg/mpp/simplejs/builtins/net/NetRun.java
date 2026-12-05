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

    boolean tryOpen() {
        if (openSockets >= limits.maxSockets()) {
            return false;
        }
        openSockets++;
        return true;
    }

    void socketClosed() {
        openSockets--;
    }

    long bytesLeft() {
        return Math.max(0, limits.maxBytes() - bytesReserved);
    }

    void reserve(long bytes) {
        bytesReserved += bytes;
    }

    void refund(long bytes) {
        bytesReserved -= bytes;
    }
}
