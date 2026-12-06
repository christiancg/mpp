package org.ccg.mpp.simplejs.builtins;

import static org.ccg.mpp.simplejs.builtins.JsonBuiltins.EJSON;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.simplejs.builtins.web.WebApis;
import org.ccg.mpp.simplejs.host.FetchRequest;
import org.ccg.mpp.simplejs.host.FetchResponse;
import org.ccg.mpp.simplejs.host.FetchTarget;
import org.ccg.mpp.simplejs.host.HostAllowlist;
import org.ccg.mpp.simplejs.host.JdkNetworkAccess;
import org.ccg.mpp.simplejs.host.JdkNetworkAccess.NetworkException;
import org.ccg.mpp.simplejs.host.NetworkAccess;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.internal.EventLoop;
import org.ccg.mpp.simplejs.internal.GlobalSink;
import org.ccg.mpp.simplejs.internal.JsCoercion;
import org.ccg.mpp.simplejs.values.EJsonInterop;
import org.ccg.mpp.simplejs.values.JsArrayBuffer;
import org.ccg.mpp.simplejs.values.JsBoolean;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsNumber;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsString;
import org.ccg.mpp.simplejs.values.JsTypedArray;
import org.ccg.mpp.simplejs.values.JsValue;

public final class FetchBuiltins {
    private static final String HOST_NOT_ALLOWED = "fetch: host not allowed";
    private static final String TOO_LARGE = "fetch response exceeds maximum size";

    private FetchBuiltins() {
    }

    public static final List<String> NAMES = List.of("fetch");

    public static void install(GlobalSink global, EventLoop eventLoop, NetworkAccess network, ResourceLimits limits,
            Intrinsics intrinsics, InterpreterOps ops, WebApis web) {
        final var inFlight = new AtomicInteger();
        final var fetch = new JsNativeFunction("fetch",
                (_, args) -> fetch(eventLoop, network, limits, args, new Settlement(intrinsics, ops, web), inFlight));
        global.declareBuiltin("fetch", fetch);
    }

    private record Settlement(Intrinsics intrinsics, InterpreterOps ops, WebApis web) {
    }

    private static JsValue fetch(EventLoop eventLoop, NetworkAccess network, ResourceLimits limits, List<JsValue> args,
            Settlement settlement, AtomicInteger inFlight) {
        final var intrinsics = settlement.intrinsics();
        final var promise = new JsPromise(eventLoop);
        if (network == null || !limits.fetchEnabled()) {
            promise.reject(error("fetch is not available", intrinsics));
            return promise;
        }
        final var url = args.isEmpty() ? "undefined" : JsCoercion.toStr(args.getFirst(), settlement.ops());
        final var host = FetchTarget.host(url);
        if (host == null || !HostAllowlist.allows(limits.fetchHostAllowlist(), host)) {
            promise.reject(error(HOST_NOT_ALLOWED, intrinsics));
            return promise;
        }
        final var init = args.size() > 1 && args.get(1) instanceof JsObject object ? object : null;
        final FetchOptions options;
        try {
            options = FetchOptions.of(init, settlement.ops());
        } catch (FetchOptions.InvalidOption invalid) {
            promise.reject(error(invalid.getMessage(), intrinsics));
            return promise;
        }
        final var request = new FetchRequest(options.method(), url, options.headers(), options.body(),
                limits.fetchTimeoutMillis(), limits.maxResponseBytes(),
                HostAllowlist.listsExactly(limits.fetchHostAllowlist(), host), options.tls());
        if (inFlight.incrementAndGet() > limits.fetchMaxConcurrent()) {
            inFlight.decrementAndGet();
            promise.reject(error("fetch: too many concurrent requests", intrinsics));
            return promise;
        }
        runAsync(eventLoop, promise, network, request, settlement, inFlight);
        return promise;
    }

    private static void runAsync(EventLoop eventLoop, JsPromise promise, NetworkAccess network, FetchRequest request,
            Settlement settlement, AtomicInteger inFlight) {
        eventLoop.beginAsyncJob();
        Thread.ofVirtual().start(() -> {
            final var outcome = new FetchOutcome();
            try {
                perform(network, request, outcome);
            } finally {
                eventLoop.completeAsyncJob(() -> {
                    inFlight.decrementAndGet();
                    settle(promise, outcome, request.maxResponseBytes(), eventLoop, settlement);
                });
            }
        });
    }

