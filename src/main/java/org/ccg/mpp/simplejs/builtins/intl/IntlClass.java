package org.ccg.mpp.simplejs.builtins.intl;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.NewTargetSupport;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsSymbol;
import org.ccg.mpp.simplejs.values.JsValue;

final class IntlClass<S> {
    interface Method<S> {
        JsValue call(S state, List<JsValue> args);
    }

    interface Getter<S> {
        JsValue get(S state, JsObject self);
    }

    private static final JsObject.PropertyFlags FROZEN = new JsObject.PropertyFlags(false, false, false);

    private final String name;
    private final Class<S> stateType;
    private final InterpreterOps ops;
    private JsSymbol fallback;
    private final JsObject proto;
    private final JsNativeFunction constructor;

    IntlClass(String name, int length, boolean requiresNew, Class<S> stateType, JsObject objectProto,
            InterpreterOps ops, Function<List<JsValue>, S> construct) {
        this.name = name;
        this.stateType = stateType;
        this.ops = ops;
        this.proto = new JsObject();
        proto.setProto(objectProto);
        this.constructor = new JsNativeFunction(name, (thisArg, args, newTarget) -> {
            if (requiresNew) {
                NewTargetSupport.requireNewTargetOrSubclassInstance("Intl." + name, thisArg, newTarget);
            }
            final var created = instantiate(thisArg, args, newTarget, ops, construct);
            if (fallback != null && !NewTargetSupport.isConstructCall(newTarget) && thisArg instanceof JsObject self
                    && inherits(self)) {
                self.setSymbol(fallback, created);
                self.setSymbolFlags(fallback, FROZEN);
                return self;
            }
            return created;
        });
        constructor.setLength(length);
        constructor.setPrototype(proto);
        constructor.markConstructor();
        proto.defineValue("constructor", constructor);
        proto.setFlags("constructor", JsObject.PropertyFlags.HIDDEN);
        proto.setSymbol(JsSymbol.TO_STRING_TAG, new JsString("Intl." + name));
        proto.setSymbolFlags(JsSymbol.TO_STRING_TAG, JsObject.PropertyFlags.TAG);
    }

    private JsObject instantiate(JsValue thisArg, List<JsValue> args, JsValue newTarget, InterpreterOps ops,
            Function<List<JsValue>, S> construct) {
        if (thisArg instanceof JsObject subclassInstance && subclassInstance.getKlass() != null) {
            subclassInstance.setInternalSlot(construct.apply(args));
            return subclassInstance;
        }
        final var object = new JsObject();
        final var requested = NewTargetSupport.isConstructCall(newTarget) && newTarget != constructor
                ? ops.getMember(newTarget, new JsString("prototype"))
                : proto;
        object.setProto(requested instanceof JsObject chosen ? chosen : proto);
        object.setInternalSlot(construct.apply(args));
        return object;
    }

    IntlClass<S> legacyFallback(JsSymbol symbol) {
        this.fallback = symbol;
        return this;
    }

    private boolean inherits(JsValue value) {
        var current = ops.getPrototypeOf(value);
        while (current instanceof JsObject object) {
            if (object == proto) {
                return true;
            }
            current = ops.getPrototypeOf(object);
        }
        return false;
    }

    private S unwrapped(JsValue receiver, String member) {
        final var initialized = receiver instanceof JsObject object && stateType.isInstance(object.getInternalSlot());
        if (fallback != null && !initialized && JsCoercion.isObject(receiver) && inherits(receiver)) {
            return state(ops.getMember(receiver, fallback), member);
        }
        return state(receiver, member);
    }

    JsNativeFunction constructor() {
        return constructor;
    }

    S state(JsValue receiver, String member) {
        if (receiver instanceof JsObject object && stateType.isInstance(object.getInternalSlot())) {
            return stateType.cast(object.getInternalSlot());
        }
        throw new TypeErrorException(
                "Method Intl." + name + ".prototype." + member + " called on incompatible receiver");
    }

    IntlClass<S> method(String member, int length, Method<S> body) {
        final var function = new JsNativeFunction(member, (thisArg, args) -> body
                .call(unwrapsFor(member) ? unwrapped(thisArg, member) : state(thisArg, member), args));
        function.setLength(length);
        proto.defineValue(member, function);
        proto.setFlags(member, JsObject.PropertyFlags.HIDDEN);
        return this;
    }

    private static boolean unwrapsFor(String member) {
        return "resolvedOptions".equals(member);
    }

    IntlClass<S> getter(String member, Getter<S> getter) {
        final var get = new JsNativeFunction("get " + member,
                (thisArg, _) -> getter.get(unwrapped(thisArg, member), (JsObject) thisArg));
        get.setLength(0);
        proto.defineAccessor(member, get, null);
        proto.setFlags(member, JsObject.PropertyFlags.HIDDEN);
        return this;
    }

    IntlClass<S> supportedLocalesOf(BiFunction<JsValue, List<JsValue>, JsValue> body) {
        final var function = new JsNativeFunction("supportedLocalesOf", body);
        function.setLength(1);
        constructor.setProperty("supportedLocalesOf", function);
        return this;
    }

    static JsNativeFunction bound(String name, int length, BiFunction<JsValue, List<JsValue>, JsValue> body) {
        final var function = new JsNativeFunction(name, body);
        function.setLength(length);
        return function;
    }
}
