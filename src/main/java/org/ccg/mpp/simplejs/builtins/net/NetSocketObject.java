package org.ccg.mpp.simplejs.builtins.net;

import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.List;
import java.util.function.BiFunction;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.host.HostModuleContext;
import org.ccg.mpp.simplejs.host.ScriptSocket;
import org.ccg.mpp.simplejs.host.TlsSettings;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsSymbol;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class NetSocketObject {
    private static final JsObject.PropertyFlags HIDDEN = new JsObject.PropertyFlags(true, false, true);

    private final HostModuleContext context;
    private final NetRun run;
    private final ScriptSocket socket;
    private final EnumSet<Pending> pending = EnumSet.noneOf(Pending.class);
    private boolean closed;

    private enum Pending {
        READ, WRITE, TLS
    }

    private NetSocketObject(HostModuleContext context, NetRun run, ScriptSocket socket) {
        this.context = context;
        this.run = run;
        this.socket = socket;
    }

    static JsObject create(HostModuleContext context, NetRun run, ScriptSocket socket, NetOptions options) {
        final var state = new NetSocketObject(context, run, socket);
        final var object = new JsObject();
        object.defineAccessor("host", getter("host", new JsString(options.host())), null);
        object.defineAccessor("port", getter("port", new JsNumber(options.port())), null);
        object.defineAccessor("tls", new JsNativeFunction("get tls", (_, _) -> JsBoolean.of(socket.tls())), null);
        method(object, "read", (_, args) -> state.read(args));
        method(object, "write", (_, args) -> state.write(args));
        method(object, "startTls", (_, args) -> state.startTls(args));
        final var close = new JsNativeFunction("close", (_, _) -> state.close());
        method(object, "close", close);
        object.setSymbol(JsSymbol.DISPOSE, close);
        object.setSymbolFlags(JsSymbol.DISPOSE, HIDDEN);
        return object;
    }

    private static JsNativeFunction getter(String name, JsValue value) {
        return new JsNativeFunction("get " + name, (_, _) -> value);
    }

    private static void method(JsObject object, String name,
            BiFunction<JsValue, List<JsValue>, JsValue> implementation) {
        method(object, name, new JsNativeFunction(name, implementation));
    }

    private static void method(JsObject object, String name, JsNativeFunction function) {
        object.defineValue(name, function);
        object.setFlags(name, HIDDEN);
    }

    private JsValue read(List<JsValue> args) {
        final var promise = new JsPromise(context.eventLoop());
        final var refusal = readRefusal(args);
        if (refusal != null) {
            promise.reject(refusal);
            return promise;
        }
        final var target = (JsTypedArray) args.getFirst();
        if (target.byteLength() == 0) {
            promise.resolve(new JsNumber(0));
            return promise;
        }
        final var length = (int) Math.min(target.byteLength(), run.bytesLeft());
        run.reserve(length);
        pending.add(Pending.READ);
        NetJobs.submit(context.eventLoop(), () -> {
            final var bytes = new byte[length];
            return new Received(bytes, socket.read(bytes, length));
        }, (received, failure) -> {
            pending.remove(Pending.READ);
            run.refund(length - (received == null ? 0 : Math.max(0, received.count())));
            settleRead(promise, target, received, failure);
        });
        return promise;
    }

    private JsValue readRefusal(List<JsValue> args) {
        if (args.isEmpty() || !(args.getFirst() instanceof JsTypedArray)) {
            return NetErrors.typeError(intrinsics(), "net: read expects a Buffer or Uint8Array");
        }
        if (closed) {
            return NetErrors.error(intrinsics(), NetErrors.CLOSED);
        }
        if (pending.contains(Pending.READ)) {
            return NetErrors.error(intrinsics(), NetErrors.READ_PENDING);
        }
        if (pending.contains(Pending.TLS)) {
            return NetErrors.error(intrinsics(), NetErrors.TLS_NEEDS_IDLE);
        }
        if (run.bytesLeft() <= 0) {
            return NetErrors.error(intrinsics(), NetErrors.BYTE_BUDGET);
        }
        return null;
    }

    private void settleRead(JsPromise promise, JsTypedArray target, Received received, RuntimeException failure) {
        if (failure != null) {
            promise.reject(failureOf("read", failure));
            return;
        }
        if (received.count() < 0) {
            promise.resolve(JsNull.getInstance());
            return;
        }
        if (target.getBuffer().isDetached() || target.isOutOfBounds()) {
            promise.reject(NetErrors.error(intrinsics(), NetErrors.BUFFER_DETACHED));
            return;
        }
        final var copied = Math.min(received.count(), target.byteLength());
        System.arraycopy(received.bytes(), 0, target.getBuffer().getBytes(), target.byteOffset(), copied);
        InterpreterOps.paceWork(context.ops(), copied);
        promise.resolve(new JsNumber(copied));
    }

    private JsValue write(List<JsValue> args) {
        final var promise = new JsPromise(context.eventLoop());
        final var data = args.isEmpty() ? JsUndefined.getInstance() : args.getFirst();
        if (!(data instanceof JsTypedArray) && !(data instanceof JsString)) {
            promise.reject(NetErrors.typeError(intrinsics(), "net: write expects a Buffer, Uint8Array or string"));
            return promise;
        }
        final var refusal = closed
                ? NetErrors.CLOSED
                : pending.contains(Pending.WRITE)
                        ? NetErrors.WRITE_PENDING
                        : pending.contains(Pending.TLS) ? NetErrors.TLS_NEEDS_IDLE : null;
        if (refusal != null) {
            promise.reject(NetErrors.error(intrinsics(), refusal));
            return promise;
        }
        final var bytes = bytesOf(data);
        if (bytes.length > run.bytesLeft()) {
            promise.reject(NetErrors.error(intrinsics(), NetErrors.BYTE_BUDGET));
            return promise;
        }
        run.reserve(bytes.length);
        InterpreterOps.paceWork(context.ops(), bytes.length);
        pending.add(Pending.WRITE);
        NetJobs.submit(context.eventLoop(), () -> {
            socket.write(bytes);
            return bytes.length;
        }, (written, failure) -> {
            pending.remove(Pending.WRITE);
            if (failure != null) {
                promise.reject(failureOf("write", failure));
                return;
            }
            promise.resolve(new JsNumber(written));
        });
        return promise;
    }

    private JsValue startTls(List<JsValue> args) {
        final var promise = new JsPromise(context.eventLoop());
        if (closed) {
            promise.reject(NetErrors.error(intrinsics(), NetErrors.CLOSED));
            return promise;
        }
        if (!pending.isEmpty() || socket.tls()) {
            promise.reject(NetErrors.error(intrinsics(), NetErrors.TLS_NEEDS_IDLE));
            return promise;
        }
        final TlsSettings settings;
        try {
            settings = NetOptions.tlsSettings(args.isEmpty() ? JsUndefined.getInstance() : args.getFirst(),
                    context.ops());
        } catch (NetOptions.InvalidOption invalid) {
            promise.reject(NetErrors.typeError(intrinsics(), invalid.getMessage()));
            return promise;
        }
        pending.add(Pending.TLS);
        NetJobs.submit(context.eventLoop(), () -> {
            socket.startTls(settings);
            return Boolean.TRUE;
        }, (ignored, failure) -> {
            pending.remove(Pending.TLS);
            if (failure != null) {
                promise.reject(failureOf("tls handshake", failure));
                return;
            }
            promise.resolve(JsUndefined.getInstance());
        });
        return promise;
    }

    private JsValue close() {
        if (!closed) {
            closed = true;
            socket.close();
            context.resources().release(socket);
            run.socketClosed();
        }
        return JsUndefined.getInstance();
    }

    private JsValue failureOf(String action, RuntimeException failure) {
        final var wasClosed = closed;
        close();
        return wasClosed
                ? NetErrors.error(intrinsics(), NetErrors.CLOSED)
                : NetErrors.failure(intrinsics(), action, failure);
    }

    private byte[] bytesOf(JsValue data) {
        if (data instanceof JsTypedArray typed) {
            final var bytes = new byte[typed.byteLength()];
            System.arraycopy(typed.getBuffer().getBytes(), typed.byteOffset(), bytes, 0, bytes.length);
            return bytes;
        }
        return JsCoercion.toStr(data, context.ops()).getBytes(StandardCharsets.UTF_8);
    }

    private Intrinsics intrinsics() {
        return context.intrinsics();
    }

    private record Received(byte[] bytes, int count) {
    }
}
