package org.ccg.mpp.simplejs.builtins.web;

import static org.ccg.mpp.simplejs.builtins.BuiltinArgs.arg;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.ccg.mpp.simplejs.builtins.Proto;
import org.ccg.mpp.simplejs.builtins.json.JsonStringify;
import org.ccg.mpp.simplejs.exceptions.JsThrowException;
import org.ccg.mpp.simplejs.exceptions.RangeErrorException;
import org.ccg.mpp.simplejs.exceptions.SimpleJsRuntimeException;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.internal.interpreter.InterpreterUtils;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNull;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

final class FetchClasses {
    private static final Set<String> NORMALIZED = Set.of("DELETE", "GET", "HEAD", "OPTIONS", "POST", "PUT", "PATCH");
    private static final Set<String> FORBIDDEN = Set.of("CONNECT", "TRACE", "TRACK");
    private static final Set<String> REDIRECTS = Set.of("follow", "error", "manual");
    private static final Set<Integer> NULL_BODY = Set.of(101, 103, 204, 205, 304);
    private static final Set<Integer> REDIRECT_STATUS = Set.of(301, 302, 303, 307, 308);
    private static final String CONTENT_TYPE = "content-type";
    private static final String CONSUMED = "Body is unusable: Body has already been consumed.";

    private FetchClasses() {
    }

    static NativeClass<RequestState> request(WebApis web) {
        final var request = new NativeClass<>("Request", 1, RequestState.class, web.getIntrinsics().proto(Proto.OBJECT),
                web.getOps(), args -> newRequest(web, arg(args, 0), arg(args, 1)));
        request.getter("url", state -> new JsString(state.getUrl()))
                .getter("method", state -> new JsString(state.getMethod()))
                .getter("headers", state -> headersObject(web, state))
                .getter("redirect", state -> new JsString(state.getRedirect()))
                .getter("duplex", _ -> new JsString("half")).getter("signal", RequestState::getSignal)
                .getter("cache", _ -> new JsString("default")).getter("credentials", _ -> new JsString("same-origin"))
                .getter("destination", _ -> new JsString("")).getter("integrity", _ -> new JsString(""))
                .getter("keepalive", _ -> JsBoolean.FALSE).getter("mode", _ -> new JsString("cors"))
                .getter("referrer", _ -> new JsString("about:client")).getter("referrerPolicy", _ -> new JsString(""))
                .method("clone", 0, (state, _, _) -> {
                    unusable(web, state);
                    final var copy = state.copy();
                    teeInto(web, state, copy);
                    return request.instance(copy);
                });
        installBody(web, request);
        return request;
    }

    static NativeClass<ResponseState> response(WebApis web) {
        final var response = new NativeClass<>("Response", 0, ResponseState.class,
                web.getIntrinsics().proto(Proto.OBJECT), web.getOps(),
                args -> newResponse(web, arg(args, 0), arg(args, 1)));
        response.getter("type", state -> new JsString(state.getType()))
                .getter("url", state -> new JsString(state.getUrl())).getter("redirected", _ -> JsBoolean.FALSE)
                .getter("status", state -> new JsNumber(state.getStatus()))
                .getter("ok", state -> JsBoolean.of(state.isOk()))
                .getter("statusText", state -> new JsString(state.getStatusText()))
                .getter("headers", state -> headersObject(web, state)).method("clone", 0, (state, _, _) -> {
                    unusable(web, state);
                    final var copy = state.copy();
                    teeInto(web, state, copy);
                    return response.instance(copy);
                }).staticMethod("error", 0, (_, _) -> {
                    final var state = new ResponseState();
                    state.setStatus(0);
                    state.setType("error");
                    state.getHeaders().markImmutable();
                    return response.instance(state);
                }).staticMethod("redirect", (_, args) -> response.instance(redirect(web, args)))
                .staticMethod("json", (_, args) -> response.instance(json(web, args)));
        installBody(web, response);
        return response;
    }

