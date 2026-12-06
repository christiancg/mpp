package org.ccg.mpp.simplejs.builtins.web;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.simplejs.builtins.web.UrlParser.State;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class UrlClass {
    private UrlClass() {
    }

    static NativeClass<UrlState> create(WebApis web) {
        final var url = new NativeClass<>("URL", 1, UrlState.class, web.intrinsics.objectProto, web.ops, args -> {
            final var parsed = parse(web, args);
            if (parsed == null) {
                throw new TypeErrorException("Invalid URL");
            }
            return linked(web, parsed);
        });
        url.accessor("href", state -> new JsString(state.href()), (state, value) -> {
            final var parsed = UrlParser.parse(JsCoercion.toStr(value, web.ops), null);
            if (parsed == null) {
                throw new TypeErrorException("Invalid URL");
            }
            state.assign(parsed);
            syncSearchParams(state);
        }).getter("origin", state -> new JsString(state.origin()))
                .accessor("protocol", state -> new JsString(state.scheme + ":"),
                        (state, value) -> UrlParser.setter(text(web, value) + ":", state, State.SCHEME_START))
                .accessor("username", state -> new JsString(state.username), (state, value) -> {
                    if (!state.cannotHaveCredentialsOrPort()) {
                        state.username = Percent.encode(text(web, value), Percent.USERINFO);
                    }
                }).accessor("password", state -> new JsString(state.password), (state, value) -> {
                    if (!state.cannotHaveCredentialsOrPort()) {
                        state.password = Percent.encode(text(web, value), Percent.USERINFO);
                    }
                }).accessor("host", state -> new JsString(state.hostWithPort()), (state, value) -> {
                    if (state.opaquePath == null) {
                        UrlParser.setter(text(web, value), state, State.HOST);
                    }
                }).accessor("hostname", state -> new JsString(state.host == null ? "" : state.host), (state, value) -> {
                    if (state.opaquePath == null) {
                        UrlParser.setter(text(web, value), state, State.HOSTNAME);
                    }
                })
                .accessor("port", state -> new JsString(state.port == null ? "" : state.port.toString()),
                        (state, value) -> setPort(state, text(web, value)))
                .accessor("pathname", state -> new JsString(state.pathname()), (state, value) -> {
                    if (state.opaquePath == null) {
                        final var path = state.path;
                        state.path = new ArrayList<>();
                        if (!UrlParser.setter(text(web, value), state, State.PATH_START)) {
                            state.path = path;
                        }
                    }
                })
                .accessor("search", state -> new JsString(nonEmpty("?", state.query)),
                        (state, value) -> setSearch(state, text(web, value)))
                .getter("searchParams", state -> state.searchParams.object)
                .accessor("hash", state -> new JsString(nonEmpty("#", state.fragment)),
                        (state, value) -> setHash(state, text(web, value)))
                .method("toString", 0, (state, _, _) -> new JsString(state.href()))
                .method("toJSON", 0, (state, _, _) -> new JsString(state.href()))
                .staticMethod("canParse", (_, args) -> JsBoolean.of(parse(web, args) != null))
                .staticMethod("parse", (_, args) -> {
                    final var parsed = parse(web, args);
                    return parsed == null ? JsNull.getInstance() : url.instance(linked(web, parsed));
                });
        return url;
    }

    private static UrlState parse(WebApis web, List<JsValue> args) {
        final var input = JsCoercion.toStr(arg(args, 0), web.ops);
        final var baseArg = arg(args, 1);
        UrlState base = null;
        if (!(baseArg instanceof JsUndefined)) {
            base = UrlParser.parse(JsCoercion.toStr(baseArg, web.ops), null);
            if (base == null) {
                return null;
            }
        }
        return UrlParser.parse(input, base);
    }

    private static UrlState linked(WebApis web, UrlState state) {
        final var params = SearchParams.parse(state.query);
        params.url = state;
        state.searchParams = params;
        params.object = web.searchParams().instance(params);
        return state;
    }

    private static void syncSearchParams(UrlState state) {
        if (state.searchParams != null) {
            state.searchParams.replace(state.query);
        }
    }

    private static void setPort(UrlState state, String value) {
        if (state.cannotHaveCredentialsOrPort()) {
            return;
        }
        if (value.isEmpty()) {
            state.port = null;
        } else {
            UrlParser.setter(value, state, State.PORT);
        }
    }

    private static void setSearch(UrlState state, String value) {
        if (value.isEmpty()) {
            state.query = null;
            syncSearchParams(state);
            return;
        }
        final var input = value.startsWith("?") ? value.substring(1) : value;
        final var previous = state.query;
        state.query = "";
        if (!UrlParser.setter(input, state, State.QUERY)) {
            state.query = previous;
        }
        syncSearchParams(state);
    }

    private static void setHash(UrlState state, String value) {
        if (value.isEmpty()) {
            state.fragment = null;
            return;
        }
        final var input = value.startsWith("#") ? value.substring(1) : value;
        final var previous = state.fragment;
        state.fragment = "";
        if (!UrlParser.setter(input, state, State.FRAGMENT)) {
            state.fragment = previous;
        }
    }

    private static String text(WebApis web, JsValue value) {
        return JsCoercion.toStr(value, web.ops);
    }

    private static String nonEmpty(String prefix, String value) {
        return value == null || value.isEmpty() ? "" : prefix + value;
    }
}