    private static void perform(NetworkAccess network, FetchRequest request, FetchOutcome outcome) {
        final var timeout = request.timeoutMillis();
        if (timeout <= 0) {
            invoke(network, request, outcome);
            return;
        }
        final var worker = Thread.ofVirtual().start(() -> invoke(network, request, outcome));
        try {
            worker.join(timeout);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        if (worker.isAlive()) {
            worker.interrupt();
            outcome.timedOut = true;
        }
    }

    private static void invoke(NetworkAccess network, FetchRequest request, FetchOutcome outcome) {
        try {
            outcome.response = network.fetch(request);
        } catch (RuntimeException | OutOfMemoryError | StackOverflowError error) {
            outcome.error = error;
        }
    }

    private static void settle(JsPromise promise, FetchOutcome outcome, long maxResponseBytes, EventLoop eventLoop,
            Settlement settlement) {
        final var intrinsics = settlement.intrinsics();
        if (outcome.timedOut) {
            promise.reject(error("fetch timed out", intrinsics));
            return;
        }
        if (outcome.error instanceof NetworkException network && network.kind() != JdkNetworkAccess.Kind.FAILED) {
            promise.reject(
                    error(network.kind() == JdkNetworkAccess.Kind.BLOCKED ? HOST_NOT_ALLOWED : TOO_LARGE, intrinsics));
            return;
        }
        if (outcome.error != null || outcome.response == null) {
            promise.reject(error("fetch failed", intrinsics));
            return;
        }
        final var response = outcome.response;
        if (maxResponseBytes >= 0 && response.body().length > maxResponseBytes) {
            promise.reject(error(TOO_LARGE, intrinsics));
            return;
        }
        InterpreterOps.charge(settlement.ops(), response.body().length);
        promise.resolve(makeResponse(response, eventLoop, settlement));
    }

    private static JsObject makeResponse(FetchResponse response, EventLoop eventLoop, Settlement settlement) {
        final var result = new JsObject();
        final var status = response.status();
        final var body = new ResponseBody(response, settlement);
        result.set("ok", JsBoolean.of(status >= 200 && status < 300));
        result.set("status", new JsNumber(status));
        result.set("statusText", new JsString(response.statusText() == null ? "" : response.statusText()));
        result.set("headers", headerObject(response.headers()));
        result.set("text", new JsNativeFunction("text", (_, _) -> resolved(eventLoop, new JsString(body.text()))));
        result.set("json",
                new JsNativeFunction("json", (_, _) -> resolvedJson(eventLoop, body.text(), settlement.intrinsics())));
        result.set("arrayBuffer",
                new JsNativeFunction("arrayBuffer", (_, _) -> resolved(eventLoop, body.arrayBuffer())));
        result.set("bytes", new JsNativeFunction("bytes", (_, _) -> resolved(eventLoop, body.bytes())));
        result.set("blob", new JsNativeFunction("blob", (_, _) -> resolved(eventLoop,
                settlement.web().newBlob(response.body().clone(), contentType(response.headers())))));
        return result;
    }

    private static String contentType(Map<String, String> headers) {
        if (headers == null) {
            return "";
        }
        return headers.entrySet().stream().filter(entry -> entry.getKey().equalsIgnoreCase("content-type"))
                .map(Map.Entry::getValue).findFirst().orElse("");
    }

    private static JsValue resolved(EventLoop eventLoop, JsValue value) {
        final var promise = new JsPromise(eventLoop);
        promise.resolve(value);
        return promise;
    }

    private static final class ResponseBody {
        private final FetchResponse response;
        private final Settlement settlement;
        private String text;

        private ResponseBody(FetchResponse response, Settlement settlement) {
            this.response = response;
            this.settlement = settlement;
        }

        private String text() {
            if (text == null) {
                text = response.bodyText();
                InterpreterOps.chargeChars(settlement.ops(), text.length());
            }
            return text;
        }

        private JsArrayBuffer arrayBuffer() {
            final var bytes = response.body().clone();
            InterpreterOps.charge(settlement.ops(), bytes.length);
            return new JsArrayBuffer(bytes);
        }

        private JsTypedArray bytes() {
            final var buffer = arrayBuffer();
            final var view = new JsTypedArray(JsTypedArray.Kind.UINT8, buffer, 0, buffer.byteLength())
                    .withOps(settlement.ops());
            view.setProto(settlement.intrinsics().typedArrayProto(JsTypedArray.Kind.UINT8));
            return view;
        }
    }

    private static JsValue resolvedJson(EventLoop eventLoop, String body, Intrinsics intrinsics) {
        final var promise = new JsPromise(eventLoop);
        try {
            final var element = EJSON.fromJson("{\"v\":" + body + "}", JsonObject.class).get("v");
            promise.resolve(EJsonInterop.fromEjson(element));
        } catch (RuntimeException error) {
            promise.reject(error("invalid json response body", intrinsics));
        }
        return promise;
    }

    private static JsObject headerObject(Map<String, String> headers) {
        final var object = new JsObject();
        if (headers != null) {
            headers.forEach((key, value) -> object.set(key, new JsString(value)));
        }
        return object;
    }

    private static JsValue error(String message, Intrinsics intrinsics) {
        return intrinsics.makeError("TypeError", message);
    }

    private static final class FetchOutcome {
        private volatile FetchResponse response;
        private volatile Throwable error;
        private volatile boolean timedOut;
    }
}
