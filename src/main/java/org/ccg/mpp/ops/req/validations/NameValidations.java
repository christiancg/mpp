package org.ccg.mpp.ops.req.validations;

import java.util.Set;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ops.req.OperationRequest;
import org.ccg.mpp.utils.FieldPath;
import org.ccg.mpp.utils.JsonUtils;
import org.ccg.mpp.utils.TextIndexName;

public final class NameValidations {
    static final String NAME_PATTERN = "^[a-zA-Z0-9_-]{3,64}$";
    static final String USERNAME_PATTERN = NAME_PATTERN;
    static final String INDEX_FIELD_PATTERN = "^[A-Za-z0-9_.-]{1,64}$";
    private static final int MAX_INDEX_FIELDS = 4;
    private static final int MAX_INDEX_NAME_LENGTH = 128;
    private static final int MIN_NAME_LENGTH = 3;
    private static final int MAX_NAME_LENGTH = 64;

    private NameValidations() {
    }

    // Procedure names follow the collection-name rule because the name becomes a path segment in
    // FileSystem.getProcedureFile: no separator, no dot, no '..'.
    static ValidationResult validateProcedureName(String name) {
        return validateDefinitionName(name, "procedure");
    }

    static ValidationResult validateDefinitionName(String name, String noun) {
        if (name == null || name.isBlank()) {
            return ValidationResult.fail(noun + " name is required");
        }
        if (!isValidProcedureName(name)) {
            return ValidationResult.fail(noun + " name must be 3-64 alphanumeric characters, underscores, or hyphens");
        }
        return ValidationResult.ok();
    }

    public static boolean isValidProcedureName(String name) {
        return isName(name);
    }

    static ValidationResult validateProjectNameOnly(String projectName) {
        return validateProjectName(projectName, true);
    }

    static ValidationResult validateProjectOnly(OperationRequest request, boolean rejectAdmin) {
        return validateProjectName(request.getProjectName(), rejectAdmin);
    }

    static ValidationResult validateProjectAndColl(OperationRequest request, boolean rejectAdmin) {
        return validateProjectAndColl(request, rejectAdmin, false);
    }

    // Reads are deliberately not refused: the history collection exists to be queried.
    static ValidationResult validateProjectAndColl(OperationRequest request, boolean rejectAdmin,
            boolean rejectReserved) {
        final var projectResult = validateProjectName(request.getProjectName(), rejectAdmin);
        if (!projectResult.isValid()) {
            return projectResult;
        }
        final var collResult = validateCollectionName(request.getCollectionName());
        if (!collResult.isValid()) {
            return collResult;
        }
        if (rejectReserved && isReservedCollectionName(request.getCollectionName())) {
            return ValidationResult
                    .fail("collectionName '" + request.getCollectionName() + "' is reserved and cannot be modified");
        }
        return ValidationResult.ok();
    }

    static boolean isReservedCollectionName(String collName) {
        return Globals.SCRIPT_RUNS_COLLECTION_NAME.equalsIgnoreCase(collName);
    }

    public static boolean isReservedProjectName(String projectName) {
        return Globals.ADMIN_PROJECT_NAME.equalsIgnoreCase(projectName)
                || Globals.ADMIN_PAGES_PROJECT_NAME.equalsIgnoreCase(projectName)
                || Globals.CLUSTER_FOLDER.equalsIgnoreCase(projectName);
    }

    public static boolean isName(String value) {
        return matchesCharset(value, MIN_NAME_LENGTH);
    }

    public static boolean isId(String value) {
        return matchesCharset(value, 1);
    }

    public static boolean isUsername(String value) {
        return matchesCharset(value, MIN_NAME_LENGTH);
    }

    private static boolean matchesCharset(String value, int minLength) {
        if (value == null || value.length() < minLength || value.length() > MAX_NAME_LENGTH) {
            return false;
        }
        for (var i = 0; i < value.length(); i++) {
            final var c = value.charAt(i);
            final var allowed = c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '_'
                    || c == '-';
            if (!allowed) {
                return false;
            }
        }
        return true;
    }

    public static boolean isIndexName(String indexName) {
        return validateIndexName(indexName).isValid();
    }

    public static boolean isRegisteredIndexName(String indexName) {
        if (TextIndexName.isText(indexName)) {
            final var field = TextIndexName.fieldOf(indexName);
            return !FieldPath.isCompound(field) && isIndexName(field);
        }
        return isIndexName(indexName);
    }

    private static boolean isIndexFieldName(String fieldName) {
        return fieldName != null && fieldName.matches(INDEX_FIELD_PATTERN);
    }

    static ValidationResult validateIndexName(String indexName) {
        if (!FieldPath.isCompound(indexName)) {
            return validateIndexFieldName(indexName);
        }
        final var fields = FieldPath.fieldsOf(indexName);
        if (fields.size() > MAX_INDEX_FIELDS || indexName.length() > MAX_INDEX_NAME_LENGTH) {
            return ValidationResult.fail("a compound index takes at most " + MAX_INDEX_FIELDS + " fields and "
                    + MAX_INDEX_NAME_LENGTH + " characters in all");
        }
        if (Set.copyOf(fields.stream().map(JsonUtils::stripTrailingDots).toList()).size() < fields.size()) {
            return ValidationResult.fail("a compound index can't name the same field twice");
        }
        for (final var field : fields) {
            final var valid = validateIndexFieldName(field);
            if (!valid.isValid()) {
                return valid;
            }
        }
        return ValidationResult.ok();
    }

    private static ValidationResult validateIndexFieldName(String fieldName) {
        if (isIndexFieldName(fieldName)) {
            return ValidationResult.ok();
        }
        return ValidationResult.fail("fieldName must be 1-64 characters from A-Z a-z 0-9 _ . -");
    }

    static ValidationResult validateProjectName(String projectName, boolean rejectAdmin) {
        if (projectName == null || projectName.isBlank()) {
            return ValidationResult.fail("projectName is required");
        }
        if (!isName(projectName)) {
            return ValidationResult.fail("projectName must be 3-64 alphanumeric characters, underscores, or hyphens");
        }
        if (rejectAdmin && isReservedProjectName(projectName)) {
            return ValidationResult.fail("projectName '" + projectName + "' is reserved");
        }
        return ValidationResult.ok();
    }

    static ValidationResult validateCollectionName(String collectionName) {
        if (collectionName == null || collectionName.isBlank()) {
            return ValidationResult.fail("collectionName is required");
        }
        if (!isName(collectionName)) {
            return ValidationResult
                    .fail("collectionName must be 3-64 alphanumeric characters, underscores, or hyphens");
        }
        return ValidationResult.ok();
    }
}
