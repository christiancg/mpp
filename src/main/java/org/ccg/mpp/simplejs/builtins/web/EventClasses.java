package org.ccg.mpp.simplejs.builtins.web;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;
import static org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils.isCallable;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class EventClasses {
    private EventClasses() {
    }

    static NativeClass<EventTargetState> eventTarget(WebApis web) {
        return new NativeClass<>("EventTarget", 0, EventTargetState.class, web.getIntrinsics().proto(Proto.OBJECT),
                web.getOps(), _ -> new EventTargetState()).method("addEventListener", 2, (target, _, args) -> {
                    add(web, target, args);
                    return JsUndefined.getInstance();
                }).method("removeEventListener", 2, (target, _, args) -> {
                    final var type = JsCoercion.toStr(arg(args, 0), web.getOps());
                    target.listenersOf(type).removeIf(listener -> {
                        final var same = listener.getCallback() == arg(args, 1);
                        if (same) {
                            listener.markRemoved();
                        }
                        return same;
                    });
                    return JsUndefined.getInstance();
                }).method("dispatchEvent", 1, (target, self, args) -> {
                    final var event = NativeClass.stateOf(arg(args, 0), EventState.class);
                    if (event == null) {
                        throw new TypeErrorException("EventTarget.dispatchEvent expects an Event");
                    }
                    return JsBoolean.of(dispatch(web, target, self, arg(args, 0), event, JsNull.getInstance()));
                });
    }

    private static void add(WebApis web, EventTargetState target, List<JsValue> args) {
        final var type = JsCoercion.toStr(arg(args, 0), web.getOps());
        final var callback = arg(args, 1);
        if (callback instanceof JsUndefined || callback instanceof JsNull) {
            return;
        }
        if (!JsCoercion.isObject(callback)) {
            throw new TypeErrorException("The provided listener is not a function or an object.");
        }
        final var options = arg(args, 2);
        final var once = options instanceof JsObject object
                && JsCoercion.toBoolean(web.getOps().getMember(object, new JsString("once")));
        final var signal = options instanceof JsObject object
                ? NativeClass.stateOf(web.getOps().getMember(object, new JsString("signal")), AbortSignalState.class)
                : null;
        if (signal != null && signal.isAborted()) {
            return;
        }
        final var listeners = target.listenersOf(type);
        if (listeners.stream().anyMatch(listener -> listener.getCallback() == callback)) {
            return;
        }
        final var listener = new EventTargetState.Listener(callback, once);
        listeners.add(listener);
        if (signal != null) {
            signal.onAbort(() -> {
                listener.markRemoved();
                listeners.remove(listener);
            });
        }
    }

    static boolean dispatch(WebApis web, EventTargetState target, JsObject self, JsValue eventObject, EventState event,
            JsValue handler) {
        if (event.isDispatching()) {
            throw new JsThrowException(web.domException("The event is already being dispatched.", "InvalidStateError"));
        }
        event.beginDispatch(self);
        JsThrowException first = null;
        try {
            if (isCallable(handler)) {
                first = call(web, handler, self, eventObject, null);
            }
            for (final var listener : new ArrayList<>(target.listenersOf(event.getType()))) {
                if (event.isImmediatePropagationStopped()) {
                    break;
                }
                if (listener.isRemoved()) {
                    continue;
                }
                if (listener.isOnce()) {
                    listener.markRemoved();
                    target.listenersOf(event.getType()).remove(listener);
                }
                first = invoke(web, listener.getCallback(), self, eventObject, first);
            }
        } finally {
            event.endDispatch();
        }
        if (first != null) {
            throw first;
        }
        return !event.isDefaultPrevented();
    }

    private static JsThrowException invoke(WebApis web, JsValue callback, JsObject self, JsValue event,
            JsThrowException first) {
        if (isCallable(callback)) {
            return call(web, callback, self, event, first);
        }
        final var handleEvent = web.getOps().getMember(callback, new JsString("handleEvent"));
        return isCallable(handleEvent) ? call(web, handleEvent, callback, event, first) : first;
    }

    private static JsThrowException call(WebApis web, JsValue function, JsValue thisArg, JsValue event,
            JsThrowException first) {
        try {
            web.getInvoker().call(function, thisArg, List.of(event));
            return first;
        } catch (JsThrowException thrown) {
            return first == null ? thrown : first;
        }
    }

    static NativeClass<EventState> event(WebApis web) {
        final var event = new NativeClass<>("Event", 1, EventState.class, web.getIntrinsics().proto(Proto.OBJECT),
                web.getOps(), args -> newEvent(web, args, false));
        installEventMembers(event);
        event.constant("NONE", 0).constant("CAPTURING_PHASE", 1).constant("AT_TARGET", 2).constant("BUBBLING_PHASE", 3);
        return event;
    }

    static NativeClass<EventState> customEvent(WebApis web, JsObject eventPrototype) {
        return new NativeClass<>("CustomEvent", 1, EventState.class, eventPrototype, web.getOps(),
                args -> newEvent(web, args, true)).getter("detail", EventState::getDetail);
    }

    private static EventState newEvent(WebApis web, List<JsValue> args, boolean custom) {
        if (args.isEmpty()) {
            throw new TypeErrorException("Event expects a type");
        }
        final var init = arg(args, 1);
        return new EventState(JsCoercion.toStr(arg(args, 0), web.getOps()), flag(web, init, "bubbles"),
                flag(web, init, "cancelable"), flag(web, init, "composed"),
                custom && init instanceof JsObject object
                        ? web.getOps().getMember(object, new JsString("detail"))
                        : JsNull.getInstance(),
                System.currentTimeMillis());
    }

    private static boolean flag(WebApis web, JsValue init, String name) {
        return init instanceof JsObject object
                && JsCoercion.toBoolean(web.getOps().getMember(object, new JsString(name)));
    }

    private static void installEventMembers(NativeClass<EventState> event) {
        event.getter("type", state -> new JsString(state.getType())).getter("target", EventState::getTarget)
                .getter("currentTarget", EventState::getCurrentTarget)
                .getter("eventPhase", state -> new JsNumber(state.getPhase()))
                .getter("bubbles", state -> JsBoolean.of(state.isBubbles()))
                .getter("cancelable", state -> JsBoolean.of(state.isCancelable()))
                .getter("composed", state -> JsBoolean.of(state.isComposed()))
                .getter("defaultPrevented", state -> JsBoolean.of(state.isDefaultPrevented()))
                .getter("timeStamp", state -> new JsNumber(state.getTimeStamp()))
                .getter("isTrusted", _ -> JsBoolean.FALSE).getter("srcElement", EventState::getTarget)
                .accessor("cancelBubble", _ -> JsBoolean.FALSE, (_, _) -> {
                }).accessor("returnValue", state -> JsBoolean.of(!state.isDefaultPrevented()), (state, value) -> {
                    if (!JsCoercion.toBoolean(value)) {
                        state.preventDefault();
                    }
                }).method("preventDefault", 0, (state, _, _) -> {
                    state.preventDefault();
                    return JsUndefined.getInstance();
                }).method("stopPropagation", 0, (_, _, _) -> JsUndefined.getInstance())
                .method("stopImmediatePropagation", 0, (state, _, _) -> {
                    state.stopImmediatePropagation();
                    return JsUndefined.getInstance();
                }).method("composedPath", 0,
                        (state, _, _) -> state.isDispatching()
                                ? new JsArray(new ArrayList<>(List.of(state.getTarget())))
                                : new JsArray());
    }
}
