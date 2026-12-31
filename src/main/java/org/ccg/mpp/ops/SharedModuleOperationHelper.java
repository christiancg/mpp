package org.ccg.mpp.ops;

import java.io.IOException;
import java.util.ArrayList;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cache.SharedModuleCache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.SharedModuleDefinition;
import org.ccg.mpp.data.SharedModuleDefinition.Audit;
import org.ccg.mpp.data.SharedModuleDefinition.Scope;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.admin.AdminRecordKey;
import org.ccg.mpp.ops.admin.AdminStamp;
import org.ccg.mpp.ops.admin.StoredDefinitions;
import org.ccg.mpp.ops.req.DeleteSharedModuleRequest;
import org.ccg.mpp.ops.req.ListSharedModulesRequest;
import org.ccg.mpp.ops.req.OperationRequest;
import org.ccg.mpp.ops.req.SaveSharedModuleRequest;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.SaveSharedModuleResponse;
import org.ccg.mpp.ops.shared.SharedModuleImports;
import org.ccg.mpp.ops.shared.SharedModuleListing;

public final class SharedModuleOperationHelper {
    private static final FileSystem fs = IocContainer.get(FileSystem.class);
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final SharedModuleCache sharedModules = IocContainer.get(SharedModuleCache.class);
    private static final ResourceLocking locks = IocContainer.get(ResourceLocking.class);
    private static final CompiledProcedureCache compiledProcedures = IocContainer.get(CompiledProcedureCache.class);
    private static final Configuration configuration = Configuration.getInstance();

    private SharedModuleOperationHelper() {
    }

    public static OperationResponse process(OperationRequest request, String actingUser) {
        return switch (request) {
            case SaveSharedModuleRequest save -> OperationResponse.respondOrError(OperationType.SAVE_SHARED_MODULE,
                    ErrorCode.ERROR_SAVING_SHARED_MODULE, () -> executeSave(save, actingUser));
            case DeleteSharedModuleRequest delete ->
                OperationResponse.respondOrError(OperationType.DELETE_SHARED_MODULE,
                        ErrorCode.ERROR_DELETING_SHARED_MODULE, () -> executeDelete(delete));
            case ListSharedModulesRequest list -> OperationResponse.respondOrError(OperationType.LIST_SHARED_MODULES,
                    ErrorCode.ERROR_LISTING_SHARED_MODULES, () -> SharedModuleListing.list(list, actingUser));
            default -> throw new IllegalArgumentException("Not a shared module operation: " + request.getType());
        };
    }

    static OperationResponse executeSave(SaveSharedModuleRequest request, String actingUser)
            throws IOException, InterruptedException {
        if (!configuration.isScriptsEnabled()) {
            return new OperationResponse(OperationType.SAVE_SHARED_MODULE, ErrorCode.SCRIPTS_DISABLED);
        }
        final var compilation = SourceCompilation.compile(OperationType.SAVE_SHARED_MODULE, request.getSource());
        if (compilation.refusal() != null) {
            return compilation.refusal();
        }
        locks.lock(Globals.ADMIN_PROJECT_NAME, Globals.SHARED_MODULES_FOLDER);
        try {
            final var scope = scopeOf(request);
            if (scope.refusal() != null) {
                return scope.refusal();
            }
            final var existing = sharedModules.get(request.getName());
            final var definition = newDefinition(request, scope.scope(), existing, actingUser);
            final var importRefusal = SharedModuleImports.refusal(compilation.compiled(), definition);
            if (importRefusal != null) {
                return importRefusal;
            }
            final var refusal = refusalHoldingLock(request, existing);
            if (refusal != null) {
                return refusal;
            }
            StoredDefinitions.writeSharedModule(definition.getName(), definition.toJsonObject());
            sharedModules.put(definition);
            compiledProcedures.invalidateShared(definition.getName());
            return new SaveSharedModuleResponse("Shared module saved successfully", definition.getVersion());
        } finally {
            locks.release(Globals.ADMIN_PROJECT_NAME, Globals.SHARED_MODULES_FOLDER);
        }
    }

    private record ScopeOutcome(Scope scope, OperationResponse refusal) {
    }

    private static ScopeOutcome scopeOf(SaveSharedModuleRequest request) {
        if (request.isAllProjects()) {
            return new ScopeOutcome(Scope.everyProject(), null);
        }
        final var registered = new ArrayList<String>();
        for (final var projectName : request.getProjects()) {
            final var entry = cache.getAdminProjectEntry(projectName);
            if (entry == null) {
                return new ScopeOutcome(null, new OperationResponse(OperationType.SAVE_SHARED_MODULE,
                        "Project '" + projectName + "' not found", ErrorCode.PROJECT_NOT_FOUND));
            }
            registered.add(entry.get_id());
        }
        return new ScopeOutcome(Scope.of(registered), null);
    }

    private static OperationResponse refusalHoldingLock(SaveSharedModuleRequest request,
            SharedModuleDefinition existing) throws IOException {
        if (request.conflictsWith(existing == null ? 0L : existing.getVersion())) {
            return new OperationResponse(OperationType.SAVE_SHARED_MODULE, ErrorCode.DEFINITION_VERSION_CONFLICT);
        }
        final var names = sharedModules.names();
        final var maxModules = configuration.intValue(ConfigKey.MAX_SHARED_MODULES);
        if (existing == null && names.size() >= maxModules) {
            return new OperationResponse(OperationType.SAVE_SHARED_MODULE,
                    ErrorCode.TOO_MANY_SHARED_MODULES.getDefaultMessage() + " (" + maxModules + ")",
                    ErrorCode.TOO_MANY_SHARED_MODULES);
        }
        final var colliding = OnDiskNameRegistry.collidingDefinition(names, request.getName());
        return colliding == null
                ? null
                : new OperationResponse(OperationType.SAVE_SHARED_MODULE, ErrorCode.NAME_COLLIDES_ON_DISK, colliding);
    }

    private static SharedModuleDefinition newDefinition(SaveSharedModuleRequest request, Scope scope,
            SharedModuleDefinition existing, String actingUser) {
        final var version = existing == null ? 1L : existing.getVersion() + 1;
        final var updatedAt = System.currentTimeMillis();
        final var createdAt = existing == null ? updatedAt : existing.getCreatedAt();
        return new SharedModuleDefinition(request.getName(), request.getSource(), request.getDescription(),
                request.isEnabled(), scope, new Audit(version, createdAt, updatedAt, actingUser));
    }

    static OperationResponse executeDelete(DeleteSharedModuleRequest request) throws IOException, InterruptedException {
        final var name = request.getName();
        locks.lock(Globals.ADMIN_PROJECT_NAME, Globals.SHARED_MODULES_FOLDER);
        try {
            if (fs.metadataFiles().deleteSharedModule(name)) {
                AdminStamp.tombstone(AdminRecordKey.sharedModule(name));
            }
            sharedModules.remove(name);
            compiledProcedures.invalidateShared(name);
            return OperationResponse.ok(OperationType.DELETE_SHARED_MODULE, "Shared module deleted successfully");
        } finally {
            locks.release(Globals.ADMIN_PROJECT_NAME, Globals.SHARED_MODULES_FOLDER);
        }
    }
}
