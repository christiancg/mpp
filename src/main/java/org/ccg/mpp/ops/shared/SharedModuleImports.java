package org.ccg.mpp.ops.shared;

import org.ccg.mpp.cache.SharedModuleCache;
import org.ccg.mpp.data.SharedModuleDefinition;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.simplejs.CompiledScript;
import org.ccg.mpp.simplejs.ModuleReferences;
import org.ccg.mpp.simplejs.SimpleJs;

public final class SharedModuleImports {
    private static final SimpleJs simpleJs = IocContainer.get(SimpleJs.class);
    private static final SharedModuleCache sharedModules = IocContainer.get(SharedModuleCache.class);

    private SharedModuleImports() {
    }

    public static OperationResponse refusal(CompiledScript compiled, SharedModuleDefinition importer) {
        final var references = simpleJs.moduleReferences(compiled);
        if (references.opaque()) {
            return invalid("a shared module cannot import the script module or import by a computed name");
        }
        if (!references.procedureNames().isEmpty()) {
            return invalid("a shared module cannot import procedures, it imported '"
                    + ModuleReferences.PROCEDURE_SPECIFIER_PREFIX + references.procedureNames().iterator().next()
                    + "'");
        }
        for (final var specifier : simpleJs.moduleSpecifiers(compiled)) {
            final var name = ModuleReferences.sharedModuleNameOf(specifier);
            if (name == null || name.equals(importer.getName())) {
                continue;
            }
            final var target = sharedModules.get(name);
            if (target == null || !target.isEnabled() || !target.covers(importer)) {
                return new OperationResponse(OperationType.SAVE_SHARED_MODULE,
                        ErrorCode.PROCEDURE_IMPORT_NOT_FOUND.getDefaultMessage() + ": '" + specifier
                                + "' is missing, disabled or not shared with every project this module is",
                        ErrorCode.PROCEDURE_IMPORT_NOT_FOUND);
            }
        }
        return null;
    }

    private static OperationResponse invalid(String reason) {
        return new OperationResponse(OperationType.SAVE_SHARED_MODULE,
                ErrorCode.INVALID_SHARED_MODULE.getDefaultMessage() + ": " + reason, ErrorCode.INVALID_SHARED_MODULE);
    }
}
