package org.ccg.mpp.simplejs.builtins.net;

import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.host.ScriptSocketException;
import org.ccg.mpp.simplejs.values.JsValue;

final class NetErrors {
    static final String NOT_AVAILABLE = "net is not available here";
    static final String HOST_NOT_ALLOWED = "net: host not allowed";
    static final String TOO_MANY_SOCKETS = "net: too many sockets";
    static final String BYTE_BUDGET = "net: byte budget exceeded";
    static final String CLOSED = "net: connection closed";
    static final String READ_PENDING = "net: a read is already pending";
    static final String WRITE_PENDING = "net: a write is already pending";
    static final String TLS_NEEDS_IDLE = "net: startTls needs an idle plaintext socket";
    static final String BUFFER_DETACHED = "net: the read buffer was detached";
    private static final String PREFIX = "net: ";

    private NetErrors() {
    }

    static JsValue error(Intrinsics intrinsics, String message) {
        return intrinsics.makeError("Error", message);
    }

    static JsValue typeError(Intrinsics intrinsics, String message) {
        return intrinsics.makeError("TypeError", message);
    }

    static JsValue failure(Intrinsics intrinsics, String action, RuntimeException failure) {
        if (failure instanceof ScriptSocketException socketFailure) {
            return error(intrinsics, PREFIX + socketFailure.getMessage());
        }
        return error(intrinsics, PREFIX + action + " failed");
    }
}