    static JsObject streamed(WebApis web, int status, String statusText, Map<String, String> headers,
            java.nio.charset.Charset charset, String url, NetworkBody body) {
        final var state = new ResponseState();
        state.setStatus(status);
        state.setStatusText(statusText == null ? "" : statusText);
        state.setType("basic");
        state.setUrl(url);
        state.setCharset(charset);
        if (headers != null) {
            headers.forEach((name, value) -> state.getHeaders().appendTrusted(name.toLowerCase(Locale.ROOT), value));
        }
        state.getHeaders().markImmutable();
        if (!NULL_BODY.contains(status)) {
            state.setStream(web.pulledByteStream(body));
            state.setNetworkBody(body);
        }
        return web.response().instance(state);
    }

    private static JsObject headersObject(WebApis web, BodyState state) {
        if (state.getHeadersObject() == null) {
            state.setHeadersObject(web.headers().instance(state.getHeaders()));
        }
        return state.getHeadersObject();
    }

    private static void unusable(WebApis web, BodyState state) {
        if (isUnusable(web, state)) {
            throw new TypeErrorException(CONSUMED);
        }
    }

    private static boolean isUnusable(WebApis web, BodyState state) {
        final var stream = state.getStream();
        if (stream == null) {
            return state.isUsed();
        }
        final var status = web.streamStatus(stream);
        return status != null && status.unusable();
    }

    private static boolean isDisturbed(WebApis web, BodyState state) {
        final var stream = state.getStream();
        if (stream == null) {
            return state.isUsed();
        }
        final var status = web.streamStatus(stream);
        return status != null && status.disturbed();
    }

    private static void teeInto(WebApis web, BodyState state, BodyState copy) {
        final var stream = state.getStream();
        if (stream != null) {
            final var branches = web.teeStream(stream);
            state.setStream((JsObject) branches.get(0));
            copy.setStream((JsObject) branches.get(1));
        }
    }

    private static JsValue bodyStream(WebApis web, BodyState state) {
        if (state.getStream() == null) {
            final var bytes = state.getBody();
            if (bytes == null) {
                return JsNull.getInstance();
            }
            state.setStream(state.isUsed() ? web.consumedByteStream() : web.byteStream(bytes, false));
        }
        return state.getStream();
    }

    private static RequestState newRequest(WebApis web, JsValue input, JsValue init) {
        final var base = NativeClass.stateOf(input, RequestState.class);
        final RequestState state;
        if (base != null) {
            if (!(init instanceof JsObject options && !(member(web, options, "body") instanceof JsUndefined))) {
                unusable(web, base);
            }
            state = base.copy();
        } else {
            state = new RequestState();
            final var text = JsCoercion.toStr(input, web.getOps());
            final var parsed = UrlParser.parse(text, null);
            if (parsed == null) {
                throw new TypeErrorException("Failed to parse URL from " + text);
            }
            if (!parsed.getUsername().isEmpty() || !parsed.getPassword().isEmpty()) {
                throw new TypeErrorException(
                        "Request cannot be constructed from a URL that includes credentials: " + text);
            }
            state.setUrl(parsed.href());
        }
        requireDictionary(init, "RequestInit");
        if (init instanceof JsObject options) {
            applyRequestInit(web, state, options);
        }
        if (state.hasBody() && ("GET".equals(state.getMethod()) || "HEAD".equals(state.getMethod()))) {
            throw new TypeErrorException("Request with GET/HEAD method cannot have body.");
        }
        if (state.getSignal() == null) {
            state.setSignal(web.newSignal());
        }
        return state;
    }

    private static void applyRequestInit(WebApis web, RequestState state, JsObject options) {
        final var method = member(web, options, "method");
        if (!(method instanceof JsUndefined)) {
            state.setMethod(method(JsCoercion.toStr(method, web.getOps())));
        }
        final var headers = member(web, options, "headers");
        if (!(headers instanceof JsUndefined)) {
            state.setHeaders(HeadersClass.from(web, headers));
        }
        final var body = member(web, options, "body");
        if (!(body instanceof JsUndefined)) {
            setBody(web, state, body);
            if (state.getStream() != null) {
                final var duplex = member(web, options, "duplex");
                if (duplex instanceof JsUndefined) {
                    throw new TypeErrorException("RequestInit: duplex option is required when sending a body.");
                }
                if (!"half".equals(JsCoercion.toStr(duplex, web.getOps()))) {
                    throw new TypeErrorException("RequestInit: duplex must be 'half'");
                }
            }
        }
        final var signal = member(web, options, "signal");
        if (signal instanceof JsNull) {
            state.setSignal(null);
        } else if (!(signal instanceof JsUndefined)) {
            if (NativeClass.stateOf(signal, AbortSignalState.class) == null) {
                throw new TypeErrorException("Request: signal must be an AbortSignal");
            }
            state.setSignal((JsObject) signal);
        }
        final var redirect = member(web, options, "redirect");
        if (!(redirect instanceof JsUndefined)) {
            final var mode = JsCoercion.toStr(redirect, web.getOps());
            if (!REDIRECTS.contains(mode)) {
                throw new TypeErrorException("Request: redirect must be follow, error or manual");
            }
            state.setRedirect(mode);
        }
    }

