package org.ccg.mpp.simplejs.builtins.web;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsValue;

class EventTargetState implements Owned {
    static final class Listener {
        private final JsValue callback;
        private final boolean once;
        private boolean removed;

        Listener(JsValue callback, boolean once) {
            this.callback = callback;
            this.once = once;
        }

        JsValue getCallback() {
            return callback;
        }

        boolean isOnce() {
            return once;
        }

        boolean isRemoved() {
            return removed;
        }

        void markRemoved() {
            removed = true;
        }
    }

    private final Map<String, List<Listener>> listeners = new LinkedHashMap<>();
    private JsObject self;

    @Override
    public void attach(JsObject owner) {
        self = owner;
    }

    JsObject getSelf() {
        return self;
    }

    List<Listener> listenersOf(String type) {
        return listeners.computeIfAbsent(type, _ -> new ArrayList<>());
    }
}
