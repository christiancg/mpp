package org.ccg.mpp.simplejs.builtins.promise;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;
import static org.ccg.mpp.simplejs.builtins.PromiseBuiltins.Capability;
import static org.ccg.mpp.simplejs.builtins.PromiseBuiltins.Ctx;
import static org.ccg.mpp.simplejs.builtins.PromiseBuiltins.call;
import static org.ccg.mpp.simplejs.builtins.PromiseBuiltins.invoke;
import static org.ccg.mpp.simplejs.builtins.promise.PromiseCombinators.outcome;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsSymbol;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class CombineState {
    private final Ctx ctx;
    private final Capability capability;
    private final Variant variant;
    private final List<JsValue> values = new ArrayList<>();
    private final List<JsValue> keys = new ArrayList<>();
    private final int[] remaining = new int[]{1};
    private final boolean keyed;
    private int index;

    CombineState(Ctx ctx, Capability capability, Variant variant, boolean keyed) {
        this.ctx = ctx;
        this.capability = capability;
        this.variant = variant;
        this.keyed = keyed;
    }

    public void addSlot(JsValue key) {
        values.add(JsUndefined.getInstance());
        if (key != null) {
            keys.add(key);
        }
    }

    public void subscribe(JsValue nextPromise) {
        final var slot = index++;
        remaining[0]++;
        final var handlers = handlersFor(slot);
        invoke(ctx, nextPromise, handlers);
    }

    public List<JsValue> handlersFor(int slot) {
        final var alreadyCalled = new boolean[]{false};
        return switch (variant) {
            case ALL -> List.of(elementFunction(alreadyCalled, slot, value -> value), capability.reject());
            case ALL_SETTLED ->
                List.of(elementFunction(alreadyCalled, slot, value -> outcome(ctx, "fulfilled", "value", value)),
                        elementFunction(alreadyCalled, slot, reason -> outcome(ctx, "rejected", "reason", reason)));
            case ANY -> List.of(capability.resolve(), elementFunction(alreadyCalled, slot, reason -> reason));
        };
    }

    public JsNativeFunction elementFunction(boolean[] alreadyCalled, int slot, UnaryOperator<JsValue> mapper) {
        final var fn = new JsNativeFunction("", (_, args) -> {
            if (alreadyCalled[0]) {
                return JsUndefined.getInstance();
            }
            alreadyCalled[0] = true;
            values.set(slot, mapper.apply(arg(args, 0)));
            remaining[0]--;
            if (remaining[0] == 0) {
                settle();
            }
            return JsUndefined.getInstance();
        });
        fn.setLength(1);
        return fn;
    }

    public void finish() {
        remaining[0]--;
        if (remaining[0] == 0) {
            settle();
        }
    }

    public void settle() {
        if (variant == Variant.ANY) {
            final var aggregate = ctx.intrinsics().makeError("AggregateError", "All promises were rejected");
            aggregate.set("errors", new JsArray(new ArrayList<>(values)));
            call(ctx, capability.reject(), aggregate);
            return;
        }
        call(ctx, capability.resolve(), keyed ? keyedResult() : new JsArray(new ArrayList<>(values)));
    }

    public JsValue keyedResult() {
        final var result = new JsObject();
        result.setProto(null);
        for (var i = 0; i < keys.size(); i++) {
            final var key = keys.get(i);
            if (key instanceof JsSymbol symbol) {
                result.setSymbol(symbol, values.get(i));
            } else {
                result.set(JsCoercion.toStr(key, ctx.ops()), values.get(i));
            }
        }
        return result;
    }
}
