package org.ccg.mpp.unit.simplejs.debug;

import java.util.Map;
import java.util.function.Consumer;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.simplejs.debug.DebugTarget;
import org.ccg.mpp.simplejs.host.CancellationToken;
import org.ccg.mpp.simplejs.host.HostBindings;
import org.ccg.mpp.simplejs.host.ModuleResolver;
import org.ccg.mpp.simplejs.host.ProjectAccess;
import org.ccg.mpp.simplejs.host.ResolvedModule;
import org.ccg.mpp.simplejs.host.ResourceLimits;

record DebugHost(ResourceLimits limits, DebugTarget debugTarget, Map<String, String> procedures,
        CancellationToken cancellation, Consumer<String> console) implements HostBindings {
    static final String PREFIX = "procedures/";

    @Override
    public JsonObject args() {
        return new JsonObject();
    }

    @Override
    public ProjectAccess project() {
        return null;
    }

    @Override
    public ModuleResolver moduleResolver() {
        return (specifier, _) -> {
            if (!specifier.startsWith(PREFIX)) {
                return null;
            }
            final var source = procedures.get(specifier.substring(PREFIX.length()));
            return source == null ? null : new ResolvedModule("procedure:" + specifier, source, null, specifier);
        };
    }
}
