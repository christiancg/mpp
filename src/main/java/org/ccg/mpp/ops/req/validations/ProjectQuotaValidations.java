package org.ccg.mpp.ops.req.validations;

import org.ccg.mpp.ops.quota.QuotaChanges;
import org.ccg.mpp.ops.req.CreateProjectRequest;
import org.ccg.mpp.ops.req.SetProjectQuotasRequest;

final class ProjectQuotaValidations {
    private ProjectQuotaValidations() {
    }

    static ValidationResult validateCreateProject(CreateProjectRequest request) {
        final var name = NameValidations.validateProjectOnly(request, true);
        return name.isValid() ? QuotaChanges.validate(request.getQuotas(), false) : name;
    }

    static ValidationResult validateSetProjectQuotas(SetProjectQuotasRequest request) {
        final var name = NameValidations.validateProjectOnly(request, true);
        return name.isValid() ? QuotaChanges.validate(request.getQuotas(), true) : name;
    }
}
