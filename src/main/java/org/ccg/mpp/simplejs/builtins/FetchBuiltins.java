package org.ccg.mpp.simplejs.builtins;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.ccg.mpp.simplejs.builtins.web.AbortSignalState;
import org.ccg.mpp.simplejs.builtins.web.WebApis;
import org.ccg.mpp.simplejs.exceptions.TypeErrorException;
import org.ccg.mpp.simplejs.host.FetchRequest;
import org.ccg.mpp.simplejs.host.FetchStream;
import org.ccg.mpp.simplejs.host.FetchTarget;
import org.ccg.mpp.simplejs.host.HostAllowlist;
import org.ccg.mpp.simplejs.host.JdkNetworkAccess;
import org.ccg.mpp.simplejs.host.JdkNetworkAccess.NetworkException;
import org.ccg.mpp.simplejs.host.NetworkAccess;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.ScriptDoubles;
import org.ccg.mpp.simplejs.internal.EventLoop;
import org.ccg.mpp.simplejs.internal.GlobalSink;
import org.ccg.mpp.simplejs.values.JsNativeFunction;
import org.ccg.mpp.simplejs.values.JsObject;
import org.ccg.mpp.simplejs.values.JsPromise;
import org.ccg.mpp.simplejs.values.JsUndefined;
import org.ccg.mpp.simplejs.values.JsValue;

public final class FetchBuiltins {
    private static final String HOST_NOT_ALLOWED = "fetch: host not allowed";
    private static final String TOO_LARGE = "fetch response exceeds maximum size";

    private FetchBuiltins() {
    }

    public static final List<String> NAMES = List.of("fetch");

    public static void install(GlobalSink global, EventLoop eventLoop, NetworkAccess network, ResourceLimits limits,
            Intrinsics intrinsics, InterpreterOps ops, WebApis web, ScriptDoubles doubles) {
        final var inFlight = new AtomicInteger();
        final var settlement = new Settlement(intrinsics, ops, web);
        final var fetch = new JsNativeFunction("fetch",
                (_, args) -> doubles.fetchHandler() == null
                        ? fetch(eventLoop, network, limits, args, settlement, inFlight)
                        : fetchFromDouble(doubles.fetchHandler(), eventLoop, args, settlement));
        global.declareBuiltin("fetch", fetch);
    }

    private record Settlement(Intrinsics intrinsics, InterpreterOps ops, WebApis web) {
    }

    private static JsValue fetchFromDouble(JsValue dispatcher, EventLoop eventLoop, List<JsValue> args,
            Settlement settlement) {
        final var input = args.isEmpty() ? JsUndefined.getInstance() : args.getFirst();
        final var init = args.size() > 1 && args.get(1) instanceof JsObject object ? object : null;
        try {
            FetchOptions.of(input, init, settlement.ops(), settlement.web());
        } catch (FetchOptions.InvalidOption | TypeErrorException invalid) {
            final var promise = new JsPromise(eventLoop);
            promise.reject(error(invalid.getMessage(), settlement.intrinsics()));
            return promise;
        }
        return settlement.ops().call(dispatcher, JsUndefined.getInstance(), args);
    }

    private record Flight(JsPromise promise, AbortSignalState signal, Runnable onAbort, AtomicReference<Thread> worker,
            long deadlineNanos) {
    }

    private static JsValue fetch(EventLoop eventLoop, NetworkAccess network, ResourceLimits limits, List<JsValue> args,
            Settlement settlement, AtomicInteger inFlight) {
        final var intrinsics = settlement.intrinsics();
        final var promise = new JsPromise(eventLoop);
        if (network == null || !limits.fetchEnabled()) {
            promise.reject(error("fetch is not available here", intrinsics));
            return promise;
        }
        final var input = args.isEmpty() ? JsUndefined.getInstance() : args.getFirst();
        final var init = args.size() > 1 && args.get(1) instanceof JsObject object ? object : null;
        final FetchOptions options;
        try {
            options = FetchOptions.of(input, init, settlement.ops(), settlement.web());
        } catch (FetchOptions.InvalidOption | TypeErrorException invalid) {
            promise.reject(error(invalid.getMessage(), intrinsics));
            return promise;
        }
        final var host = FetchTarget.host(options.url());
        if (host == null || !HostAllowlist.allows(limits.fetchHostAllowlist(), host)) {
            promise.reject(error(HOST_NOT_ALLOWED, intrinsics));
            return promise;
        }
        if (options.signal() != null && options.signal().isAborted()) {
            promise.reject(options.signal().getReason());
            return promise;
        }
        final var request = new FetchRequest(options.method(), options.url(), options.headers(), options.body(),
                limits.fetchTimeoutMillis(), limits.maxResponseBytes(),
                HostAllowlist.listsExactly(limits.fetchHostAllowlist(), host), options.tls(), options.bodyStream());
        if (inFlight.incrementAndGet() > limits.fetchMaxConcurrent()) {
            inFlight.decrementAndGet();
            promise.reject(error("fetch: too many concurrent requests", intrinsics));
            return promise;
        }
        final var deadline = request.timeoutMillis() > 0
                ? System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(request.timeoutMillis())
                : -1;
        runAsync(eventLoop, flight(promise, options.signal(), deadline), network, request, settlement, inFlight);
        return promise;
    }

