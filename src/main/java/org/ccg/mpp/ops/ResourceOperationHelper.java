package org.ccg.mpp.ops;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalLong;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.cache.ResourceCache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.data.ResourceDefinition;
import org.ccg.mpp.data.admin.AdminProjectEntry;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.log.Logger;
import org.ccg.mpp.ops.admin.AdminRecordKey;
import org.ccg.mpp.ops.admin.AdminStamp;
import org.ccg.mpp.ops.admin.StoredDefinitions;
import org.ccg.mpp.ops.quota.ProjectQuota;
import org.ccg.mpp.ops.quota.ProjectQuotas;
import org.ccg.mpp.ops.req.DeleteResourceRequest;
import org.ccg.mpp.ops.req.ListResourcesRequest;
import org.ccg.mpp.ops.req.OperationRequest;
import org.ccg.mpp.ops.req.SaveResourceRequest;
import org.ccg.mpp.ops.resource.KindOutcome;
import org.ccg.mpp.ops.resource.ListingView;
import org.ccg.mpp.ops.resource.ResourceKind;
import org.ccg.mpp.ops.resource.ResourceKinds;
import org.ccg.mpp.ops.resource.SecretKind;
import org.ccg.mpp.ops.resource.SecretSealer;
import org.ccg.mpp.ops.resp.ListResourcesResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.SaveResourceResponse;

public final class ResourceOperationHelper {
    private static final Logger logger = Logger.logFor(ResourceOperationHelper.class);
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final ProjectQuotas quotas = IocContainer.get(ProjectQuotas.class);
    private static final FileSystem fs = IocContainer.get(FileSystem.class);
    private static final ResourceCache resources = IocContainer.get(ResourceCache.class);
    private static final ResourceLocking locks = IocContainer.get(ResourceLocking.class);

    private ResourceOperationHelper() {
    }

    public static OperationResponse process(OperationRequest request, String actingUser) {
        return switch (request) {
            case SaveResourceRequest save -> OperationResponse.respondOrError(OperationType.SAVE_RESOURCE,
                    ErrorCode.ERROR_SAVING_RESOURCE, () -> executeSave(save, actingUser));
            case DeleteResourceRequest delete -> OperationResponse.respondOrError(OperationType.DELETE_RESOURCE,
                    ErrorCode.ERROR_DELETING_RESOURCE, () -> executeDelete(delete, actingUser));
            case ListResourcesRequest list -> OperationResponse.respondOrError(OperationType.LIST_RESOURCES,
                    ErrorCode.ERROR_LISTING_RESOURCES, () -> executeList(list));
            default -> throw new IllegalArgumentException("Not a resource operation: " + request.getType());
        };
    }

    private static OperationResponse executeSave(SaveResourceRequest request, String actingUser) {
        final var kind = ResourceKinds.of(request.getKind());
        if (kind == null) {
            return invalid("unknown kind '" + request.getKind() + "'");
        }
        return OperationLocks.withProjectShared(request.getProjectName(), OperationType.SAVE_RESOURCE,
                ErrorCode.ERROR_SAVING_RESOURCE, () -> saveUnderProjectBarrier(request, kind, actingUser));
    }

    private static OperationResponse saveUnderProjectBarrier(SaveResourceRequest request, ResourceKind kind,
            String actingUser) throws IOException, InterruptedException {
        final var projectName = request.getProjectName();
        if (cache.getAdminProjectEntry(projectName) == null) {
            return projectNotFound(OperationType.SAVE_RESOURCE, projectName);
        }
        locks.lock(projectName, Globals.RESOURCES_FOLDER);
        try {
            if (!ResourceDefinition.SERVICE.equals(request.getKind())) {
                return saveHoldingLocks(request, kind, actingUser);
            }
            locks.lock(projectName, Globals.PROCEDURES_FOLDER);
            try {
                return saveHoldingLocks(request, kind, actingUser);
            } finally {
                locks.release(projectName, Globals.PROCEDURES_FOLDER);
            }
        } finally {
            locks.release(projectName, Globals.RESOURCES_FOLDER);
        }
    }

