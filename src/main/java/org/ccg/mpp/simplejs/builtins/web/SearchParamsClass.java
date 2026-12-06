package org.ccg.mpp.simplejs.builtins.web;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;
import static org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils.isCallable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.ccg.mpp.simplejs.builtins.JsIterators;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsArray;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsSymbol;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class SearchParamsClass {
    private SearchParamsClass() {
    }

    static NativeClass<SearchParams> create(WebApis web) {
        return new NativeClass<>("URLSearchParams", 0, SearchParams.class, web.intrinsics.objectProto, web.ops,
                args -> initial(web, arg(args, 0))).getter("size", params -> new JsNumber(params.list.size()))
                .method("append", 2, (params, _, args) -> {
                    params.append(text(web, args, 0), text(web, args, 1));
                    return JsUndefined.getInstance();
                }).method("delete", 1, (params, _, args) -> {
                    params.delete(text(web, args, 0), optionalValue(web, args));
                    return JsUndefined.getInstance();
                }).method("get", 1, (params, _, args) -> {
                    final var value = params.get(text(web, args, 0));
                    return value == null ? JsNull.getInstance() : new JsString(value);
                }).method("getAll", 1, (params, _, args) -> strings(params.getAll(text(web, args, 0))))
                .method("has", 1,
                        (params, _, args) -> JsBoolean.of(params.has(text(web, args, 0), optionalValue(web, args))))
                .method("set", 2, (params, _, args) -> {
                    params.set(text(web, args, 0), text(web, args, 1));
                    return JsUndefined.getInstance();
                }).method("sort", 0, (params, _, _) -> {
                    params.sort();
                    return JsUndefined.getInstance();
                }).method("forEach", 1, (params, self, args) -> forEach(web, params, self, args))
                .method("keys", 0, (params, _, _) -> iterator(web, params, pair -> new JsString(pair[0])))
                .method("values", 0, (params, _, _) -> iterator(web, params, pair -> new JsString(pair[1])))
                .method("entries", 0, (params, _, _) -> iterator(web, params, SearchParamsClass::pair))
                .method("toString", 0, (params, _, _) -> new JsString(params.serialize())).entriesAreTheIterator();
    }

    private static SearchParams initial(WebApis web, JsValue init) {
        if (init instanceof JsUndefined || init instanceof JsNull) {
            return new SearchParams();
        }
        if (!JsCoercion.isObject(init)) {
            final var text = JsCoercion.toStr(init, web.ops);
            return SearchParams.parse(text.startsWith("?") ? text.substring(1) : text);
        }
        final var params = new SearchParams();
        if (isCallable(web.ops.getMember(init, JsSymbol.ITERATOR))) {
            for (final var entry : web.iterables.drain(init)) {
                final var pair = web.iterables.drain(entry);
                if (pair.size() != 2) {
                    throw new TypeErrorException("URLSearchParams: each pair must have exactly two items");
                }
                params.list.add(
                        new String[]{JsCoercion.toStr(pair.get(0), web.ops), JsCoercion.toStr(pair.get(1), web.ops)});
            }
            return params;
        }
        for (final var key : web.ops.ownKeys(init)) {
            if (key instanceof JsString name) {
                params.list
                        .add(new String[]{name.getValue(), JsCoercion.toStr(web.ops.getMember(init, name), web.ops)});
            }
        }
        return params;
    }

    private static String text(WebApis web, List<JsValue> args, int index) {
        return JsCoercion.toStr(arg(args, index), web.ops);
    }

    private static String optionalValue(WebApis web, List<JsValue> args) {
        return arg(args, 1) instanceof JsUndefined ? null : text(web, args, 1);
    }

    private static JsArray strings(List<String> values) {
        final var items = new ArrayList<JsValue>(values.size());
        values.forEach(value -> items.add(new JsString(value)));
        return new JsArray(items);
    }

    private static JsValue pair(String[] pair) {
        return new JsArray(new ArrayList<>(List.of(new JsString(pair[0]), new JsString(pair[1]))));
    }

    private static JsValue forEach(WebApis web, SearchParams params, JsObject self, List<JsValue> args) {
        final var callback = arg(args, 0);
        if (!isCallable(callback)) {
            throw new TypeErrorException("URLSearchParams.forEach expects a function");
        }
        var index = 0;
        while (index < params.list.size()) {
            final var pair = params.list.get(index++);
            web.invoker.call(callback, arg(args, 1), List.of(new JsString(pair[1]), new JsString(pair[0]), self));
        }
        return JsUndefined.getInstance();
    }

    private static JsValue iterator(WebApis web, SearchParams params, Function<String[], JsValue> map) {
        final var iterator = JsIterators
                .lazy(index -> index < params.list.size() ? map.apply(params.list.get(index)) : null);
        return JsIterators.linkPrototype(iterator, web.searchParamsIterator());
    }
}
