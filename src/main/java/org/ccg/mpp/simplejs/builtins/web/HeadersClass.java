package org.ccg.mpp.simplejs.builtins.web;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;
import static org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils.isCallable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.ccg.mpp.simplejs.builtins.JsIterators;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsSymbol;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class HeadersClass {
    private HeadersClass() {
    }

    static NativeClass<HeadersState> create(WebApis web) {
        return new NativeClass<>("Headers", 0, HeadersState.class, web.getIntrinsics().proto(Proto.OBJECT),
                web.getOps(), args -> from(web, arg(args, 0))).method("append", 2, (headers, _, args) -> {
                    headers.append(text(web, args, 0), text(web, args, 1));
                    return JsUndefined.getInstance();
                }).method("delete", 1, (headers, _, args) -> {
                    headers.delete(text(web, args, 0));
                    return JsUndefined.getInstance();
                }).method("get", 1, (headers, _, args) -> {
                    final var value = headers.get(text(web, args, 0));
                    return value == null ? JsNull.getInstance() : new JsString(value);
                }).method("getSetCookie", 0, (headers, _, _) -> strings(headers.getSetCookie()))
                .method("has", 1, (headers, _, args) -> JsBoolean.of(headers.has(text(web, args, 0))))
                .method("set", 2, (headers, _, args) -> {
                    headers.set(text(web, args, 0), text(web, args, 1));
                    return JsUndefined.getInstance();
                }).method("forEach", 1, (headers, self, args) -> {
                    if (!isCallable(arg(args, 0))) {
                        throw new TypeErrorException("Headers.forEach expects a function");
                    }
                    for (final var entry : headers.sortedAndCombined()) {
                        web.getInvoker().call(arg(args, 0), arg(args, 1),
                                List.of(new JsString(entry[1]), new JsString(entry[0]), self));
                    }
                    return JsUndefined.getInstance();
                }).method("keys", 0, (headers, _, _) -> iterator(web, headers, entry -> new JsString(entry[0])))
                .method("values", 0, (headers, _, _) -> iterator(web, headers, entry -> new JsString(entry[1])))
                .method("entries", 0, (headers, _, _) -> iterator(web, headers,
                        entry -> new JsArray(new ArrayList<>(List.of(new JsString(entry[0]), new JsString(entry[1]))))))
                .entriesAreTheIterator();
    }

    static HeadersState from(WebApis web, JsValue init) {
        final var headers = new HeadersState();
        if (init instanceof JsUndefined) {
            return headers;
        }
        if (init instanceof JsNull) {
            throw new TypeErrorException("The provided value is not of type 'HeadersInit'.");
        }
        final var existing = NativeClass.stateOf(init, HeadersState.class);
        if (existing != null) {
            return existing.copy();
        }
        if (!JsCoercion.isObject(init)) {
            throw new TypeErrorException("Headers expects a Headers object, a record or a list of pairs");
        }
        if (isCallable(web.getOps().getMember(init, JsSymbol.ITERATOR))) {
            for (final var entry : web.getIterables().drain(init)) {
                final var pair = web.getIterables().drain(entry);
                if (pair.size() != 2) {
                    throw new TypeErrorException("Headers: each pair must have exactly two items");
                }
                headers.append(JsCoercion.toStr(pair.get(0), web.getOps()),
                        JsCoercion.toStr(pair.get(1), web.getOps()));
            }
            return headers;
        }
        for (final var key : web.getOps().ownKeys(init)) {
            if (key instanceof JsString name) {
                headers.append(name.getValue(), JsCoercion.toStr(web.getOps().getMember(init, name), web.getOps()));
            }
        }
        return headers;
    }

    private static String text(WebApis web, List<JsValue> args, int index) {
        return JsCoercion.toStr(arg(args, index), web.getOps());
    }

    private static JsArray strings(List<String> values) {
        final var items = new ArrayList<JsValue>(values.size());
        values.forEach(value -> items.add(new JsString(value)));
        return new JsArray(items);
    }

    private static JsValue iterator(WebApis web, HeadersState headers, Function<String[], JsValue> map) {
        final var snapshot = headers.sortedAndCombined();
        final var iterator = JsIterators.lazy(index -> index < snapshot.size() ? map.apply(snapshot.get(index)) : null);
        return JsIterators.linkPrototype(iterator, web.headersIterator());
    }
}
