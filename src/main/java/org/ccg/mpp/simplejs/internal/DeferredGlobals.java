package org.ccg.mpp.simplejs.internal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.ccg.mpp.simplejs.values.JsValue;

public final class DeferredGlobals {
    static final String ANCHOR = "undefined";

    private final Names names;
    private final Function<String, JsValue> resolver;
    private boolean[] claimed;
    private boolean[] released;

    public record Names(List<String> list, Map<String, Integer> index) {
        public static Names of(List<String> names) {
            final var index = new HashMap<String, Integer>();
            for (var i = 0; i < names.size(); i++) {
                index.put(names.get(i), i);
            }
            return new Names(List.copyOf(names), Map.copyOf(index));
        }
    }

    public DeferredGlobals(Names names, Function<String, JsValue> resolver) {
        this.names = names;
        this.resolver = resolver;
    }

    boolean claim(String name) {
        final var at = names.index().get(name);
        if (at == null) {
            return false;
        }
        if (claimed == null) {
            claimed = new boolean[names.list().size()];
        }
        if (claimed[at]) {
            return false;
        }
        claimed[at] = true;
        return true;
    }

    void release(String name) {
        final var at = names.index().get(name);
        if (at == null) {
            return;
        }
        if (released == null) {
            released = new boolean[names.list().size()];
        }
        released[at] = true;
    }

    boolean holdsSlot(String name) {
        final var at = names.index().get(name);
        return at != null && (released == null || !released[at]);
    }

    boolean isClaimed(String name) {
        final var at = names.index().get(name);
        return at != null && claimed != null && claimed[at];
    }

    List<String> slots() {
        final var held = new ArrayList<String>(names.list().size());
        for (final var name : names.list()) {
            if (holdsSlot(name)) {
                held.add(name);
            }
        }
        return held;
    }

    JsValue resolve(String name) {
        return resolver.apply(name);
    }
}
