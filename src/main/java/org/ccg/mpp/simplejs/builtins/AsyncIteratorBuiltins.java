package org.ccg.mpp.simplejs.builtins;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg0;
import static org.ccg.mpp.simplejs.builtins.iterator.AsyncIteratorHelpers.drop;
import static org.ccg.mpp.simplejs.builtins.iterator.AsyncIteratorHelpers.filter;
import static org.ccg.mpp.simplejs.builtins.iterator.AsyncIteratorHelpers.find;
import static org.ccg.mpp.simplejs.builtins.iterator.AsyncIteratorHelpers.flatMap;
import static org.ccg.mpp.simplejs.builtins.iterator.AsyncIteratorHelpers.forEach;
import static org.ccg.mpp.simplejs.builtins.iterator.AsyncIteratorHelpers.map;
import static org.ccg.mpp.simplejs.builtins.iterator.AsyncIteratorHelpers.matchAll;
import static org.ccg.mpp.simplejs.builtins.iterator.AsyncIteratorHelpers.matchAny;
import static org.ccg.mpp.simplejs.builtins.iterator.AsyncIteratorHelpers.reduce;
import static org.ccg.mpp.simplejs.builtins.iterator.AsyncIteratorHelpers.take;
import static org.ccg.mpp.simplejs.builtins.iterator.AsyncIteratorHelpers.toArray;
import static org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils.isCallable;

