package org.ccg.mpp.simplejs.host;

import java.util.function.Consumer;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.simplejs.debug.DebugTarget;

public interface HostBindings {
    JsonObject args();

    ProjectAccess project();

    Consumer<String> console();

    ResourceLimits limits();

    default boolean strictScriptGoal() {
        final var limits = limits();
        return limits != null && limits.strictScriptGoal();
    }

    default ModuleResolver moduleResolver() {
        return null;
    }

    default NetworkAccess network() {
        return null;
    }

    default SocketAccess sockets() {
        return null;
    }

    default NetLimits netLimits() {
        final var sockets = sockets();
        return sockets == null ? null : sockets.limits();
    }

    default HostModuleRegistry modules() {
        return HostModuleRegistry.builtIn();
    }

    default CancellationToken cancellation() {
        return null;
    }

    default java.time.ZoneId timeZone() {
        return java.time.ZoneId.systemDefault();
    }

    default java.util.Locale locale() {
        return java.util.Locale.getDefault();
    }

    default FileAccess files() {
        return null;
    }

    default boolean keepsBytes() {
        return false;
    }

    default MiddlewareDecision middlewareDecision() {
        return null;
    }

    default LiveDecision liveDecision() {
        return null;
    }

    default DebugTarget debugTarget() {
        return null;
    }

    default boolean runsTests() {
        return false;
    }

    default ResourceAccess resources() {
        return null;
    }

    default SecretRedaction redaction() {
        return null;
    }

    default boolean serves() {
        return false;
    }
}
