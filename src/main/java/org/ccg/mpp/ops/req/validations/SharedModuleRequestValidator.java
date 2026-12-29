package org.ccg.mpp.ops.req.validations;

import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.req.DeleteSharedModuleRequest;
import org.ccg.mpp.ops.req.ListSharedModulesRequest;
import org.ccg.mpp.ops.req.OperationRequest;
import org.ccg.mpp.ops.req.SaveSharedModuleRequest;

public final class SharedModuleRequestValidator {
    private static final Configuration configuration = Configuration.getInstance();

    private SharedModuleRequestValidator() {
    }

    static ValidationResult validate(OperationRequest request) {
        return switch (request) {
            case SaveSharedModuleRequest save -> validateSave(save);
            case DeleteSharedModuleRequest delete ->
                NameValidations.validateDefinitionName(delete.getName(), "shared module");
            case ListSharedModulesRequest list -> list.getProjectName() == null
                    ? ValidationResult.ok()
                    : NameValidations.validateProjectNameOnly(list.getProjectName());
            default -> throw new IllegalArgumentException("Not a shared module operation: " + request.getType());
        };
    }

    private static ValidationResult validateSave(SaveSharedModuleRequest request) {
        final var nameResult = NameValidations.validateDefinitionName(request.getName(), "shared module");
        if (!nameResult.isValid()) {
            return nameResult;
        }
        final var script = request.getScript();
        if (script == null || script.isBlank()) {
            return ValidationResult.fail("SAVE_SHARED_MODULE request requires a script");
        }
        return validateScope(request);
    }

    private static ValidationResult validateScope(SaveSharedModuleRequest request) {
        final var projects = request.getProjects();
        final var listsProjects = projects != null && !projects.isEmpty();
        if (request.isAllProjects() == listsProjects) {
            return ValidationResult.failBecause(ErrorCode.INVALID_SHARED_MODULE,
                    "a shared module needs either allProjects or a non-empty projects list, not both");
        }
        if (!listsProjects) {
            return ValidationResult.ok();
        }
        final var maxProjects = configuration.intValue(ConfigKey.MAX_PROJECTS);
        if (projects.size() > maxProjects) {
            return ValidationResult.failBecause(ErrorCode.INVALID_SHARED_MODULE,
                    "a shared module can list at most " + maxProjects + " projects");
        }
        for (final var projectName : projects) {
            final var projectResult = NameValidations.validateProjectNameOnly(projectName);
            if (!projectResult.isValid()) {
                return projectResult;
            }
        }
        return ValidationResult.ok();
    }
}