    private static OperationResponse saveHoldingLocks(SaveResourceRequest request, ResourceKind kind, String actingUser)
            throws IOException {
        final var projectName = request.getProjectName();
        final var existing = resources.get(projectName, request.getName());
        final var refusal = refusalUnderLock(request, existing, actingUser);
        if (refusal != null) {
            return refusal;
        }
        final var outcome = kind.validated(request, existing, actingUser);
        if (outcome.refusal() != null) {
            return outcome.refusal();
        }
        final var definition = newDefinition(request, outcome, existing, actingUser);
        StoredDefinitions.writeResource(projectName, definition.getName(), definition.toJsonObject());
        resources.put(projectName, definition);
        if (existing != null) {
            kind.retired(projectName, existing);
        }
        return new SaveResourceResponse("Resource saved successfully", definition.getVersion());
    }

    private static OperationResponse refusalUnderLock(SaveResourceRequest request, ResourceDefinition existing,
            String actingUser) throws IOException {
        final var projectName = request.getProjectName();
        if (request.conflictsWith(existing == null ? 0L : existing.getVersion())) {
            return new OperationResponse(OperationType.SAVE_RESOURCE, ErrorCode.DEFINITION_VERSION_CONFLICT);
        }
        if (existing != null && !existing.getKind().equals(request.getKind())) {
            return invalid("'" + request.getName() + "' is a " + existing.getKind().toLowerCase(Locale.ROOT)
                    + ", and a resource never" + " changes kind: delete it first");
        }
        final var foreign = existing == null
                ? null
                : ProcedureBindingGuard.foreignDefinitionRefusal(OperationType.SAVE_RESOURCE, projectName,
                        existing.getDefiner(), actingUser);
        if (foreign != null) {
            return foreign;
        }
        final var names = resources.names(projectName);
        final var max = existing == null
                ? quotas.reached(projectName, ProjectQuota.RESOURCES, names.size())
                : OptionalLong.empty();
        if (max.isPresent()) {
            return new OperationResponse(OperationType.SAVE_RESOURCE,
                    ErrorCode.TOO_MANY_RESOURCES.getDefaultMessage() + " (" + max.getAsLong() + ")",
                    ErrorCode.TOO_MANY_RESOURCES);
        }
        final var colliding = OnDiskNameRegistry.collidingDefinition(names, request.getName());
        return colliding == null
                ? null
                : new OperationResponse(OperationType.SAVE_RESOURCE, ErrorCode.NAME_COLLIDES_ON_DISK, colliding);
    }

    private static ResourceDefinition newDefinition(SaveResourceRequest request, KindOutcome outcome,
            ResourceDefinition existing, String actingUser) {
        final var version = existing == null ? 1L : existing.getVersion() + 1;
        final var updatedAt = System.currentTimeMillis();
        final var createdAt = existing == null ? updatedAt : existing.getCreatedAt();
        return new ResourceDefinition(request.getName(), request.getKind(), request.isEnabled(),
                request.getDescription(), outcome.body(), version, createdAt, updatedAt, actingUser);
    }

    private static OperationResponse invalid(String reason) {
        return new OperationResponse(OperationType.SAVE_RESOURCE,
                ErrorCode.INVALID_RESOURCE.getDefaultMessage() + ": " + reason, ErrorCode.INVALID_RESOURCE);
    }

    private static OperationResponse projectNotFound(OperationType type, String projectName) {
        return new OperationResponse(type, "Project '" + projectName + "' not found", ErrorCode.PROJECT_NOT_FOUND);
    }

    private static OperationResponse executeDelete(DeleteResourceRequest request, String actingUser)
            throws IOException, InterruptedException {
        final var projectName = request.getProjectName();
        if (cache.getAdminProjectEntry(projectName) == null) {
            return projectNotFound(OperationType.DELETE_RESOURCE, projectName);
        }
        locks.lock(projectName, Globals.RESOURCES_FOLDER);
        try {
            final var existing = resources.get(projectName, request.getName());
            if (existing == null) {
                return new OperationResponse(OperationType.DELETE_RESOURCE, ErrorCode.RESOURCE_NOT_FOUND,
                        "'" + request.getName() + "'");
            }
            final var foreign = ProcedureBindingGuard.foreignDefinitionRefusal(OperationType.DELETE_RESOURCE,
                    projectName, existing.getDefiner(), actingUser);
            if (foreign != null) {
                return foreign;
            }
            if (fs.metadataFiles().deleteResource(projectName, request.getName())) {
                AdminStamp.tombstone(AdminRecordKey.resource(projectName, request.getName()));
            }
            resources.remove(projectName, request.getName());
            retire(projectName, existing);
            return OperationResponse.ok(OperationType.DELETE_RESOURCE, "Resource deleted successfully");
        } finally {
            locks.release(projectName, Globals.RESOURCES_FOLDER);
        }
    }