import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import org.ccg.mpp.simplejs.builtins.iterator.AsyncDriver;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.SimpleJsRuntimeException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.EventLoop;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsSymbol;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class AsyncIteratorBuiltins {
    private static final List<String> HELPERS = List.of("map", "filter", "take", "drop", "flatMap", "reduce", "toArray",
            "forEach", "some", "every", "find");

    private static final Set<String> HELPER_NAMES = Set.copyOf(HELPERS);

    private AsyncIteratorBuiltins() {
    }

    public static boolean isHelperName(String name) {
        return HELPER_NAMES.contains(name);
    }

    public static JsNativeFunction create(InterpreterOps ops, EventLoop loop) {
        final var ctor = new JsNativeFunction("AsyncIterator", (_, _) -> {
            throw new TypeErrorException("Abstract class AsyncIterator not directly constructable");
        });
        final var prototype = new JsObject();
        prototype.deferSetup(target -> {
            for (final var name : HELPERS) {
                Intrinsics.defineHidden(target, name, helper(ops, loop, name));
            }
            target.setSymbol(JsSymbol.ASYNC_ITERATOR,
                    new JsNativeFunction("[Symbol.asyncIterator]", (thisArg, _) -> thisArg));
            target.setSymbolFlags(JsSymbol.ASYNC_ITERATOR, JsObject.PropertyFlags.HIDDEN);
            Intrinsics.installTag(target, "AsyncIterator");
            final var asyncDispose = new JsNativeFunction("[Symbol.asyncDispose]",
                    (thisArg, _) -> asyncDispose(ops, loop, thisArg));
            asyncDispose.setLength(0);
            target.setSymbol(JsSymbol.ASYNC_DISPOSE, asyncDispose);
            target.setSymbolFlags(JsSymbol.ASYNC_DISPOSE, JsObject.PropertyFlags.HIDDEN);
            target.defineValue("constructor", ctor);
            target.setFlags("constructor", JsObject.PropertyFlags.HIDDEN);
        });
        ctor.setProperty("prototype", prototype);
        ctor.setProperty("from", new JsNativeFunction("from", (_, args) -> getAsyncIterator(ops, loop, arg0(args))));
        ctor.setPrototype(prototype);
        ctor.markConstructor();
        return ctor;
    }

    public static JsNativeFunction helper(InterpreterOps ops, EventLoop loop, String name) {
        return new JsNativeFunction(name, (thisArg, args) -> dispatch(ops, loop, name, thisArg, args));
    }

    private static JsValue dispatch(InterpreterOps ops, EventLoop loop, String name, JsValue thisArg,
            List<JsValue> args) {
        final var source = new AsyncDriver(ops, loop, requireIterator(thisArg));
        return switch (name) {
            case "map" -> map(ops, loop, source, callback(args));
            case "filter" -> filter(ops, loop, source, callback(args));
            case "take" -> take(loop, source, limit(arg0(args)));
            case "drop" -> drop(loop, source, limit(arg0(args)));
            case "flatMap" -> flatMap(ops, loop, source, callback(args));
            case "reduce" -> reduce(ops, loop, source, callback(args), args);
            case "toArray" -> toArray(loop, source);
            case "forEach" -> forEach(ops, loop, source, callback(args));
            case "some" -> matchAny(ops, loop, source, callback(args));
            case "every" -> matchAll(ops, loop, source, callback(args));
            case "find" -> find(ops, loop, source, callback(args));
            default -> JsUndefined.getInstance();
        };
    }

    public static JsObject asyncIterator(Supplier<JsPromise> nextStep) {
        final var iterator = new JsObject();
        iterator.set("next", new JsNativeFunction("next", (_, _) -> nextStep.get()));
        iterator.setSymbol(JsSymbol.ASYNC_ITERATOR, new JsNativeFunction("[Symbol.asyncIterator]", (_, _) -> iterator));
        return iterator;
    }

    public static JsValue getAsyncIterator(InterpreterOps ops, EventLoop loop, JsValue value) {
        final var asyncIterFn = ops.getMember(value, JsSymbol.ASYNC_ITERATOR);
        if (isCallable(asyncIterFn)) {
            return ops.call(asyncIterFn, value, List.of());
        }
        final var syncIterFn = ops.getMember(value, JsSymbol.ITERATOR);
        if (isCallable(syncIterFn)) {
            return syncToAsync(ops, loop, ops.call(syncIterFn, value, List.of()));
        }
        return requireIterator(value);
    }

    public static JsValue syncToAsync(InterpreterOps ops, EventLoop loop, JsValue syncIterator) {
        final var closing = new AsyncDriver(ops, loop, syncIterator);
        final var wrapper = asyncIterator(() -> {
            final var out = new JsPromise(loop);
            final var nextFn = ops.getMember(syncIterator, new JsString("next"));
            if (!isCallable(nextFn)) {
                out.reject(InterpreterUtils.toErrorValue(new TypeErrorException("iterator.next is not a function"),
                        out.intrinsics()));
                return out;
            }
            guarded(out, () -> {
                final var result = ops.call(nextFn, syncIterator, List.of());
                if (JsCoercion.toBoolean(ops.getMember(result, new JsString("done")))) {
                    out.resolve(step(JsUndefined.getInstance(), true));
                } else {
                    toPromise(loop, ops.getMember(result, new JsString("value")))
                            .subscribe(value -> out.resolve(step(value, false)), reason -> {
                                closeAfterRejection(closing);
                                out.reject(reason);
                            });
                }
            });
            return out;
        });
        wrapper.set("return", new JsNativeFunction("return", (_, _) -> {
            closing.close();
            final var out = new JsPromise(loop);
            out.resolve(step(JsUndefined.getInstance(), true));
            return out;
        }));
        return wrapper;
    }

    private static void closeAfterRejection(AsyncDriver closing) {
        try {
            closing.close();
        } catch (SimpleJsRuntimeException ignored) {
        }
    }

    private static JsValue asyncDispose(InterpreterOps ops, EventLoop loop, JsValue receiver) {
        final var out = new JsPromise(loop);
        guarded(out, () -> {
            final var returnMethod = ops.getMember(receiver, new JsString("return"));
            if (returnMethod instanceof JsUndefined || returnMethod instanceof JsNull) {
                out.resolve(JsUndefined.getInstance());
                return;
            }
            if (!isCallable(returnMethod)) {
                throw new TypeErrorException("The iterator's 'return' property is not callable");
            }
            toPromise(loop, ops.call(returnMethod, receiver, List.of()))
                    .subscribe(_ -> out.resolve(JsUndefined.getInstance()), out::reject);
        });
        return out;
    }

    public static JsPromise toPromise(EventLoop loop, JsValue value) {
        final var promise = new JsPromise(loop);
        promise.resolve(value);
        return promise;
    }

    public static JsObject step(JsValue value, boolean done) {
        final var result = new JsObject();
        result.set("value", value == null ? JsUndefined.getInstance() : value);
        result.set("done", JsBoolean.of(done));
        return result;
    }

    public static void guarded(JsPromise out, Runnable body) {
        try {
            body.run();
        } catch (SimpleJsRuntimeException error) {
            out.reject(InterpreterUtils.toErrorValue(error, out.intrinsics()));
        }
    }

    public static JsValue requireIterator(JsValue value) {
        if (value instanceof JsUndefined || value == null) {
            throw new TypeErrorException("Async iterator helper called on non-iterator");
        }
        return value;
    }

    public static JsValue callback(List<JsValue> args) {
        final var fn = arg0(args);
        if (!isCallable(fn)) {
            throw new TypeErrorException("Async iterator helper callback is not a function");
        }
        return fn;
    }

    public static long limit(JsValue value) {
        final var number = JsCoercion.toNumber(value);
        if (Double.isNaN(number) || number < 0) {
            throw new RangeErrorException("Async iterator helper limit must be a non-negative number");
        }
        return (long) number;
    }

}
