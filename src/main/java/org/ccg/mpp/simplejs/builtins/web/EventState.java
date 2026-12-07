package org.ccg.mpp.simplejs.builtins.web;

import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsValue;

final class EventState {
    private static final int AT_TARGET = 2;

    private final String type;
    private final boolean bubbles;
    private final boolean cancelable;
    private final boolean composed;
    private final JsValue detail;
    private final double timeStamp;
    private boolean defaultPrevented;
    private boolean immediatePropagationStopped;
    private boolean dispatching;
    private int phase;
    private JsValue target = JsNull.getInstance();
    private JsValue currentTarget = JsNull.getInstance();

    EventState(String type, boolean bubbles, boolean cancelable, boolean composed, JsValue detail, double timeStamp) {
        this.type = type;
        this.bubbles = bubbles;
        this.cancelable = cancelable;
        this.composed = composed;
        this.detail = detail;
        this.timeStamp = timeStamp;
    }

    String getType() {
        return type;
    }

    boolean isBubbles() {
        return bubbles;
    }

    boolean isCancelable() {
        return cancelable;
    }

    boolean isComposed() {
        return composed;
    }

    JsValue getDetail() {
        return detail;
    }

    double getTimeStamp() {
        return timeStamp;
    }

    boolean isDefaultPrevented() {
        return defaultPrevented;
    }

    void preventDefault() {
        defaultPrevented |= cancelable;
    }

    boolean isImmediatePropagationStopped() {
        return immediatePropagationStopped;
    }

    void stopImmediatePropagation() {
        immediatePropagationStopped = true;
    }

    boolean isDispatching() {
        return dispatching;
    }

    int getPhase() {
        return phase;
    }

    JsValue getTarget() {
        return target;
    }

    JsValue getCurrentTarget() {
        return currentTarget;
    }

    void beginDispatch(JsObject self) {
        dispatching = true;
        target = self;
        currentTarget = self;
        phase = AT_TARGET;
    }

    void endDispatch() {
        dispatching = false;
        currentTarget = JsNull.getInstance();
        phase = 0;
    }
}
