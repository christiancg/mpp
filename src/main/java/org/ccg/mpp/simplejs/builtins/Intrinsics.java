package org.ccg.mpp.simplejs.builtins;

import static org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsBrands.requireBigInt;
import static org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsBrands.requireBuffer;
import static org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsBrands.requireCallable;
import static org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsBrands.requireDate;
import static org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsBrands.requireGenerator;
import static org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsBrands.requireMap;
import static org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsBrands.requireNumber;
import static org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsBrands.requireRegExp;
import static org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsBrands.requireSet;
import static org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsBrands.requireStack;
import static org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsBrands.requireSymbol;
import static org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsBrands.requireTypedArray;
import static org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsBrands.requireUint8;
import static org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsBrands.requireView;
import static org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsBrands.unwrap;
import static org.ccg.mpp.simplejs.values.JsObject.PropertyFlags.HIDDEN;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsBrands;
import org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsCoercion;
import org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsInstallers;
import org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsLayout;
import org.ccg.mpp.simplejs.builtins.intrinsics.IntrinsicsPrototypes;
import org.ccg.mpp.simplejs.builtins.string.StringRegExpDelegation;
import org.ccg.mpp.simplejs.builtins.typedarray.ArrayBufferBuiltins;
import org.ccg.mpp.simplejs.builtins.typedarray.DataViewBuiltins;
import org.ccg.mpp.simplejs.builtins.typedarray.TypedArrayIteration;
import org.ccg.mpp.simplejs.builtins.typedarray.Uint8Base64;
import org.ccg.mpp.simplejs.internal.EventLoop;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsArrayBuffer;
import org.ccg.mpp.simplejs.values.JsAsyncGenerator;
import org.ccg.mpp.simplejs.values.JsBigInt;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsDataView;
import org.ccg.mpp.simplejs.values.JsDate;
import org.ccg.mpp.simplejs.values.JsDbDateTime;
import org.ccg.mpp.simplejs.values.JsDbTime;
import org.ccg.mpp.simplejs.values.JsFunction;
import org.ccg.mpp.simplejs.values.JsGenerator;
import org.ccg.mpp.simplejs.values.JsGeo;
import org.ccg.mpp.simplejs.values.JsMap;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsObject.PropertyFlags;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsRegExp;
import org.ccg.mpp.simplejs.values.JsSet;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsSymbol;
import org.ccg.mpp.simplejs.values.JsTemporalDuration;
import org.ccg.mpp.simplejs.values.JsTemporalInstant;
import org.ccg.mpp.simplejs.values.JsTemporalPlainDate;
import org.ccg.mpp.simplejs.values.JsTemporalPlainDateTime;
import org.ccg.mpp.simplejs.values.JsTemporalPlainMonthDay;
import org.ccg.mpp.simplejs.values.JsTemporalPlainTime;
import org.ccg.mpp.simplejs.values.JsTemporalPlainYearMonth;
import org.ccg.mpp.simplejs.values.JsTemporalZonedDateTime;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;
import org.ccg.mpp.simplejs.values.JsVector;

public final class Intrinsics {
    @FunctionalInterface
    public interface MethodResolver {
        JsValue resolve(JsValue receiver, String name);
    }

    public static final List<String> ERROR_NAMES = List.of("Error", "TypeError", "RangeError", "SyntaxError",
            "URIError", "ReferenceError", "EvalError", "SuppressedError", "AggregateError");
    public static final List<String> UNSCOPABLE_ARRAY_METHODS = List.of("at", "copyWithin", "entries", "fill", "find",
            "findIndex", "findLast", "findLastIndex", "flat", "flatMap", "includes", "keys", "toReversed", "toSorted",
            "toSpliced", "values");

    private final Invoker invoker;
    private final InterpreterOps ops;
    private final Supplier<List<String>> stack;
    private final EnumMap<Proto, JsObject> protos = initialProtos();

    private final Map<JsTypedArray.Kind, JsObject> typedArrayProtos = new EnumMap<>(JsTypedArray.Kind.class);
    private final JsNativeFunction throwTypeError;
    private final JsObject generatorFunctionProto;
    private final JsObject asyncGeneratorFunctionProto;
    private final JsObject asyncFunctionProto;
    private final Map<String, JsNativeFunction> functionKindCtors = new LinkedHashMap<>();
    private JsValue defaultHasInstance;
    private JsValue defaultArrayIterator;
    private JsValue defaultStringIterator;
    private JsValue defaultTypedArrayIterator;
    private JsValue originalArrayToString;
    private final Map<String, JsObject> errorProtos = new LinkedHashMap<>();

