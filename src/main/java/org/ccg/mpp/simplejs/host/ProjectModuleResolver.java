package org.ccg.mpp.simplejs.host;

import org.ccg.mpp.simplejs.ModuleReferences;

public final class ProjectModuleResolver implements ModuleResolver {
    private final ProcedureModuleResolver procedures;
    private final SharedModuleResolver shared;

    public ProjectModuleResolver(String scopedProject, boolean revealsSource) {
        this.procedures = new ProcedureModuleResolver(scopedProject, revealsSource);
        this.shared = new SharedModuleResolver(scopedProject, revealsSource);
    }

    @Override
    public ResolvedModule resolve(String specifier, String referrer) {
        return ModuleReferences.sharedModuleNameOf(specifier) != null
                ? shared.resolve(specifier, referrer)
                : procedures.resolve(specifier, referrer);
    }
}
