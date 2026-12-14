package org.ccg.mpp.unit.simplejs.internal;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.simplejs.ScriptService;
import org.ccg.mpp.simplejs.SimpleJs;
import org.ccg.mpp.simplejs.exceptions.ScriptCallableException;
import org.ccg.mpp.simplejs.host.CancellationToken;
import org.ccg.mpp.simplejs.host.HostBindings;
import org.ccg.mpp.simplejs.host.ProjectAccess;
import org.ccg.mpp.simplejs.host.ResourceLimits;
import org.ccg.mpp.simplejs.host.SecretRedaction;
import org.ccg.mpp.simplejs.host.ServiceLimits;
import org.ccg.mpp.simplejs.host.SocketAccess;

final class ServiceHarness {
    static final long WAIT_SECONDS = 20;
    static final String LEAKED_SECRET = "sk_live_service_secret_4242";
    private static final String LEAKING_SOURCE = "export function leak() { throw new Error(\"charge failed with "
            + LEAKED_SECRET + "\"); }";
    private static final int MASKED_LOG_LINE_CHARS = 30;
    private static final SimpleJs SIMPLE_JS = new SimpleJs();

    private final ScriptService service;
    private final Thread loop;
    private final AtomicReference<Throwable> failure;
    private final List<String> console;
    private final AtomicBoolean cancelled;

    private ServiceHarness(ScriptService service, Thread loop, AtomicReference<Throwable> failure, List<String> console,
            AtomicBoolean cancelled) {
        this.service = service;
        this.loop = loop;
        this.failure = failure;
        this.console = console;
        this.cancelled = cancelled;
    }

    record ServingHost(ResourceLimits limits, Consumer<String> console, SocketAccess sockets,
            CancellationToken cancellation, SecretRedaction redaction) implements HostBindings {
        @Override
        public JsonObject args() {
            return new JsonObject();
        }

        @Override
        public ProjectAccess project() {
            return null;
        }

        @Override
        public boolean serves() {
            return true;
        }
    }

    static ServiceLimits limits(long instructions, long timeoutMillis, long memoryBytes) {
        return new ServiceLimits(instructions, timeoutMillis, memoryBytes);
    }

    static ServiceHarness start(String source, ServiceLimits limits) throws Exception {
        return start(source, limits, null);
    }

    static ServiceHarness start(String source, ServiceLimits limits, SocketAccess sockets) throws Exception {
        return start(source, limits.applyTo(new ResourceLimits(-1, -1, -1, true)), limits, sockets, null);
    }

    static ServiceHarness startLeakingASecret(ServiceLimits limits, SecretRedaction redaction) throws Exception {
        final var base = new ResourceLimits(-1, -1, -1, true, false, List.of(), -1, -1, false, false,
                ResourceLimits.DEFAULT_MAX_MODULE_DEPTH, ResourceLimits.DEFAULT_MAX_LOG_LINES, MASKED_LOG_LINE_CHARS);
        return start(LEAKING_SOURCE, limits.applyTo(base), limits, null, redaction);
    }

    private static ServiceHarness start(String source, ResourceLimits resourceLimits, ServiceLimits limits,
            SocketAccess sockets, SecretRedaction redaction) throws Exception {
        final var console = new CopyOnWriteArrayList<String>();
        final var cancelled = new AtomicBoolean();
        final var host = new ServingHost(resourceLimits, console::add, sockets, cancelled::get, redaction);
        final var opened = new CompletableFuture<ScriptService>();
        final var failure = new AtomicReference<Throwable>();
        final var loop = Thread.ofVirtual().start(() -> {
            try {
                final var service = SIMPLE_JS.openService(SIMPLE_JS.compile(source, false), host, limits);
                opened.complete(service);
                service.serve();
            } catch (Throwable thrown) {
                failure.set(thrown);
                opened.completeExceptionally(thrown);
            }
        });
        try {
            return new ServiceHarness(opened.get(WAIT_SECONDS, TimeUnit.SECONDS), loop, failure, console, cancelled);
        } catch (ExecutionException thrown) {
            throw thrown.getCause() instanceof ScriptCallableException described ? described : thrown;
        }
    }

    ScriptService service() {
        return service;
    }

    List<String> console() {
        return console;
    }

    CompletableFuture<JsonBaseElement> call(String function, Object... arguments) {
        return service.call(function, array(arguments));
    }

    JsonBaseElement answer(String function, Object... arguments) throws Exception {
        return call(function, arguments).get(WAIT_SECONDS, TimeUnit.SECONDS);
    }

    void cancel() {
        cancelled.set(true);
    }

    Throwable awaitEnd() throws InterruptedException {
        assertTrue(loop.join(java.time.Duration.ofSeconds(WAIT_SECONDS)), "the service loop never ended");
        return failure.get();
    }

    ScriptCallableException awaitFailure() throws InterruptedException {
        final var thrown = awaitEnd();
        return assertInstanceOf(ScriptCallableException.class, thrown,
                () -> "expected a described failure, got " + thrown);
    }

    Throwable stop() throws InterruptedException {
        service.end();
        return awaitEnd();
    }

    static JsonArray array(Object... values) {
        final var array = new JsonArray();
        for (final var value : values) {
            array.add(value instanceof Number number
                    ? new JsonNumber(number.doubleValue())
                    : new JsonString(String.valueOf(value)));
        }
        return array;
    }
}