    private final IntrinsicsInstallers installers = new IntrinsicsInstallers(this);

    public JsValue defaultHasInstance() {
        proto(Proto.FUNCTION).ensureSetUp();
        return defaultHasInstance;
    }

    public JsValue defaultArrayIterator() {
        proto(Proto.ARRAY).ensureSetUp();
        return defaultArrayIterator;
    }

    public JsValue defaultStringIterator() {
        proto(Proto.STRING).ensureSetUp();
        return defaultStringIterator;
    }

    public JsValue defaultTypedArrayIterator() {
        proto(Proto.TYPED_ARRAY).ensureSetUp();
        return defaultTypedArrayIterator;
    }

    private JsValue originalArrayToString() {
        proto(Proto.ARRAY).ensureSetUp();
        return originalArrayToString;
    }

    public void rememberDefaultHasInstance(JsValue value) {
        defaultHasInstance = value;
    }

    public void rememberDefaultArrayIterator(JsValue value) {
        defaultArrayIterator = value;
    }

    public void rememberDefaultStringIterator(JsValue value) {
        defaultStringIterator = value;
    }

    public void rememberArrayToString(JsValue value) {
        originalArrayToString = value;
    }

    public boolean isDefaultHasInstance(JsValue candidate) {
        return installers.isDefaultHasInstance(candidate);
    }

    public boolean isDefaultIterator(JsValue target, JsValue candidate) {
        return installers.isDefaultIterator(target, candidate);
    }

    private final IntrinsicsPrototypes prototypes = new IntrinsicsPrototypes(this);
    private final IntrinsicsCoercion coercion = new IntrinsicsCoercion(this);

    public Intrinsics(Invoker invoker, InterpreterOps ops, EventLoop eventLoop, GeneratorBuiltins.AsyncDriver driver) {
        this(invoker, ops, eventLoop, driver, List::of);
    }

