package org.ccg.mpp.simplejs.builtins.web;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;

import java.util.ArrayList;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class AbortClasses {
    private static final double MAX_TIMEOUT = 0x7FFF_FFFF;

    record ControllerState(JsObject signal, AbortSignalState signalState) {
    }

    private AbortClasses() {
    }

    static NativeClass<AbortSignalState> signal(WebApis web, JsObject eventTargetPrototype) {
        return new NativeClass<>("AbortSignal", 0, AbortSignalState.class, eventTargetPrototype, web.getOps(), _ -> {
            throw new TypeErrorException("Illegal constructor: use new AbortController().signal");
        }).getter("aborted", state -> JsBoolean.of(state.isAborted())).getter("reason", AbortSignalState::getReason)
                .accessor("onabort", AbortSignalState::getOnabort, AbortSignalState::setOnabort)
                .method("throwIfAborted", 0, (state, _, _) -> {
                    if (state.isAborted()) {
                        throw new JsThrowException(state.getReason());
                    }
                    return JsUndefined.getInstance();
                }).staticMethod("abort", 0, (_, args) -> {
                    final var signal = web.newSignal();
                    abort(web, NativeClass.stateOf(signal, AbortSignalState.class), arg(args, 0));
                    return signal;
                }).staticMethod("timeout", (_, args) -> timeout(web, arg(args, 0)))
                .staticMethod("any", (_, args) -> any(web, arg(args, 0)));
    }

    static NativeClass<ControllerState> controller(WebApis web) {
        return new NativeClass<>("AbortController", 0, ControllerState.class, web.getIntrinsics().proto(Proto.OBJECT),
                web.getOps(), _ -> {
                    final var signal = web.newSignal();
                    return new ControllerState(signal, NativeClass.stateOf(signal, AbortSignalState.class));
                }).getter("signal", ControllerState::signal).method("abort", 0, (controller, _, args) -> {
                    abort(web, controller.signalState(), arg(args, 0));
                    return JsUndefined.getInstance();
                });
    }

    static void abort(WebApis web, AbortSignalState signal, JsValue reason) {
        if (signal.isAborted()) {
            return;
        }
        final var abortReason = reason instanceof JsUndefined
                ? web.domException("This operation was aborted", "AbortError")
                : reason;
        for (final var algorithm : signal.markAborted(abortReason)) {
            algorithm.run();
        }
        final var event = web.newAbortEvent();
        EventClasses.dispatch(web, signal, signal.getSelf(), event, NativeClass.stateOf(event, EventState.class),
                signal.getOnabort());
    }

    private static JsValue timeout(WebApis web, JsValue milliseconds) {
        final var delay = JsCoercion.toNumber(milliseconds, web.getOps());
        if (Double.isNaN(delay) || delay < 0 || delay > MAX_TIMEOUT) {
            throw new TypeErrorException("AbortSignal.timeout expects a delay from 0 to " + (long) MAX_TIMEOUT + " ms");
        }
        final var signal = web.newSignal();
        final var state = NativeClass.stateOf(signal, AbortSignalState.class);
        web.getEventLoop().setUnrefTimer(
                () -> abort(web, state, web.domException("The operation timed out.", "TimeoutError")), (long) delay);
        return signal;
    }

    private static JsValue any(WebApis web, JsValue signals) {
        if (!JsCoercion.isObject(signals)) {
            throw new TypeErrorException("AbortSignal.any expects an iterable of AbortSignals");
        }
        final var composite = web.newSignal();
        final var state = NativeClass.stateOf(composite, AbortSignalState.class);
        final var sources = new ArrayList<AbortSignalState>();
        for (final var value : web.getIterables().drain(signals)) {
            final var source = NativeClass.stateOf(value, AbortSignalState.class);
            if (source == null) {
                throw new TypeErrorException("AbortSignal.any expects an iterable of AbortSignals");
            }
            sources.add(source);
        }
        for (final var source : sources) {
            if (source.isAborted()) {
                abort(web, state, source.getReason());
                return composite;
            }
        }
        for (final var source : sources) {
            source.onAbort(() -> abort(web, state, source.getReason()));
        }
        return composite;
    }
}
