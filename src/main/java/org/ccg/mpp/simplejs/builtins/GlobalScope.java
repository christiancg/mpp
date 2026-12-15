package org.ccg.mpp.simplejs.builtins;

import java.util.HashMap;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.ccg.mpp.simplejs.builtins.buffer.BufferBuiltins;
import org.ccg.mpp.simplejs.builtins.intl.IntlApis;
import org.ccg.mpp.simplejs.builtins.subtle.SubtleCrypto;
import org.ccg.mpp.simplejs.builtins.typedarray.ArrayBufferBuiltins;
import org.ccg.mpp.simplejs.builtins.typedarray.DataViewBuiltins;
import org.ccg.mpp.simplejs.builtins.web.WebApis;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.host.NetworkAccess;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.RunResources;
import org.ccg.mpp.simplejs.internal.DeferredGlobals;
import org.ccg.mpp.simplejs.internal.Environment;
import org.ccg.mpp.simplejs.internal.EventLoop;
import org.ccg.mpp.simplejs.internal.GlobalSink;
import org.ccg.mpp.simplejs.internal.LazyBuiltin;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsGlobalObject;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class GlobalScope {
    private GlobalScope() {
    }

    public static JsGlobalObject install(Environment global, EventLoop eventLoop, Invoker invoker,
            IterableToList iterableToList, Consumer<String> consoleSink, InterpreterOps ops, NetworkAccess network,
            ResourceLimits limits, Intrinsics intrinsics, Supplier<JsValue> streamsModule, RunResources runResources) {
        final var globalThis = new JsGlobalObject(global);
        global.declareNonWritableBuiltin("NaN", new JsNumber(Double.NaN));
        global.declareNonWritableBuiltin("Infinity", new JsNumber(Double.POSITIVE_INFINITY));
        global.declareNonWritableBuiltin("undefined", JsUndefined.getInstance());
        ErrorBuiltins.install(global, intrinsics, ops, iterableToList);
        constructor(global, "Object", () -> ObjectBuiltins.create(iterableToList, ops, invoker, intrinsics),
                intrinsics.proto(Proto.OBJECT));
        final var functionCtor = functionConstructor();
        eagerFunctionConstructor(global, functionCtor, intrinsics.proto(Proto.FUNCTION));
        intrinsics.linkFunctionKindConstructors(functionCtor);
        constructor(global, "Array", () -> ArrayBuiltins.create(invoker, eventLoop, ops, intrinsics),
                intrinsics.proto(Proto.ARRAY));
        constructor(global, "String", () -> StringBuiltins.create(ops), intrinsics.proto(Proto.STRING));
        final var parsers = new HashMap<String, JsValue>();
        final var number = constructor(global, "Number", () -> {
            final var ctor = NumberBuiltins.create(ops);
            parsers.put("parseInt", ctor.getProperty("parseInt"));
            parsers.put("parseFloat", ctor.getProperty("parseFloat"));
            return ctor;
        }, intrinsics.proto(Proto.NUMBER));
        constructor(global, "Boolean", GlobalScope::booleanFunction, intrinsics.proto(Proto.BOOLEAN));
        namespace(global, "Math", () -> MathBuiltins.create(ops), intrinsics);
        namespace(global, "JSON", () -> JsonBuiltins.create(ops, invoker, intrinsics.proto(Proto.OBJECT)), intrinsics);
        final var web = new WebApis(ops, intrinsics, invoker, iterableToList, eventLoop, new LazyBuiltin(streamsModule),
                runResources);
        final var webCrypto = new SubtleCrypto(ops, intrinsics, eventLoop, web);
        namespace(global, "crypto", () -> CryptoBuiltins.create(ops, intrinsics, webCrypto::subtle), intrinsics);
        global.declareLazyBuiltin("CryptoKey", new LazyBuiltin(webCrypto::cryptoKeyConstructor));
        global.declareLazyBuiltin("SubtleCrypto", new LazyBuiltin(webCrypto::subtleCryptoConstructor));
        namespace(global, "console",
                () -> consoleSink == null
                        ? ConsoleBuiltins.create()
                        : ConsoleBuiltins.create(countingLines(consoleSink, runResources)),
                intrinsics);
        constructor(global, "Promise", () -> PromiseBuiltins.create(eventLoop, invoker, intrinsics),
                intrinsics.proto(Proto.PROMISE));
        group(global, TimerBuiltins.NAMES, sink -> TimerBuiltins.install(sink, eventLoop, invoker));
        constructor(global, "RegExp", () -> RegexBuiltins.create(ops), intrinsics.proto(Proto.REGEXP));
        final var iteratorCtor = IteratorBuiltins.create(ops, intrinsics.proto(Proto.OBJECT));
        final var asyncIteratorCtor = AsyncIteratorBuiltins.create(ops, eventLoop);
        global.declareBuiltin("Iterator", iteratorCtor);
        global.declareBuiltin("AsyncIterator", asyncIteratorCtor);
        intrinsics.linkIteratorPrototypes(iteratorCtor.getPrototype(), asyncIteratorCtor.getPrototype());
        constructor(global, "Symbol", () -> SymbolBuiltins.create(ops), intrinsics.proto(Proto.SYMBOL));
        constructor(global, "Map", () -> MapBuiltins.create(iterableToList, invoker, ops, false),
                intrinsics.proto(Proto.MAP));
        constructor(global, "WeakMap", () -> MapBuiltins.create(iterableToList, invoker, ops, true),
                intrinsics.proto(Proto.WEAK_MAP));
        constructor(global, "Set", () -> SetBuiltins.create(ops, false), intrinsics.proto(Proto.SET));
        constructor(global, "WeakSet", () -> SetBuiltins.create(ops, true), intrinsics.proto(Proto.WEAK_SET));
        constructor(global, "Date", () -> DateBuiltins.create(ops), intrinsics.proto(Proto.DATE));
        constructor(global, "Geo", () -> GeoBuiltins.create(ops), intrinsics.proto(Proto.GEO));
        constructor(global, "Vector", () -> VectorBuiltins.create(ops), intrinsics.proto(Proto.VECTOR));
        constructor(global, "DbDateTime", () -> DbDateTimeBuiltins.create(ops), intrinsics.proto(Proto.DB_DATE_TIME));
        constructor(global, "DbTime", () -> DbTimeBuiltins.create(ops), intrinsics.proto(Proto.DB_TIME));
        final var temporal = group(global, TemporalBuiltins.NAMES,
                sink -> TemporalBuiltins.install(sink, intrinsics, ops));
        for (final var proto : List.of(intrinsics.proto(Proto.TEMPORAL_DURATION),
                intrinsics.proto(Proto.TEMPORAL_PLAIN_TIME), intrinsics.proto(Proto.TEMPORAL_PLAIN_DATE),
                intrinsics.proto(Proto.TEMPORAL_INSTANT), intrinsics.proto(Proto.TEMPORAL_PLAIN_YEAR_MONTH),
                intrinsics.proto(Proto.TEMPORAL_PLAIN_MONTH_DAY), intrinsics.proto(Proto.TEMPORAL_PLAIN_DATE_TIME),
                intrinsics.proto(Proto.TEMPORAL_ZONED_DATE_TIME))) {
            proto.deferSetup(_ -> temporal.get());
        }
        constructor(global, "DisposableStack",
                () -> DisposableStackBuiltins.create(intrinsics.proto(Proto.DISPOSABLE_STACK), false, ops),
                intrinsics.proto(Proto.DISPOSABLE_STACK));
        constructor(global, "AsyncDisposableStack",
                () -> DisposableStackBuiltins.create(intrinsics.proto(Proto.ASYNC_DISPOSABLE_STACK), true, ops),
                intrinsics.proto(Proto.ASYNC_DISPOSABLE_STACK));
        namespace(global, "Reflect", () -> ReflectBuiltins.create(ops), intrinsics);
        namespace(global, "Intl", () -> new IntlApis(ops, intrinsics).namespace(), intrinsics);
        define(global, "Proxy", () -> {
            final var proxyCtor = ProxyBuiltins.create();
            proxyCtor.markConstructor();
            return proxyCtor;
        });
        constructor(global, "ArrayBuffer", () -> ArrayBufferBuiltins.arrayBuffer(ops),
                intrinsics.proto(Proto.ARRAY_BUFFER));
        constructor(global, "DataView", () -> DataViewBuiltins.dataView(ops), intrinsics.proto(Proto.DATA_VIEW));
        installTypedArrays(global, invoker, iterableToList, ops, intrinsics);
        constructor(global, BufferBuiltins.NAME, () -> BufferBuiltins.create(ops, intrinsics),
                intrinsics.proto(Proto.BUFFER));
        intrinsics.proto(Proto.BUFFER).deferSetup(proto -> BufferBuiltins.installPrototype(proto, ops, intrinsics));
        constructor(global, "BigInt", () -> {
            final var bigInt = NumberBuiltins.bigIntFunction(ops);
            BigIntBuiltins.installStatics(bigInt, ops);
            return bigInt;
        }, intrinsics.proto(Proto.BIGINT));
        for (final var parser : List.of("parseInt", "parseFloat")) {
            define(global, parser, () -> {
                number.get();
                return parsers.get(parser);
            });
        }
        define(global, "isNaN", () -> NumberBuiltins.isNaNFunction(ops));
        define(global, "isFinite", () -> NumberBuiltins.isFiniteFunction(ops));
        define(global, "eval", GlobalScope::evalStub);
        group(global, GlobalFunctionsBuiltins.NAMES, sink -> GlobalFunctionsBuiltins.install(sink, eventLoop, invoker,
                ops, intrinsics, message -> new JsThrowException(web.domException(message, "DataCloneError"))));
        globalThis.setDeferred(new DeferredGlobals(WebApis.DEFERRED_GLOBALS, web::deferredGlobal));
        global.defineThis(globalThis);
        group(global, FetchBuiltins.NAMES, sink -> FetchBuiltins.install(sink, eventLoop, network, limits, intrinsics,
                ops, web, runResources.doubles()));
        global.declareBuiltin("globalThis", globalThis);
        global.declareBuiltin("self", globalThis);
        staticLengths("Iterator", iteratorCtor);
        staticLengths("AsyncIterator", asyncIteratorCtor);
        staticLengths("Function", functionCtor);
        return globalThis;
    }

    private static void installTypedArrays(Environment global, Invoker invoker, IterableToList iterableToList,
            InterpreterOps ops, Intrinsics intrinsics) {
        final var typedArrayCtor = new LazyBuiltin(() -> {
            final var ctor = TypedArrayBuiltins.abstractTypedArray(invoker, iterableToList, ops);
            ctor.setPrototype(intrinsics.proto(Proto.TYPED_ARRAY));
            ctor.markConstructor();
            return ctor;
        });
        intrinsics.proto(Proto.TYPED_ARRAY).deferSetup(proto -> {
            proto.defineValue("constructor", typedArrayCtor.get());
            proto.setFlags("constructor", JsObject.PropertyFlags.HIDDEN);
        });
        for (final var kind : JsTypedArray.Kind.values()) {
            constructor(global, kind.ctorName(), () -> {
                final var ctor = TypedArrayBuiltins.create(kind, iterableToList, ops);
                ctor.setOwnProto(typedArrayCtor.get());
                return ctor;
            }, intrinsics.typedArrayProto(kind));
        }
    }

    private static void staticLengths(String name, JsValue value) {
        if (BuiltinLengths.staticOwners().contains(name)) {
            final var lengths = BuiltinLengths.lengthsFor(name);
            if (value instanceof JsNativeFunction ownerFunction) {
                setLength(ownerFunction, BuiltinLengths.globalLength(name, ownerFunction.getExplicitLength()));
                for (final var key : ownerFunction.propertyKeys()) {
                    if (ownerFunction.getProperty(key) instanceof JsNativeFunction member) {
                        setLength(member, BuiltinLengths.lengthIn(lengths, key));
                    }
                }
            } else if (value instanceof JsObject namespace) {
                for (final var key : namespace.keys()) {
                    if (namespace.get(key) instanceof JsNativeFunction member) {
                        setLength(member, BuiltinLengths.lengthIn(lengths, key));
                    }
                }
            }
        }
        if (BuiltinLengths.plainGlobals().contains(name) && value instanceof JsNativeFunction function) {
            setLength(function, BuiltinLengths.globalLength(name, 1));
        }
    }

    private static Consumer<String> countingLines(Consumer<String> sink, RunResources runResources) {
        return line -> {
            runResources.countConsoleLine();
            sink.accept(line);
        };
    }

    private static void setLength(JsNativeFunction function, int length) {
        if (!function.hasExplicitLength()) {
            function.setLength(length);
        }
    }

    private static JsNativeFunction functionConstructor() {
        return new JsNativeFunction("Function", (_, _) -> {
            throw new TypeErrorException("Function constructor is disabled");
        });
    }

    private static JsNativeFunction booleanFunction() {
        return new JsNativeFunction("Boolean", (_, args) -> JsBoolean
                .of(!args.isEmpty() && org.ccg.mpp.simplejs.internal.JsCoercion.toBoolean(args.getFirst())));
    }

    private static JsNativeFunction evalStub() {
        final var fn = new JsNativeFunction("eval", (_, _) -> {
            throw new TypeErrorException("eval is not supported: SimpleJS has no runtime code generation");
        });
        fn.setLength(1);
        return fn;
    }

    private static void eagerFunctionConstructor(Environment global, JsNativeFunction value, JsObject proto) {
        value.setPrototype(proto);
        value.markConstructor();
        linkConstructor(proto, () -> value);
        global.declareBuiltin("Function", value);
    }

    private static LazyBuiltin constructor(Environment global, String name, Supplier<JsNativeFunction> factory,
            JsObject proto) {
        final var holder = new LazyBuiltin(() -> {
            final var value = factory.get();
            value.setPrototype(proto);
            value.markConstructor();
            staticLengths(name, value);
            return value;
        });
        linkConstructor(proto, holder::get);
        global.declareLazyBuiltin(name, holder);
        return holder;
    }

    private static void linkConstructor(JsObject proto, Supplier<JsValue> constructor) {
        proto.deferSetup(target -> {
            target.defineValue("constructor", constructor.get());
            target.setFlags("constructor", JsObject.PropertyFlags.HIDDEN);
        });
    }

    private static void define(Environment global, String name, Supplier<JsValue> factory) {
        global.declareLazyBuiltin(name, new LazyBuiltin(() -> {
            final var value = factory.get();
            staticLengths(name, value);
            return value;
        }));
    }

    private static void namespace(Environment global, String name, Supplier<JsObject> factory, Intrinsics intrinsics) {
        define(global, name, () -> {
            final var value = factory.get();
            value.setProto(intrinsics.proto(Proto.OBJECT));
            return value;
        });
    }

    static LazyBuiltin group(Environment global, List<String> names, Consumer<GlobalSink> installer) {
        final var members = new HashMap<String, JsValue>();
        final var installed = new LazyBuiltin(() -> {
            installer.accept(members::put);
            return JsUndefined.getInstance();
        });
        for (final var name : names) {
            define(global, name, () -> {
                installed.get();
                return members.get(name);
            });
        }
        return installed;
    }
}