    public Intrinsics(Invoker invoker, InterpreterOps ops, EventLoop eventLoop, GeneratorBuiltins.AsyncDriver driver,
            Supplier<List<String>> stack) {
        this.invoker = invoker;
        this.ops = ops;
        this.stack = stack;
        protos.put(Proto.PROMISE, coercion.prototypeOf(PromiseBuiltins.PROTO_NAMES, "Promise.prototype",
                (receiver, name) -> PromiseBuiltins.getMethod(receiver, name, eventLoop, invoker, this)));
        protos.put(Proto.ITERATOR, coercion.prototypeOf(GeneratorBuiltins.PROTO_NAMES, "Generator.prototype", (receiver,
                name) -> GeneratorBuiltins.getMethod(requireGenerator(receiver, name), name, proto(Proto.OBJECT))));
        protos.put(Proto.ASYNC_ITERATOR, coercion.prototypeOf(GeneratorBuiltins.PROTO_NAMES, "AsyncGenerator.prototype",
                (receiver, name) -> installers.asyncGeneratorMethod(receiver, name, driver, eventLoop)));
        protos.put(Proto.FUNCTION, coercion.prototypeOf(FunctionProtoBuiltins.NAMES, "Function.prototype", (receiver,
                name) -> FunctionProtoBuiltins.getMethod(requireCallable(receiver, name), name, invoker, ops)));
        proto(Proto.FUNCTION).deferSetup(proto -> {
            installers.installFunctionHasInstance(proto);
            proto.defineValue("length", new JsNumber(0));
            proto.setFlags("length", PropertyFlags.TAG);
            proto.defineValue("name", new JsString(""));
            proto.setFlags("name", PropertyFlags.TAG);
            IntrinsicsInstallers.defineToStringTag(proto, "Function");
        });
        protos.put(Proto.ARRAY, prototypes.arrayPrototype());
        protos.put(Proto.STRING,
                coercion.prototypeOf(StringBuiltins.NAMES, "String.prototype",
                        (receiver, name) -> StringRegExpDelegation.isGeneric(name)
                                ? StringRegExpDelegation.genericMethod(name, ops, invoker)
                                : StringBuiltins.getMethod(requireStringValue(receiver, name), name, invoker, ops)));
        proto(Proto.STRING).deferSetup(prototypes::installStringPrimitiveMethods);
        protos.put(Proto.NUMBER, coercion.prototypeOf(NumberBuiltins.NAMES, "Number.prototype",
                (receiver, name) -> NumberBuiltins.getMethod(requireNumber(receiver, name), name, ops)));
        protos.put(Proto.BOOLEAN, prototypes.booleanPrototype());
        proto(Proto.STRING).deferSetup(proto -> proto.setPrimitive(new JsString("")));
        proto(Proto.NUMBER).setPrimitive(new JsNumber(0));
        proto(Proto.BOOLEAN).setPrimitive(JsBoolean.FALSE);
        protos.put(Proto.BIGINT, coercion.prototypeOf(BigIntBuiltins.NAMES, "BigInt.prototype",
                (receiver, name) -> BigIntBuiltins.getMethod(requireBigInt(receiver, name), name, ops)));
        protos.put(Proto.SYMBOL, coercion.prototypeOf(SymbolBuiltins.NAMES, "Symbol.prototype",
                (receiver, name) -> SymbolBuiltins.getMethod(requireSymbol(receiver, name), name)));
        proto(Proto.SYMBOL).deferSetup(installers::installSymbolAccessors);
        protos.put(Proto.REGEXP, coercion.prototypeOf(RegexBuiltins.NAMES, "RegExp.prototype",
                (receiver, name) -> RegexBuiltins.getMethod(requireRegExp(receiver, name), name, ops)));
        proto(Proto.REGEXP).deferSetup(proto -> {
            installers.installRegExpSymbolMethods(proto);
            installers.installRegExpAccessors(proto);
        });
        protos.put(Proto.MAP, coercion.prototypeOf(MapBuiltins.NAMES, "Map.prototype",
                (receiver, name) -> MapBuiltins.getMethod(requireMap(receiver, name, false), name, invoker)));
        proto(Proto.MAP).deferSetup(installers::installMapSizeAccessor);
        protos.put(Proto.WEAK_MAP, coercion.prototypeOf(MapBuiltins.WEAK_NAMES, "WeakMap.prototype",
                (receiver, name) -> MapBuiltins.getMethod(requireMap(receiver, name, true), name, invoker)));
        protos.put(Proto.SET, coercion.prototypeOf(SetBuiltins.NAMES, "Set.prototype",
                (receiver, name) -> SetBuiltins.getMethod(requireSet(receiver, name, false), name, invoker, ops)));
        proto(Proto.SET).deferSetup(installers::installSetSizeAccessor);
        protos.put(Proto.WEAK_SET, coercion.prototypeOf(SetBuiltins.WEAK_NAMES, "WeakSet.prototype",
                (receiver, name) -> SetBuiltins.getMethod(requireSet(receiver, name, true), name, invoker, ops)));
        protos.put(Proto.DATE,
                coercion.prototypeOf(DateBuiltins.NAMES, "Date.prototype",
                        (receiver, name) -> DateBuiltins.isGeneric(name)
                                ? DateBuiltins.genericMethod(name, ops)
                                : DateBuiltins.getMethod(requireDate(receiver, name), name, ops)));
        proto(Proto.DATE).deferSetup(proto -> installToPrimitive(proto, DateBuiltins.symbolToPrimitive(ops)));
        final var layout = new IntrinsicsLayout(this);
        protos.put(Proto.TEMPORAL_DURATION, layout.temporalDuration());
        protos.put(Proto.TEMPORAL_PLAIN_TIME, layout.temporalPlainTime());
        protos.put(Proto.TEMPORAL_PLAIN_DATE, layout.temporalPlainDate());
        protos.put(Proto.TEMPORAL_INSTANT, layout.temporalInstant());
        protos.put(Proto.TEMPORAL_PLAIN_YEAR_MONTH, layout.temporalPlainYearMonth());
        protos.put(Proto.TEMPORAL_PLAIN_MONTH_DAY, layout.temporalPlainMonthDay());
        protos.put(Proto.TEMPORAL_PLAIN_DATE_TIME, layout.temporalPlainDateTime());
        protos.put(Proto.TEMPORAL_ZONED_DATE_TIME, layout.temporalZonedDateTime());
        protos.put(Proto.GEO, layout.geo());
        protos.put(Proto.VECTOR, layout.vector());
        protos.put(Proto.DB_DATE_TIME, layout.dbDateTime());
        protos.put(Proto.DB_TIME, layout.dbTime());
        protos.put(Proto.ARRAY_BUFFER, coercion.prototypeOf(TypedArrayBuiltins.BUFFER_NAMES, "ArrayBuffer.prototype",
                (receiver, name) -> ArrayBufferBuiltins.bufferMethod(requireBuffer(receiver, name), name, ops)));
        protos.put(Proto.DATA_VIEW, coercion.prototypeOf(TypedArrayBuiltins.VIEW_NAMES, "DataView.prototype",
                (receiver, name) -> DataViewBuiltins.dataViewMethod(requireView(receiver, name), name, ops)));
        protos.put(Proto.TYPED_ARRAY, coercion.prototypeOf(TypedArrayBuiltins.NAMES, "TypedArray.prototype", (receiver,
                name) -> TypedArrayIteration.getMethod(requireTypedArray(receiver, name), name, invoker, ops)));
        proto(Proto.TYPED_ARRAY).deferSetup(proto -> {
            define(proto, "toString", originalArrayToString());
            installers.defineSymbol(proto, JsSymbol.ITERATOR, proto.get("values"));
            defaultTypedArrayIterator = proto.getSymbol(JsSymbol.ITERATOR);
            installers.installTypedArrayGeometryAccessors(proto);
            installers.installTypedArrayToStringTag(proto);
        });
        proto(Proto.ARRAY_BUFFER).deferSetup(
                proto -> installers.installGeometryAccessors(proto, ArrayBufferBuiltins.bufferAccessorNames(),
                        (thisArg, name) -> ArrayBufferBuiltins.bufferMethod(requireBuffer(thisArg, name), name)));
        proto(Proto.DATA_VIEW)
                .deferSetup(proto -> installers.installGeometryAccessors(proto, DataViewBuiltins.viewAccessorNames(),
                        (thisArg, name) -> DataViewBuiltins.dataViewMethod(requireView(thisArg, name), name)));
        for (final var kind : JsTypedArray.Kind.values()) {
            final var proto = new JsObject();
            proto.setProto(proto(Proto.TYPED_ARRAY));
            proto.deferSetup(target -> TypedArrayBuiltins.defineBytesPerElement(target.ownProperties(), kind));
            typedArrayProtos.put(kind, proto);
        }
        proto(Proto.BUFFER).setProto(typedArrayProtos.get(JsTypedArray.Kind.UINT8));
        typedArrayProtos.get(JsTypedArray.Kind.UINT8).deferSetup(proto -> {
            for (final var name : TypedArrayBuiltins.UINT8_NAMES) {
                define(proto, name, coercion.wrapper(name, "Uint8Array.prototype",
                        (receiver, key) -> Uint8Base64.uint8Method(requireUint8(receiver, key), key, ops)));
            }
        });
        protos.put(Proto.DISPOSABLE_STACK,
                coercion.prototypeOf(DisposableStackBuiltins.NAMES, "DisposableStack.prototype",
                        (receiver, name) -> DisposableStackBuiltins.getMethod(requireStack(receiver, name), name, this,
                                invoker, eventLoop, false)));
        proto(Proto.DISPOSABLE_STACK).deferSetup(proto -> DisposableStackBuiltins.installAccessors(proto, false));
        protos.put(Proto.ASYNC_DISPOSABLE_STACK,
                coercion.prototypeOf(DisposableStackBuiltins.ASYNC_NAMES, "AsyncDisposableStack.prototype",
                        (receiver, name) -> "disposeAsync".equals(name)
                                ? installers.disposeAsyncMethod(receiver, name, eventLoop)
                                : DisposableStackBuiltins.getMethod(requireStack(receiver, name), name, this, invoker,
                                        eventLoop, true)));
        proto(Proto.ASYNC_DISPOSABLE_STACK).deferSetup(proto -> DisposableStackBuiltins.installAccessors(proto, true));
        prototypes.installObjectPrototype();
        prototypes.installErrorPrototypes();
        installers.installIteratorSymbols();
        installers.installToStringTags();
        installers.installArrayUnscopables();
        throwTypeError = IntrinsicsPrototypes.makeThrowTypeError();
        proto(Proto.FUNCTION).deferSetup(proto -> {
            prototypes.installPoisonPill(proto, "caller");
            prototypes.installPoisonPill(proto, "arguments");
        });
        protos.put(Proto.REGEXP_STRING_ITERATOR, prototypes.regexpStringIteratorPrototype());
        protos.put(Proto.ARRAY_ITERATOR, JsIterators.prototype("Array Iterator", proto(Proto.OBJECT)));
        protos.put(Proto.STRING_ITERATOR, JsIterators.prototype("String Iterator", proto(Proto.OBJECT)));
        protos.put(Proto.MAP_ITERATOR, JsIterators.prototype("Map Iterator", proto(Proto.OBJECT)));
        protos.put(Proto.SET_ITERATOR, JsIterators.prototype("Set Iterator", proto(Proto.OBJECT)));
        protos.put(Proto.DB_CURSOR, JsIterators.prototype("Project Cursor", proto(Proto.OBJECT)));
        generatorFunctionProto = prototypes.functionKindPrototype("GeneratorFunction", proto(Proto.ITERATOR));
        asyncGeneratorFunctionProto = prototypes.functionKindPrototype("AsyncGeneratorFunction",
                proto(Proto.ASYNC_ITERATOR));
        asyncFunctionProto = prototypes.functionKindPrototype("AsyncFunction", null);
    }