    static String method(String raw) {
        HeadersState.name(raw);
        final var upper = raw.toUpperCase(Locale.ROOT);
        if (FORBIDDEN.contains(upper)) {
            throw new TypeErrorException("'" + raw + "' HTTP method is unsupported.");
        }
        return NORMALIZED.contains(upper) ? upper : raw;
    }

    private static void setBody(WebApis web, BodyState state, JsValue body) {
        final var status = web.streamStatus(body);
        if (status != null) {
            if (status.unusable()) {
                throw new TypeErrorException("The ReadableStream body is locked or has been read from");
            }
            state.setStream((JsObject) body);
            return;
        }
        final var extracted = BodyInit.extract(body, web.getOps());
        state.setBody(extracted == null ? null : extracted.bytes());
        if (extracted != null) {
            web.getOps().charge(extracted.bytes().length);
            if (extracted.contentType() != null && !state.getHeaders().has(CONTENT_TYPE)) {
                state.getHeaders().appendTrusted(CONTENT_TYPE, extracted.contentType());
            }
        }
    }

    private static void requireDictionary(JsValue init, String type) {
        if (!(init instanceof JsUndefined) && !(init instanceof JsNull) && !JsCoercion.isObject(init)) {
            throw new TypeErrorException("The provided value is not of type '" + type + "'.");
        }
    }

    private static ResponseState newResponse(WebApis web, JsValue body, JsValue init) {
        requireDictionary(init, "ResponseInit");
        final var state = new ResponseState();
        if (init instanceof JsObject options) {
            final var status = member(web, options, "status");
            if (!(status instanceof JsUndefined)) {
                final var number = JsCoercion.toNumber(status, web.getOps());
                if (number != Math.rint(number) || number < 200 || number > 599) {
                    throw new RangeErrorException("init.status must be an integer in the range of 200 to 599");
                }
                state.setStatus((int) number);
            }
            final var statusText = member(web, options, "statusText");
            if (!(statusText instanceof JsUndefined)) {
                final var text = JsCoercion.toStr(statusText, web.getOps());
                if (!text.matches("[\\t\\x20-\\x7E\\x80-\\xFF]*")) {
                    throw new TypeErrorException("Invalid statusText");
                }
                state.setStatusText(text);
            }
            final var headers = member(web, options, "headers");
            if (!(headers instanceof JsUndefined)) {
                state.setHeaders(HeadersClass.from(web, headers));
            }
        }
        if (!(body instanceof JsUndefined) && !(body instanceof JsNull)) {
            if (NULL_BODY.contains(state.getStatus())) {
                throw new TypeErrorException("Response with null body status cannot have body");
            }
            setBody(web, state, body);
        }
        return state;
    }

    private static ResponseState redirect(WebApis web, List<JsValue> args) {
        final var text = JsCoercion.toStr(arg(args, 0), web.getOps());
        final var parsed = UrlParser.parse(text, null);
        if (parsed == null) {
            throw new TypeErrorException("Failed to parse URL from " + text);
        }
        final var status = arg(args, 1) instanceof JsUndefined
                ? 302
                : (int) JsCoercion.toNumber(arg(args, 1), web.getOps());
        if (!REDIRECT_STATUS.contains(status)) {
            throw new RangeErrorException("Invalid status code " + status + ": expected 301, 302, 303, 307 or 308");
        }
        final var state = new ResponseState();
        state.setStatus(status);
        state.getHeaders().appendTrusted("location", parsed.href());
        state.getHeaders().markImmutable();
        return state;
    }

