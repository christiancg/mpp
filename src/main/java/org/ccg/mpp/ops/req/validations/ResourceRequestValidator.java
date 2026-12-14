package org.ccg.mpp.ops.req.validations;

import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.req.DeleteResourceRequest;
import org.ccg.mpp.ops.req.ListResourcesRequest;
import org.ccg.mpp.ops.req.OperationRequest;
import org.ccg.mpp.ops.req.SaveResourceRequest;
import org.ccg.mpp.ops.resource.ResourceKinds;

public final class ResourceRequestValidator {
    private ResourceRequestValidator() {
    }

    static ValidationResult validate(OperationRequest request) {
        final var projectResult = NameValidations.validateProjectName(request.getProjectName(), true);
        if (!projectResult.isValid()) {
            return projectResult;
        }
        return switch (request) {
            case SaveResourceRequest save -> validateSave(save);
            case DeleteResourceRequest delete -> validateResourceName(delete.getName());
            case ListResourcesRequest list -> validateList(list);
            default -> throw new IllegalArgumentException("Not a resource operation: " + request.getType());
        };
    }

    private static ValidationResult validateSave(SaveResourceRequest request) {
        final var nameResult = validateResourceName(request.getName());
        if (!nameResult.isValid()) {
            return nameResult;
        }
        if (request.getKind() == null) {
            return ValidationResult.failBecause(ErrorCode.INVALID_RESOURCE, "kind is required");
        }
        return ResourceKinds.of(request.getKind()) == null
                ? ValidationResult.failBecause(ErrorCode.INVALID_RESOURCE, "unknown kind '" + request.getKind() + "'")
                : ValidationResult.ok();
    }

    private static ValidationResult validateResourceName(String name) {
        return NameValidations.validateDefinitionName(name, "resource");
    }

    private static ValidationResult validateList(ListResourcesRequest request) {
        if (request.getNames() == null) {
            return ValidationResult.ok();
        }
        for (final var name : request.getNames()) {
            final var nameResult = validateResourceName(name);
            if (!nameResult.isValid()) {
                return nameResult;
            }
        }
        return ValidationResult.ok();
    }
}