    public static void define(JsObject target, String key, JsValue value) {
        defineHidden(target, key, value);
    }

    public static void defineHidden(JsObject target, String key, JsValue value) {
        target.defineValue(key, value);
        target.setFlags(key, HIDDEN);
    }

    public static void installMethod(JsObject target, String key, JsValue fn) {
        defineHidden(target, key, fn);
    }

    static void installSymbolMethod(JsObject target, JsSymbol key, JsValue fn) {
        target.setSymbol(key, fn);
        target.setSymbolFlags(key, HIDDEN);
    }

    static void installToPrimitive(JsObject target, JsValue value) {
        target.ownProperties().defineSymbolValue(JsSymbol.TO_PRIMITIVE, value);
        target.setSymbolFlags(JsSymbol.TO_PRIMITIVE, PropertyFlags.TAG);
    }

    static void installTag(JsObject target, String tag) {
        IntrinsicsInstallers.defineToStringTag(target, tag);
    }

    static void defineFrozen(JsObject target, String key, JsValue value) {
        target.defineValue(key, value);
        target.setFlags(key, new PropertyFlags(false, false, false));
    }

    static void defineNamespaceTag(JsObject target, String tag) {
        IntrinsicsInstallers.defineToStringTag(target, tag);
    }

    public JsObject protoFor(JsValue value) {
        if ((value instanceof JsArray || value instanceof JsTypedArray) && value.getProto() instanceof JsObject own) {
            return own;
        }
        return switch (value) {
            case JsArray ignored -> proto(Proto.ARRAY);
            case JsString ignored -> proto(Proto.STRING);
            case JsNumber ignored -> proto(Proto.NUMBER);
            case JsBoolean ignored -> proto(Proto.BOOLEAN);
            case JsBigInt ignored -> proto(Proto.BIGINT);
            case JsSymbol ignored -> proto(Proto.SYMBOL);
            case JsRegExp ignored -> proto(Proto.REGEXP);
            case JsMap map -> map.isWeak() ? proto(Proto.WEAK_MAP) : proto(Proto.MAP);
            case JsSet set -> set.isWeak() ? proto(Proto.WEAK_SET) : proto(Proto.SET);
            case JsDate ignored -> proto(Proto.DATE);
            case JsTemporalDuration ignored -> proto(Proto.TEMPORAL_DURATION);
            case JsTemporalPlainTime ignored -> proto(Proto.TEMPORAL_PLAIN_TIME);
            case JsTemporalPlainDate ignored -> proto(Proto.TEMPORAL_PLAIN_DATE);
            case JsTemporalInstant ignored -> proto(Proto.TEMPORAL_INSTANT);
            case JsTemporalPlainYearMonth ignored -> proto(Proto.TEMPORAL_PLAIN_YEAR_MONTH);
            case JsTemporalPlainMonthDay ignored -> proto(Proto.TEMPORAL_PLAIN_MONTH_DAY);
            case JsTemporalPlainDateTime ignored -> proto(Proto.TEMPORAL_PLAIN_DATE_TIME);
            case JsTemporalZonedDateTime ignored -> proto(Proto.TEMPORAL_ZONED_DATE_TIME);
            case JsGeo ignored -> proto(Proto.GEO);
            case JsVector ignored -> proto(Proto.VECTOR);
            case JsDbDateTime ignored -> proto(Proto.DB_DATE_TIME);
            case JsDbTime ignored -> proto(Proto.DB_TIME);
            case JsPromise ignored -> proto(Proto.PROMISE);
            case JsGenerator ignored -> proto(Proto.ITERATOR);
            case JsAsyncGenerator ignored -> proto(Proto.ASYNC_ITERATOR);
            case JsArrayBuffer ignored -> proto(Proto.ARRAY_BUFFER);
            case JsDataView ignored -> proto(Proto.DATA_VIEW);
            case JsTypedArray typed -> typedArrayProtos.get(typed.kind());
            case JsFunction function -> functionKindProtoFor(function);
            case JsNativeFunction ignored -> proto(Proto.FUNCTION);
            default -> proto(Proto.OBJECT);
        };
    }

