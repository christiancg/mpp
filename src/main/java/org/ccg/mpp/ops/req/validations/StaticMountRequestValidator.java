package org.ccg.mpp.ops.req.validations;

import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.req.DeleteStaticMountRequest;
import org.ccg.mpp.ops.req.SaveStaticMountRequest;
import org.ccg.mpp.ops.site.MountServingRules;

public final class StaticMountRequestValidator {

    private StaticMountRequestValidator() {
    }

    static ValidationResult validateSave(SaveStaticMountRequest request) {
        final var projectResult = NameValidations.validateProjectName(request.getProjectName(), true);
        if (!projectResult.isValid()) {
            return projectResult;
        }
        final var nameResult = NameValidations.validateDefinitionName(request.getName(), "static mount");
        if (!nameResult.isValid()) {
            return nameResult;
        }
        final var problem = MountServingRules.problemWith(request.getPathPrefix(), request.getDirectory(),
                request.getIndexFile(), request.getFallbackFile(), request.getCacheControl());
        return problem == null ? ValidationResult.ok() : ValidationResult.fail(ErrorCode.INVALID_STATIC_MOUNT, problem);
    }

    static ValidationResult validateDelete(DeleteStaticMountRequest request) {
        final var projectResult = NameValidations.validateProjectName(request.getProjectName(), true);
        return projectResult.isValid()
                ? NameValidations.validateDefinitionName(request.getName(), "static mount")
                : projectResult;
    }
}
