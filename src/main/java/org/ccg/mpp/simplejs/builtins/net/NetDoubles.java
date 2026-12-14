package org.ccg.mpp.simplejs.builtins.net;

import java.util.List;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.host.HostModuleContext;
import org.ccg.mpp.simplejs.host.NetLimits;
import org.ccg.mpp.simplejs.host.PipedScriptSocket;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class NetDoubles {
    private static final NetLimits UNBOUNDED = new NetLimits(true, List.of(), 0, 0, Integer.MAX_VALUE, Long.MAX_VALUE);

    private NetDoubles() {
    }

    static NetRun runFor(NetLimits limits) {
        return new NetRun(limits == null ? UNBOUNDED : limits);
    }

    static void connect(HostModuleContext context, NetRun run, JsValue handler, NetOptions options, JsPromise promise) {
        final var intrinsics = context.intrinsics();
        if (run.refusesNewSocket()) {
            promise.reject(NetErrors.error(intrinsics, NetErrors.TOO_MANY_SOCKETS));
            return;
        }
        final var pair = PipedScriptSocket.open(run.limits().readTimeoutMillis());
        if (!context.resources().register(pair.client()) || !context.resources().register(pair.peer())) {
            discard(context, run, pair);
            promise.reject(NetErrors.error(intrinsics, NetErrors.CLOSED));
            return;
        }
        if (options.tls()) {
            pair.startTls(options.tlsSettings());
        }
        final var peer = NetSocketObject.create(context, runFor(null), pair.peer(), options);
        final JsValue answer;
        try {
            answer = context.ops().call(handler, JsUndefined.getInstance(), List.of(peer, target(options, intrinsics)));
        } catch (JsThrowException thrown) {
            discard(context, run, pair);
            promise.reject(thrown.getValue());
            return;
        }
        if (answer instanceof JsBoolean refused && !refused.getValue()) {
            discard(context, run, pair);
            promise.reject(
                    NetErrors.error(intrinsics, "net: no double answered " + options.host() + ":" + options.port()));
            return;
        }
        promise.resolve(NetSocketObject.create(context, run, pair.client(), options));
    }

    private static JsObject target(NetOptions options, Intrinsics intrinsics) {
        final var target = new JsObject();
        target.setProto(intrinsics.proto(Proto.OBJECT));
        target.set("host", new JsString(options.host()));
        target.set("port", new JsNumber(options.port()));
        target.set("tls", JsBoolean.of(options.tls()));
        return target;
    }

    private static void discard(HostModuleContext context, NetRun run, PipedScriptSocket.Pair pair) {
        pair.close();
        context.resources().release(pair.client());
        context.resources().release(pair.peer());
        run.socketClosed();
    }
}