    public JsObject functionKindProtoFor(JsFunction function) {
        if (function.isGenerator()) {
            return function.isAsync() ? asyncGeneratorFunctionProto : generatorFunctionProto;
        }
        return function.isAsync() ? asyncFunctionProto : proto(Proto.FUNCTION);
    }

    public JsObject typedArrayProto(JsTypedArray.Kind kind) {
        return typedArrayProtos.get(kind);
    }

    public JsObject errorProto(String name) {
        return errorProtos.getOrDefault(name, proto(Proto.ERROR));
    }

    public JsObject makeError(String name, String message) {
        return ErrorBuiltins.makeError(name, message, errorProto(name), captureStack());
    }

    public List<String> captureStack() {
        return stack.get();
    }

    public JsString requireStringValue(JsValue receiver, String method) {
        if (receiver instanceof JsString string) {
            return string;
        }
        if (unwrap(receiver) instanceof JsString wrapped) {
            return wrapped;
        }
        if (receiver instanceof JsNull || receiver instanceof JsUndefined) {
            throw IntrinsicsBrands.incompatible("String.prototype." + method, receiver);
        }
        return new JsString(JsCoercion.toStr(receiver, ops));
    }

    public JsValue toObject(JsValue value) {
        return coercion.toObject(value);
    }

