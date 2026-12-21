package org.ccg.mpp.simplejs.host;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.ccg.mpp.simplejs.ModuleReferences;
import org.ccg.mpp.simplejs.builtins.ResourcesModule;
import org.ccg.mpp.simplejs.builtins.net.NetModule;
import org.ccg.mpp.simplejs.builtins.zlib.ZlibModule;

public final class HostModuleRegistry {
    public static final Set<String> RESERVED = Set.of("args", "db", ModuleReferences.SCRIPT_MODULE, "fs", "node:fs",
            "fs/promises", "node:fs/promises", "buffer", "node:buffer", "path", "node:path", "path/posix",
            "node:path/posix", "middleware", "live", "events", "node:events", "util", "node:util", "url", "node:url",
            "querystring", "node:querystring", "crypto", "node:crypto", "stream", "node:stream", "stream/promises",
            "node:stream/promises", "stream/web", "node:stream/web", "assert", "node:assert", "assert/strict",
            "node:assert/strict", "test", "node:test", ResourcesModule.SPECIFIER);
    private static final HostModuleRegistry BUILT_IN = builder().register(new NetModule())
            .register(new ZlibModule(ZlibModule.SPECIFIER)).register(new ZlibModule(ZlibModule.NODE_SPECIFIER)).build();

    private final Map<String, HostModule> modules;

    private HostModuleRegistry(Map<String, HostModule> modules) {
        this.modules = Map.copyOf(modules);
    }

    public static HostModuleRegistry builtIn() {
        return BUILT_IN;
    }

    public static Builder builder() {
        return new Builder();
    }

    public Set<String> specifiers() {
        return modules.keySet();
    }

    public HostModule find(String specifier) {
        return specifier == null ? null : modules.get(specifier);
    }

    public static final class Builder {
        private final Map<String, HostModule> modules = new LinkedHashMap<>();

        private Builder() {
        }

        public Builder register(HostModule module) {
            final var specifier = module.specifier();
            if (specifier == null || specifier.isBlank()) {
                throw new IllegalArgumentException("A host module needs a specifier");
            }
            if (RESERVED.contains(specifier) || specifier.startsWith(ModuleReferences.PROCEDURE_SPECIFIER_PREFIX)
                    || specifier.startsWith(ModuleReferences.SHARED_SPECIFIER_PREFIX)) {
                throw new IllegalArgumentException("The specifier '" + specifier + "' is reserved");
            }
            if (modules.putIfAbsent(specifier, module) != null) {
                throw new IllegalArgumentException("A host module is already registered as '" + specifier + "'");
            }
            return this;
        }

        public HostModuleRegistry build() {
            return new HostModuleRegistry(modules);
        }
    }
}
