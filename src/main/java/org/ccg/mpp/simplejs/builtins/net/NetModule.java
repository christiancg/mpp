package org.ccg.mpp.simplejs.builtins.net;

import java.util.List;
import org.ccg.mpp.simplejs.host.HostModule;
import org.ccg.mpp.simplejs.host.HostModuleContext;
import org.ccg.mpp.simplejs.host.ScriptSocket;
import org.ccg.mpp.simplejs.host.ScriptSocketException;
import org.ccg.mpp.simplejs.host.SocketAccess;
import org.ccg.mpp.simplejs.host.SocketAllowlist;
import org.ccg.mpp.simplejs.host.SocketTarget;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class NetModule implements HostModule {
    public static final String SPECIFIER = "net";
    private static final JsObject.PropertyFlags HIDDEN = new JsObject.PropertyFlags(true, false, true);

    @Override
    public String specifier() {
        return SPECIFIER;
    }

    @Override
    public JsValue create(HostModuleContext context) {
        final var sockets = context.host().sockets();
        final var run = NetDoubles.runFor(context.host().netLimits());
        final var module = new JsObject();
        module.defineValue("connect",
                new JsNativeFunction("connect", (_, args) -> connect(context, sockets, run, args)));
        module.setFlags("connect", HIDDEN);
        return module;
    }

    private static JsValue connect(HostModuleContext context, SocketAccess sockets, NetRun run, List<JsValue> args) {
        final var promise = new JsPromise(context.eventLoop());
        final var intrinsics = context.intrinsics();
        final var handler = context.resources().doubles().netHandler();
        if (handler == null && (sockets == null || !run.limits().enabled())) {
            promise.reject(NetErrors.error(intrinsics, NetErrors.NOT_AVAILABLE));
            return promise;
        }
        final NetOptions options;
        try {
            options = NetOptions.connectOptions(args.isEmpty() ? JsUndefined.getInstance() : args.getFirst(),
                    context.ops());
        } catch (NetOptions.InvalidOption invalid) {
            promise.reject(NetErrors.typeError(intrinsics, invalid.getMessage()));
            return promise;
        }
        if (handler != null) {
            NetDoubles.connect(context, run, handler, options, promise);
            return promise;
        }
        final var limits = run.limits();
        if (!SocketAllowlist.allows(limits.allowlist(), options.host(), options.port())) {
            promise.reject(NetErrors.error(intrinsics, NetErrors.HOST_NOT_ALLOWED));
            return promise;
        }
        if (run.refusesNewSocket()) {
            promise.reject(NetErrors.error(intrinsics, NetErrors.TOO_MANY_SOCKETS));
            return promise;
        }
        final var target = new SocketTarget(options.host(), options.port(), limits.connectTimeoutMillis(),
                limits.readTimeoutMillis(),
                SocketAllowlist.listsExactly(limits.allowlist(), options.host(), options.port()));
        NetJobs.submit(context.eventLoop(), () -> open(context, sockets, target, options), (socket, failure) -> {
            if (failure != null) {
                run.socketClosed();
                promise.reject(NetErrors.failure(intrinsics, "connect", failure));
                return;
            }
            promise.resolve(NetSocketObject.create(context, run, socket, options));
        });
        return promise;
    }

    private static ScriptSocket open(HostModuleContext context, SocketAccess sockets, SocketTarget target,
            NetOptions options) {
        final var socket = sockets.connect(target);
        try {
            if (options.tls()) {
                socket.startTls(options.tlsSettings());
            }
        } catch (RuntimeException failure) {
            socket.close();
            throw failure;
        }
        if (!context.resources().register(socket)) {
            socket.close();
            throw new ScriptSocketException(ScriptSocketException.Kind.CLOSED, "connection closed");
        }
        return socket;
    }
}