    private static ResponseState json(WebApis web, List<JsValue> args) {
        final var text = JsonStringify.stringify(List.of(arg(args, 0)), web.getOps(), web.getInvoker(),
                web.getIntrinsics().proto(Proto.OBJECT));
        if (text instanceof JsUndefined) {
            throw new TypeErrorException("Value is not JSON serializable");
        }
        final var state = newResponse(web, JsNull.getInstance(), arg(args, 1));
        if (NULL_BODY.contains(state.getStatus())) {
            throw new TypeErrorException("Response with null body status cannot have body");
        }
        final var bytes = TextCodecs.utf8(JsCoercion.toStr(text, web.getOps()));
        web.getOps().charge(bytes.length);
        state.setBody(bytes);
        if (!state.getHeaders().has(CONTENT_TYPE)) {
            state.getHeaders().appendTrusted(CONTENT_TYPE, "application/json");
        }
        return state;
    }

    private static JsValue member(WebApis web, JsObject options, String name) {
        return web.getOps().getMember(options, new JsString(name));
    }

    private static <S extends BodyState> void installBody(WebApis web, NativeClass<S> owner) {
        owner.getter("body", state -> bodyStream(web, state))
                .getter("bodyUsed", state -> JsBoolean.of(isDisturbed(web, state)))
                .method("text", 0,
                        (state, _, _) -> consume(web, state, bytes -> new JsString(decode(web, state, bytes))))
                .method("json", 0,
                        (state, _, _) -> consume(web, state, bytes -> web.jsonParse(decode(web, state, bytes))))
                .method("arrayBuffer", 0, (state, _, _) -> consume(web, state, web::arrayBuffer))
                .method("bytes", 0, (state, _, _) -> consume(web, state, bytes -> web.uint8(bytes.clone())))
                .method("blob", 0,
                        (state, _, _) -> consume(web, state, bytes -> web.newBlob(bytes.clone(), contentType(state))))
                .method("formData", 0, (state, _, _) -> consume(web, state, bytes -> formData(web, state, bytes)));
    }

    private static String contentType(BodyState state) {
        final var type = state.getHeaders().get(CONTENT_TYPE);
        return type == null ? "" : type;
    }

    private static String decode(WebApis web, BodyState state, byte[] bytes) {
        final var text = new String(bytes, state.getCharset());
        web.getOps().charge(text.length() * 2L);
        return text;
    }

    private static JsValue formData(WebApis web, BodyState state, byte[] bytes) {
        final var type = contentType(state).toLowerCase(Locale.ROOT);
        if (type.startsWith("multipart/form-data")) {
            final var boundary = MultipartParser.boundary(contentType(state));
            if (boundary == null) {
                throw new TypeErrorException("Could not parse content as FormData.");
            }
            return web.formData().instance(MultipartParser.parse(bytes, boundary));
        }
        if (type.startsWith("application/x-www-form-urlencoded")) {
            final var form = new FormDataState();
            for (final var pair : SearchParams.parse(new String(bytes, StandardCharsets.UTF_8)).pairs()) {
                form.append(new FormDataState.Entry(pair[0], pair[1], null));
            }
            return web.formData().instance(form);
        }
        throw new TypeErrorException("Could not parse content as FormData.");
    }

    private static JsValue consume(WebApis web, BodyState state, Function<byte[], JsValue> read) {
        final var promise = new JsPromise(web.getEventLoop());
        if (isUnusable(web, state)) {
            promise.reject(web.getIntrinsics().makeError("TypeError", CONSUMED));
            return promise;
        }
        final var stream = state.getStream();
        if (stream != null) {
            if (state.getNetworkBody() != null) {
                state.getNetworkBody().capForFullRead();
            }
            web.readAllBytes(stream).subscribe(bytes -> settle(web, promise, read, WebApis.bufferSource(bytes)),
                    promise::reject);
            return promise;
        }
        settle(web, promise, read, state.consume());
        return promise;
    }

    private static void settle(WebApis web, JsPromise promise, Function<byte[], JsValue> read, byte[] bytes) {
        try {
            promise.resolve(read.apply(bytes));
        } catch (JsThrowException thrown) {
            promise.reject(thrown.getValue());
        } catch (SimpleJsRuntimeException invalid) {
            promise.reject(InterpreterUtils.toErrorValue(invalid, web.getIntrinsics()));
        }
    }
}
