package org.ccg.mpp.ops.quota;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.req.validations.ValidationResult;

public final class QuotaChanges {
    private static final double LARGEST_EXACT_WHOLE = 9_007_199_254_740_992d;

    private QuotaChanges() {
    }

    public record Change(ProjectQuota quota, Long value) {
        public boolean resets() {
            return value == null;
        }
    }

    public static ValidationResult validate(JsonObject quotas, boolean required) {
        if (quotas == null) {
            return required ? invalid("quotas is required and must be an object") : ValidationResult.ok();
        }
        if (required && quotas.isEmpty()) {
            return invalid("quotas must name at least one quota");
        }
        for (final var entry : quotas.entrySet()) {
            final var problem = problemWith(entry.getKey(), entry.getValue());
            if (problem != null) {
                return invalid("quotas." + entry.getKey() + " " + problem);
            }
        }
        return ValidationResult.ok();
    }

    private static String problemWith(String name, JsonBaseElement value) {
        final var quota = ProjectQuota.byWireName(name);
        if (quota == null) {
            return "is not a project quota";
        }
        if (value == null || value.isJsonNull()) {
            return null;
        }
        if (!value.isJsonNumber()) {
            return "must be a whole number or null";
        }
        final var number = value.asJsonNumber().doubleValue();
        if (number != Math.rint(number) || Math.abs(number) > LARGEST_EXACT_WHOLE) {
            return "must be a whole number or null";
        }
        if (number < 0) {
            return "must not be negative";
        }
        final var ruleProblem = quota.invalidValue((long) number);
        return ruleProblem == null ? null : "is invalid: " + ruleProblem;
    }

    private static ValidationResult invalid(String reason) {
        return ValidationResult.failBecause(ErrorCode.INVALID_PROJECT_QUOTA, reason);
    }

    public static List<Change> parse(JsonObject quotas) {
        final var changes = new ArrayList<Change>();
        if (quotas == null) {
            return changes;
        }
        for (final var entry : quotas.entrySet()) {
            final var value = entry.getValue();
            changes.add(new Change(ProjectQuota.byWireName(entry.getKey()),
                    value == null || value.isJsonNull() ? null : (long) value.asJsonNumber().doubleValue()));
        }
        return changes;
    }

    public static Change aboveDefault(List<Change> changes, ProjectQuotas quotas) {
        for (final var change : changes) {
            if (!change.resets() && !change.quota().withinDefault(change.value(), quotas.defaultOf(change.quota()))) {
                return change;
            }
        }
        return null;
    }

    public static Map<String, Long> applied(Map<String, Long> current, List<Change> changes) {
        final var result = new TreeMap<>(current);
        for (final var change : changes) {
            if (change.resets()) {
                result.remove(change.quota().wireName());
            } else {
                result.put(change.quota().wireName(), change.value());
            }
        }
        return result;
    }
}
