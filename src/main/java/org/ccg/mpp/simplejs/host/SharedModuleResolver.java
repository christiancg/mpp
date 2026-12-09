package org.ccg.mpp.simplejs.host;

import org.ccg.mpp.cache.SharedModuleCache;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.CompiledProcedureCache;
import org.ccg.mpp.ops.req.validations.NameValidations;
import org.ccg.mpp.simplejs.ModuleReferences;

public final class SharedModuleResolver implements ModuleResolver {
    private static final SharedModuleCache sharedModules = IocContainer.get(SharedModuleCache.class);
    private static final CompiledProcedureCache compiledProcedures = IocContainer.get(CompiledProcedureCache.class);

    private final String scopedProject;
    private final boolean revealsSource;

    public SharedModuleResolver(String scopedProject, boolean revealsSource) {
        this.scopedProject = scopedProject;
        this.revealsSource = revealsSource;
    }

    @Override
    public ResolvedModule resolve(String specifier, String referrer) {
        final var name = ModuleReferences.sharedModuleNameOf(specifier);
        if (scopedProject == null || !NameValidations.isValidProcedureName(name)) {
            return null;
        }
        final var definition = sharedModules.get(name);
        if (definition == null || !definition.isEnabled() || definition.getSource() == null
                || !definition.isSharedWith(scopedProject)) {
            return null;
        }
        final var version = definition.getVersion();
        final var source = definition.getSource();
        final var moduleId = "shared:" + name + Globals.COLL_IDENTIFIER_SEPARATOR + version;
        final var displayName = ModuleReferences.SHARED_SPECIFIER_PREFIX + name;
        if (!revealsSource) {
            return ResolvedModule.withHiddenSource(moduleId, source, displayName);
        }
        return new ResolvedModule(moduleId, source, compiledProcedures.getShared(name, version, source), displayName);
    }
}
