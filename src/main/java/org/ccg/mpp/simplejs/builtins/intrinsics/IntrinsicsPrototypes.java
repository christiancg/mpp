package org.ccg.mpp.simplejs.builtins.intrinsics;

import static org.ccg.mpp.simplejs.builtins.Intrinsics.ERROR_NAMES;
import static org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsBrands.requireBoolean;
import static org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsBrands.requireBrand;
import static org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsBrands.requireObject;

import java.util.List;
import org.ccg.mpp.simplejs.builtins.ArrayBuiltins;
import org.ccg.mpp.simplejs.builtins.BuiltinLengths;
import org.ccg.mpp.simplejs.builtins.ErrorBuiltins;
import org.ccg.mpp.simplejs.builtins.Intrinsics;
import org.ccg.mpp.simplejs.builtins.ObjectProtoBuiltins;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.builtins.regex.RegexSymbolMethods;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsObject.PropertyFlags;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public record IntrinsicsPrototypes(Intrinsics intrinsics) {
    public JsObject functionKindPrototype(String name, JsObject instancePrototype) {
        final var proto = new JsObject();
        proto.setProto(intrinsics.proto(Proto.FUNCTION));
        final var ctor = new JsNativeFunction(name, (_, _) -> {
            throw new TypeErrorException(name + " is not supported: SimpleJS has no runtime code generation");
        });
        ctor.setLength(1);
        ctor.markConstructor();
        ctor.setPrototype(proto);
        intrinsics.getFunctionKindCtors().put(name, ctor);
        proto.deferSetup(target -> {
            Intrinsics.define(target, "constructor", ctor);
            target.setFlags("constructor", PropertyFlags.TAG);
            if (instancePrototype != null) {
                Intrinsics.define(target, "prototype", instancePrototype);
                target.setFlags("prototype", PropertyFlags.TAG);
            }
        });
        if (instancePrototype != null) {
            instancePrototype.deferSetup(target -> {
                Intrinsics.define(target, "constructor", proto);
                target.setFlags("constructor", PropertyFlags.TAG);
            });
        }
        proto.deferSetup(target -> IntrinsicsInstallers.defineToStringTag(target, name));
        return proto;
    }

    public void linkFunctionKindConstructors(JsValue functionConstructor) {
        for (final var ctor : intrinsics.getFunctionKindCtors().values()) {
            ctor.setOwnProto(functionConstructor);
        }
    }

    public static JsNativeFunction makeThrowTypeError() {
        final var fn = new JsNativeFunction("", (_, _) -> {
            throw new TypeErrorException(
                    "'caller', 'callee', and 'arguments' properties may not be accessed on strict mode functions");
        });
        fn.setLength(0);
        final var table = fn.ownProperties();
        table.defineValue("length", new JsNumber(0));
        table.setFlags("length", new PropertyFlags(false, false, false));
        table.defineValue("name", new JsString(""));
        table.setFlags("name", new PropertyFlags(false, false, false));
        table.preventExtensions();
        return fn;
    }

    public void installPoisonPill(JsObject target, String key) {
        target.defineAccessor(key, intrinsics.getThrowTypeError(), intrinsics.getThrowTypeError());
        target.setFlags(key, PropertyFlags.TAG);
    }

    public void poison(JsValue target, String key) {
        final var table = target.ownProperties();
        if (table != null) {
            table.defineAccessor(key, intrinsics.getThrowTypeError(), intrinsics.getThrowTypeError());
            table.setFlags(key, PropertyFlags.TAG);
        }
    }

    public JsObject regexpStringIteratorPrototype() {
        final var proto = new JsObject();
        proto.setProto(intrinsics.proto(Proto.OBJECT));
        proto.deferSetup(target -> {
            final var next = new JsNativeFunction("next",
                    (thisArg, _) -> RegexSymbolMethods.stringIteratorNext(thisArg, intrinsics.getOps()));
            next.setLength(0);
            Intrinsics.define(target, "next", next);
            IntrinsicsInstallers.defineToStringTag(target, "RegExp String Iterator");
        });
        return proto;
    }

    public void linkIteratorPrototypes(JsValue iteratorPrototype, JsValue asyncIteratorPrototype) {
        if (iteratorPrototype != null) {
            iteratorPrototype.setProto(intrinsics.proto(Proto.OBJECT));
            intrinsics.proto(Proto.ITERATOR).setProto(iteratorPrototype);
            intrinsics.proto(Proto.REGEXP_STRING_ITERATOR).setProto(iteratorPrototype);
            intrinsics.proto(Proto.ARRAY_ITERATOR).setProto(iteratorPrototype);
            intrinsics.proto(Proto.STRING_ITERATOR).setProto(iteratorPrototype);
            intrinsics.proto(Proto.MAP_ITERATOR).setProto(iteratorPrototype);
            intrinsics.proto(Proto.SET_ITERATOR).setProto(iteratorPrototype);
            intrinsics.proto(Proto.DB_CURSOR).setProto(iteratorPrototype);
        }
        if (asyncIteratorPrototype != null) {
            asyncIteratorPrototype.setProto(intrinsics.proto(Proto.OBJECT));
            intrinsics.proto(Proto.ASYNC_ITERATOR).setProto(asyncIteratorPrototype);
        }
    }

    public void installObjectPrototype() {
        intrinsics.proto(Proto.OBJECT).deferSetup(proto -> {
            intrinsics.getCoercion().installMethods(proto, ObjectProtoBuiltins.NAMES, "Object.prototype",
                    (receiver, key) -> ObjectProtoBuiltins.getMethod(receiver, key, intrinsics.getOps(), intrinsics));
            ObjectProtoBuiltins.installProtoAccessor(proto, intrinsics.getOps(), intrinsics);
        });
        intrinsics.proto(Proto.ERROR).setProto(intrinsics.proto(Proto.OBJECT));
    }

    public void installErrorPrototypes() {
        Intrinsics.define(intrinsics.proto(Proto.ERROR), "toString",
                new JsNativeFunction("toString", (thisArg, _) -> new JsString(errorText(requireObject(thisArg)))));
        ErrorBuiltins.installStackAccessor(intrinsics.proto(Proto.ERROR), intrinsics.getOps());
        Intrinsics.define(intrinsics.proto(Proto.ERROR), "name", new JsString("Error"));
        Intrinsics.define(intrinsics.proto(Proto.ERROR), "message", new JsString(""));
        intrinsics.getErrorProtos().put("Error", intrinsics.proto(Proto.ERROR));
        for (final var name : ERROR_NAMES) {
            if (intrinsics.getErrorProtos().containsKey(name)) {
                continue;
            }
            final var proto = new JsObject();
            proto.setProto(intrinsics.proto(Proto.ERROR));
            Intrinsics.define(proto, "name", new JsString(name));
            Intrinsics.define(proto, "message", new JsString(""));
            intrinsics.getErrorProtos().put(name, proto);
        }
    }

    public String errorText(JsObject error) {
        final var name = errorField(error, "name", "Error");
        final var message = errorField(error, "message", "");
        if (name.isEmpty()) {
            return message;
        }
        return message.isEmpty() ? name : name + ": " + message;
    }

    public String errorField(JsObject error, String key, String fallback) {
        final var value = intrinsics.getOps() == null
                ? error.get(key)
                : intrinsics.getOps().getMember(error, new JsString(key));
        if (value == null || value instanceof JsUndefined) {
            return fallback;
        }
        return JsCoercion.toStr(value, intrinsics.getOps());
    }

    public void installStringPrimitiveMethods(JsObject proto) {
        for (final var name : List.of("toString", "valueOf")) {
            final var method = new JsNativeFunction(name, (thisArg, _) -> requireStringData(thisArg, name));
            method.setLength(0);
            Intrinsics.define(proto, name, method);
        }
    }

    public static JsString requireStringData(JsValue receiver, String method) {
        return requireBrand(receiver, JsString.class, "String.prototype", method);
    }

    public JsObject booleanPrototype() {
        final var proto = new JsObject();
        proto.setProto(intrinsics.proto(Proto.OBJECT));
        proto.deferSetup(target -> {
            Intrinsics.define(target, "toString", new JsNativeFunction("toString",
                    (thisArg, _) -> new JsString(JsCoercion.toStrDataOnly(requireBoolean(thisArg, "toString")))));
            Intrinsics.define(target, "valueOf",
                    new JsNativeFunction("valueOf", (thisArg, _) -> requireBoolean(thisArg, "valueOf")));
        });
        return proto;
    }

    public JsObject arrayPrototype() {
        final var proto = new JsObject();
        proto.setProto(intrinsics.proto(Proto.OBJECT));
        proto.deferSetup(target -> {
            final var lengths = BuiltinLengths.lengthsFor("Array.prototype");
            for (final var name : ArrayBuiltins.NAMES) {
                final var method = new JsNativeFunction(name,
                        (thisArg, args) -> intrinsics.callArrayMethod(thisArg, name, args));
                method.setLength(BuiltinLengths.lengthIn(lengths, name));
                Intrinsics.define(target, name, method);
            }
            target.defineValue("length", new JsNumber(0));
            target.setFlags("length", new PropertyFlags(true, false, false));
            intrinsics.rememberArrayToString(target.get("toString"));
        });
        return proto;
    }

    public JsObject builtinIteratorProto(String label, String name) {
        if (!"keys".equals(name) && !"values".equals(name) && !"entries".equals(name)) {
            return null;
        }
        return switch (label) {
            case "Map.prototype", "WeakMap.prototype" -> intrinsics.proto(Proto.MAP_ITERATOR);
            case "Set.prototype", "WeakSet.prototype" -> intrinsics.proto(Proto.SET_ITERATOR);
            case "Array.prototype", "TypedArray.prototype" -> intrinsics.proto(Proto.ARRAY_ITERATOR);
            default -> null;
        };
    }
}
