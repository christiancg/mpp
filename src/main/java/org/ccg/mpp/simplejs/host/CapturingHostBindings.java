package org.ccg.mpp.simplejs.host;

import java.time.ZoneId;
import java.util.Locale;
import java.util.function.Consumer;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.simplejs.debug.DebugTarget;

public record CapturingHostBindings(HostBindings delegate, ConsoleCapture capture) implements HostBindings {
    public static HostBindings wrap(HostBindings delegate, ConsoleCapture capture) {
        return new CapturingHostBindings(delegate, capture);
    }

    @Override
    public JsonObject args() {
        return delegate.args();
    }

    @Override
    public ProjectAccess project() {
        return delegate.project();
    }

    @Override
    public FileAccess files() {
        return delegate.files();
    }

    @Override
    public boolean keepsBytes() {
        return delegate.keepsBytes();
    }

    @Override
    public boolean serves() {
        return delegate.serves();
    }

    @Override
    public Consumer<String> console() {
        final var hostSink = delegate.console();
        if (hostSink == null) {
            return capture;
        }
        return line -> {
            capture.accept(line);
            hostSink.accept(capture.redaction().apply(line));
        };
    }

    @Override
    public ResourceAccess resources() {
        return delegate.resources();
    }

    @Override
    public SecretRedaction redaction() {
        return capture.redaction();
    }

    @Override
    public ResourceLimits limits() {
        return delegate.limits();
    }

    @Override
    public boolean strictScriptGoal() {
        return delegate.strictScriptGoal();
    }

    @Override
    public ModuleResolver moduleResolver() {
        return delegate.moduleResolver();
    }

    @Override
    public NetworkAccess network() {
        return delegate.network();
    }

    @Override
    public SocketAccess sockets() {
        return delegate.sockets();
    }

    @Override
    public HostModuleRegistry modules() {
        return delegate.modules();
    }

    @Override
    public CancellationToken cancellation() {
        return delegate.cancellation();
    }

    @Override
    public ZoneId timeZone() {
        return delegate.timeZone();
    }

    @Override
    public Locale locale() {
        return delegate.locale();
    }

    @Override
    public MiddlewareDecision middlewareDecision() {
        return delegate.middlewareDecision();
    }

    @Override
    public LiveDecision liveDecision() {
        return delegate.liveDecision();
    }

    @Override
    public DebugTarget debugTarget() {
        return delegate.debugTarget();
    }

    @Override
    public boolean runsTests() {
        return delegate.runsTests();
    }

    @Override
    public NetLimits netLimits() {
        return delegate.netLimits();
    }
}