    public JsObject wrapPrimitive(JsValue primitive, JsValue proto) {
        return coercion.wrapPrimitive(primitive, proto);
    }

    public void poison(JsValue target, String key) {
        prototypes.poison(target, key);
    }

    public void linkFunctionKindConstructors(JsValue functionConstructor) {
        prototypes.linkFunctionKindConstructors(functionConstructor);
    }

    public void linkIteratorPrototypes(JsValue iteratorPrototype, JsValue asyncIteratorPrototype) {
        prototypes.linkIteratorPrototypes(iteratorPrototype, asyncIteratorPrototype);
    }

    public JsValue callArrayMethod(JsValue thisArg, String name, List<JsValue> args) {
        return coercion.callArrayMethod(thisArg, name, args);
    }

    public JsNativeFunction wrapper(String name, String label, MethodResolver resolver) {
        return coercion.wrapper(name, label, resolver);
    }

    public IntrinsicsCoercion getCoercion() {
        return coercion;
    }

    public Map<String, JsObject> getErrorProtos() {
        return errorProtos;
    }

    public Map<String, JsNativeFunction> getFunctionKindCtors() {
        return functionKindCtors;
    }

    public IntrinsicsInstallers getInstallers() {
        return installers;
    }

    public Invoker getInvoker() {
        return invoker;
    }

    public InterpreterOps getOps() {
        return ops;
    }

    public IntrinsicsPrototypes getPrototypes() {
        return prototypes;
    }

    public JsNativeFunction getThrowTypeError() {
        return throwTypeError;
    }

    private static EnumMap<Proto, JsObject> initialProtos() {
        final var initial = new EnumMap<Proto, JsObject>(Proto.class);
        initial.put(Proto.BUFFER, new JsObject());
        initial.put(Proto.ERROR, new JsObject());
        initial.put(Proto.OBJECT, new JsObject());
        return initial;
    }

    public JsObject proto(Proto which) {
        return protos.get(which);
    }
}