    private static OperationResponse executeList(ListResourcesRequest request) throws IOException {
        final var projectName = request.getProjectName();
        if (cache.getAdminProjectEntry(projectName) == null) {
            return projectNotFound(OperationType.LIST_RESOURCES, projectName);
        }
        final var view = new ListingView(projectName, request.isIncludeValues());
        final var wanted = request.getNames();
        final var result = new ArrayList<JsonObject>();
        for (final var definition : resourcesIn(projectName)) {
            if (wanted == null || wanted.contains(definition.getName())) {
                result.add(kindOf(definition).listed(definition, view));
            }
        }
        return new ListResourcesResponse("Ok", result);
    }

    public static List<ResourceDefinition> resourcesIn(String projectName) throws IOException {
        final var result = new ArrayList<ResourceDefinition>();
        for (final var name : resources.names(projectName)) {
            final var definition = resources.get(projectName, name);
            if (definition != null) {
                result.add(definition);
            }
        }
        return result;
    }

    public static boolean disable(String projectName, ResourceDefinition served, String reason)
            throws IOException, InterruptedException {
        final var budget = OperationLocks.lockBudgetMillis(false);
        if (!locks.tryLockProjectShared(projectName, budget)) {
            return false;
        }
        try {
            if (!locks.tryLockWrite(projectName, Globals.RESOURCES_FOLDER, budget)) {
                return false;
            }
            try {
                final var existing = resources.get(projectName, served.getName());
                if (existing == null || !existing.isEnabled() || existing.getVersion() != served.getVersion()) {
                    return false;
                }
                final var disabled = existing.disabledCopy(reason, System.currentTimeMillis());
                StoredDefinitions.writeResource(projectName, disabled.getName(), disabled.toJsonObject());
                resources.put(projectName, disabled);
                retire(projectName, existing);
                return true;
            } finally {
                locks.release(projectName, Globals.RESOURCES_FOLDER);
            }
        } finally {
            locks.releaseProjectShared(projectName);
        }
    }

    public static boolean anySecretStored() {
        for (final var project : cache.getAllAdminProjectEntries()) {
            if (holdsSecret(project)) {
                return true;
            }
        }
        return false;
    }

    private static boolean holdsSecret(AdminProjectEntry project) {
        final var projectName = project.get_id();
        try {
            for (final var name : resources.names(projectName)) {
                final var definition = resources.get(projectName, name);
                if (definition != null && ResourceDefinition.SECRET.equals(definition.getKind())) {
                    return true;
                }
            }
            return false;
        } catch (IOException | RuntimeException unreadable) {
            logger.warning("Could not read the resources of project '" + projectName + "', so it is assumed to hold"
                    + " secrets: " + unreadable.getMessage());
            return true;
        }
    }

    public static List<String> secretsSealedWithAnotherKey(String loadedKeyId) {
        final var foreign = new ArrayList<String>();
        for (final var project : cache.getAllAdminProjectEntries()) {
            final var projectName = project.get_id();
            try {
                for (final var name : resources.names(projectName)) {
                    final var keyId = sealingKeyIdOf(resources.get(projectName, name));
                    if (keyId != null && !keyId.equals(loadedKeyId)) {
                        foreign.add(projectName + "/" + name + " (key " + keyId + ")");
                    }
                }
            } catch (IOException | RuntimeException unreadable) {
                logger.warning("Could not read the resources of project '" + projectName + "', so its secrets were"
                        + " not checked against the resource key: " + unreadable.getMessage());
            }
        }
        return foreign;
    }

    private static String sealingKeyIdOf(ResourceDefinition definition) {
        if (definition == null || !ResourceDefinition.SECRET.equals(definition.getKind())) {
            return null;
        }
        final var sealed = definition.bodyValue(SecretKind.SEALED_FIELD);
        return sealed != null && sealed.isJsonObject() ? SecretSealer.keyIdOf(sealed.asJsonObject()) : null;
    }

    static ResourceKind kindOf(ResourceDefinition definition) {
        return ResourceKinds.of(definition.getKind());
    }

    public static void retire(String projectName, ResourceDefinition retired) {
        kindOf(retired).retired(projectName, retired);
    }
}
