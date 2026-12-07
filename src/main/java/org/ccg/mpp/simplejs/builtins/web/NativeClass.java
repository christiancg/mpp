package org.ccg.mpp.simplejs.builtins.web;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.ccg.mpp.simplejs.builtins.InterpreterOps;
import org.ccg.mpp.simplejs.builtins.NewTargetSupport;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsSymbol;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class NativeClass<S> {
    private static final JsObject.PropertyFlags MEMBER = new JsObject.PropertyFlags(true, true, true);
    private static final JsObject.PropertyFlags CONSTANT = new JsObject.PropertyFlags(false, true, false);

    interface Method<S> {
        JsValue call(S state, JsObject self, List<JsValue> args);
    }

    interface Getter<S> {
        JsValue get(S state);
    }

    interface Setter<S> {
        void set(S state, JsValue value);
    }

    private final String name;
    private final Class<S> stateType;
    private final InterpreterOps ops;
    private final JsObject proto;
    private final JsNativeFunction constructor;

    NativeClass(String name, int length, Class<S> stateType, JsObject parentProto, InterpreterOps ops,
            Function<List<JsValue>, S> construct) {
        this.name = name;
        this.stateType = stateType;
        this.ops = ops;
        this.proto = new JsObject();
        proto.setProto(parentProto);
        this.constructor = new JsNativeFunction(name, (thisArg, args, newTarget) -> {
            NewTargetSupport.requireNewTargetOrSubclassInstance(name, thisArg, newTarget);
            final var state = construct.apply(args);
            if (thisArg instanceof JsObject subclassInstance && subclassInstance.getKlass() != null) {
                subclassInstance.setInternalSlot(state);
                attach(state, subclassInstance);
                return subclassInstance;
            }
            return instance(state, newTarget);
        });
        constructor.setLength(length);
        constructor.setPrototype(proto);
        constructor.markConstructor();
        proto.defineValue("constructor", constructor);
        proto.setFlags("constructor", JsObject.PropertyFlags.HIDDEN);
        proto.setSymbol(JsSymbol.TO_STRING_TAG, new JsString(name));
        proto.setSymbolFlags(JsSymbol.TO_STRING_TAG, JsObject.PropertyFlags.TAG);
    }

    JsNativeFunction constructor() {
        return constructor;
    }

    JsObject prototype() {
        return proto;
    }

    JsObject instance(S state) {
        return instance(state, JsUndefined.getInstance());
    }

    private JsObject instance(S state, JsValue newTarget) {
        final var object = new JsObject();
        object.setInternalSlot(state);
        final var requested = NewTargetSupport.isConstructCall(newTarget) && newTarget != constructor
                ? ops.getMember(newTarget, new JsString("prototype"))
                : proto;
        object.setProto(requested instanceof JsObject chosen ? chosen : proto);
        attach(state, object);
        return object;
    }

    private static void attach(Object state, JsObject object) {
        if (state instanceof Owned owned) {
            owned.attach(object);
        }
    }

    S state(JsValue receiver, String member) {
        if (receiver instanceof JsObject object && stateType.isInstance(object.getInternalSlot())) {
            return stateType.cast(object.getInternalSlot());
        }
        throw new TypeErrorException(name + ".prototype." + member + " called on an incompatible receiver");
    }

    static <T> T stateOf(JsValue value, Class<T> type) {
        return value instanceof JsObject object && type.isInstance(object.getInternalSlot())
                ? type.cast(object.getInternalSlot())
                : null;
    }

    NativeClass<S> method(String member, int length, Method<S> body) {
        final var function = new JsNativeFunction(member, (thisArg, args) -> {
            final var state = state(thisArg, member);
            requireArguments(member, length, args);
            return body.call(state, (JsObject) thisArg, args);
        });
        function.setLength(length);
        proto.defineValue(member, function);
        proto.setFlags(member, MEMBER);
        return this;
    }

    void requireArguments(String member, int required, List<JsValue> args) {
        if (args.size() < required) {
            throw new TypeErrorException("Failed to execute '" + member + "' on '" + name + "': " + required
                    + " argument" + (required == 1 ? "" : "s") + " required, but only " + args.size() + " present.");
        }
    }

    NativeClass<S> constant(String member, int value) {
        constructor.callableMetadata().table().defineValue(member, new JsNumber(value));
        constructor.callableMetadata().table().setFlags(member, CONSTANT);
        proto.defineValue(member, new JsNumber(value));
        proto.setFlags(member, CONSTANT);
        return this;
    }

    NativeClass<S> entriesAreTheIterator() {
        proto.setSymbol(JsSymbol.ITERATOR, proto.get("entries"));
        proto.setSymbolFlags(JsSymbol.ITERATOR, JsObject.PropertyFlags.HIDDEN);
        return this;
    }

    NativeClass<S> getter(String member, Getter<S> getter) {
        return accessor(member, getter, null);
    }

    NativeClass<S> accessor(String member, Getter<S> getter, Setter<S> setter) {
        final var get = new JsNativeFunction("get " + member, (thisArg, _) -> getter.get(state(thisArg, member)));
        get.setLength(0);
        JsNativeFunction set = null;
        if (setter != null) {
            set = new JsNativeFunction("set " + member, (thisArg, args) -> {
                setter.set(state(thisArg, member), args.isEmpty() ? JsUndefined.getInstance() : args.getFirst());
                return JsUndefined.getInstance();
            });
            set.setLength(1);
        }
        proto.defineAccessor(member, get, set);
        proto.setFlags(member, MEMBER);
        return this;
    }

    NativeClass<S> staticMethod(String member, BiFunction<JsValue, List<JsValue>, JsValue> body) {
        return staticMethod(member, 1, body);
    }

    NativeClass<S> staticMethod(String member, int length, BiFunction<JsValue, List<JsValue>, JsValue> body) {
        final var function = new JsNativeFunction(member, (thisArg, args) -> {
            requireArguments(member, length, args);
            return body.apply(thisArg, args);
        });
        function.setLength(length);
        constructor.setProperty(member, function);
        return this;
    }
}