    private static Flight flight(JsPromise promise, AbortSignalState signal, long deadlineNanos) {
        final var worker = new AtomicReference<Thread>();
        if (signal == null) {
            return new Flight(promise, null, null, worker, deadlineNanos);
        }
        final Runnable onAbort = () -> {
            promise.reject(signal.getReason());
            final var running = worker.get();
            if (running != null) {
                running.interrupt();
            }
        };
        signal.onAbort(onAbort);
        return new Flight(promise, signal, onAbort, worker, deadlineNanos);
    }

    private static void runAsync(EventLoop eventLoop, Flight flight, NetworkAccess network, FetchRequest request,
            Settlement settlement, AtomicInteger inFlight) {
        eventLoop.beginAsyncJob();
        Thread.ofVirtual().start(() -> {
            final var outcome = new FetchOutcome();
            try {
                perform(network, request, outcome, flight.worker());
            } finally {
                eventLoop.completeAsyncJob(() -> {
                    inFlight.decrementAndGet();
                    if (flight.signal() != null) {
                        flight.signal().forget(flight.onAbort());
                    }
                    if (flight.promise().getState() == JsPromise.State.PENDING) {
                        settle(flight, outcome, request, settlement);
                    } else if (outcome.stream != null) {
                        outcome.stream.onClose().run();
                    }
                });
            }
        });
    }

    private static void perform(NetworkAccess network, FetchRequest request, FetchOutcome outcome,
            AtomicReference<Thread> running) {
        final var timeout = request.timeoutMillis();
        if (timeout <= 0) {
            invoke(network, request, outcome, running);
            return;
        }
        final var worker = Thread.ofVirtual().start(() -> invoke(network, request, outcome, running));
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

    private static void invoke(NetworkAccess network, FetchRequest request, FetchOutcome outcome,
            AtomicReference<Thread> running) {
        running.set(Thread.currentThread());
        try {
            outcome.stream = network.open(request);
        } catch (RuntimeException | OutOfMemoryError | StackOverflowError error) {
            outcome.error = error;
        } finally {
            running.set(null);
        }
    }

    private static void settle(Flight flight, FetchOutcome outcome, FetchRequest request, Settlement settlement) {
        final var promise = flight.promise();
        final var intrinsics = settlement.intrinsics();
        if (outcome.timedOut) {
            if (outcome.stream != null) {
                outcome.stream.onClose().run();
            }
            promise.reject(error("fetch timed out", intrinsics));
            return;
        }
        if (outcome.error instanceof NetworkException network && network.kind() != JdkNetworkAccess.Kind.FAILED) {
            promise.reject(
                    error(network.kind() == JdkNetworkAccess.Kind.BLOCKED ? HOST_NOT_ALLOWED : TOO_LARGE, intrinsics));
            return;
        }
        if (outcome.error != null || outcome.stream == null) {
            promise.reject(error("fetch failed", intrinsics));
            return;
        }
        final FetchStream stream = outcome.stream;
        promise.resolve(settlement.web().streamedResponse(stream.status(), stream.statusText(), stream.headers(),
                stream, request.url(), flight.deadlineNanos(), request.maxResponseBytes(), flight.signal()));
    }

    private static JsValue error(String message, Intrinsics intrinsics) {
        return intrinsics.makeError("TypeError", message);
    }

    private static final class FetchOutcome {
        private volatile FetchStream stream;
        private volatile Throwable error;
        private volatile boolean timedOut;
    }
}
