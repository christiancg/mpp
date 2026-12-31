package org.ccg.mpp.ops;

import java.io.IOException;
import java.util.List;
import org.ccg.mpp.cache.Cache;
import org.ccg.mpp.concurrency.ResourceLocking;
import org.ccg.mpp.config.Globals;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ex.MetadataReadException;
import org.ccg.mpp.fs.FileSystem;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.admin.AdminRecordKey;
import org.ccg.mpp.ops.admin.AdminStamp;
import org.ccg.mpp.ops.admin.StoredDefinitions;
import org.ccg.mpp.ops.req.DeleteSchemaRequest;
import org.ccg.mpp.ops.req.GetSchemaRequest;
import org.ccg.mpp.ops.req.SaveSchemaRequest;
import org.ccg.mpp.ops.resp.GetSchemaResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.SaveSchemaResponse;

// Save and delete callers hold the collection write lock over the file write and cache update; get, its read lock.
public final class SchemaOperationHelper {
    private static final FileSystem fs = IocContainer.get(FileSystem.class);
    private static final Cache cache = IocContainer.get(Cache.class);
    private static final EJson eJson = IocContainer.get(EJson.class);
    private static final ResourceLocking locks = IocContainer.get(ResourceLocking.class);

    private SchemaOperationHelper() {
    }

    public static OperationResponse processSaveSchema(SaveSchemaRequest request) {
        return OperationLocks.withCollectionLock(request.getProjectName(), request.getCollectionName(),
                OperationType.SAVE_SCHEMA, ErrorCode.ERROR_SAVING_SCHEMA, () -> executeSaveSchema(request));
    }

    public static OperationResponse processDeleteSchema(DeleteSchemaRequest request) {
        return OperationLocks.withCollectionLock(request.getProjectName(), request.getCollectionName(),
                OperationType.DELETE_SCHEMA, ErrorCode.ERROR_DELETING_SCHEMA, () -> executeDeleteSchema(request));
    }

    public static OperationResponse executeSaveSchema(SaveSchemaRequest request) throws IOException {
        final var projectName = request.getProjectName();
        final var collName = request.getCollectionName();
        if (cache.getAdminCollectionEntry(projectName, collName) == null) {
            return new OperationResponse(OperationType.SAVE_SCHEMA, "Collection '" + collName + "' not found",
                    ErrorCode.COLLECTION_NOT_FOUND);
        }
        final var schema = request.getSchema();
        final var capViolation = SchemaPatternCaps.violationOf(schema);
        if (capViolation != null) {
            return new OperationResponse(OperationType.SAVE_SCHEMA, capViolation.message(), capViolation.code());
        }
        final var validation = eJson.validateSchema(schema);
        if (!validation.isValid()) {
            return new OperationResponse(OperationType.SAVE_SCHEMA,
                    ErrorCode.INVALID_SCHEMA.getDefaultMessage() + ": " + String.join("; ", validation.getErrors()),
                    ErrorCode.INVALID_SCHEMA);
        }
        if (eJson.schemaExpandedNodeCount(schema,
                Globals.MAX_SCHEMA_EXPANDED_NODES) > Globals.MAX_SCHEMA_EXPANDED_NODES) {
            return new OperationResponse(OperationType.SAVE_SCHEMA,
                    ErrorCode.SCHEMA_TOO_COMPLEX.getDefaultMessage() + ": it expands to more than "
                            + Globals.MAX_SCHEMA_EXPANDED_NODES + " schema nodes once its references are followed",
                    ErrorCode.SCHEMA_TOO_COMPLEX);
        }
        StoredDefinitions.writeSchema(projectName, collName, schema);
        cache.putCollectionSchema(projectName, collName, schema);
        return new SaveSchemaResponse("Collection schema saved successfully", validation.getWarnings());
    }

    public static OperationResponse executeDeleteSchema(DeleteSchemaRequest request) throws IOException {
        final var projectName = request.getProjectName();
        final var collName = request.getCollectionName();
        if (cache.getAdminCollectionEntry(projectName, collName) == null) {
            return new OperationResponse(OperationType.DELETE_SCHEMA, "Collection '" + collName + "' not found",
                    ErrorCode.COLLECTION_NOT_FOUND);
        }
        if (fs.metadataFiles().deleteCollectionSchema(projectName, collName)) {
            AdminStamp.tombstone(AdminRecordKey.schema(projectName, collName));
        }
        cache.removeCollectionSchema(projectName, collName);
        return OperationResponse.ok(OperationType.DELETE_SCHEMA, "Collection schema deleted successfully");
    }

    public static OperationResponse processGetSchema(GetSchemaRequest request) {
        final var projectName = request.getProjectName();
        final var collName = request.getCollectionName();
        final var collIdentifier = Cache.getCollectionIdentifier(projectName, collName);
        final var response = OperationLocks.withReadLocks(false, List.of(collIdentifier), OperationType.GET_SCHEMA,
                ErrorCode.ERROR_GETTING_SCHEMA, () -> executeGetSchema(request));
        if (ErrorCode.COLLECTION_NOT_FOUND.getCode().equals(response.getErrorCode())
                && cache.getAdminCollectionEntry(projectName, collName) == null) {
            locks.removeCollectionLock(projectName, collName);
        }
        return response;
    }

    private static OperationResponse executeGetSchema(GetSchemaRequest request) {
        final var projectName = request.getProjectName();
        final var collName = request.getCollectionName();
        if (cache.getAdminCollectionEntry(projectName, collName) == null) {
            return new OperationResponse(OperationType.GET_SCHEMA, "Collection '" + collName + "' not found",
                    ErrorCode.COLLECTION_NOT_FOUND);
        }
        final JsonObject schema;
        try {
            schema = cache.getCollectionSchema(projectName, collName);
        } catch (MetadataReadException e) {
            return new OperationResponse(OperationType.GET_SCHEMA, ErrorCode.SCHEMA_UNAVAILABLE);
        }
        if (schema == null) {
            return new OperationResponse(OperationType.GET_SCHEMA, ErrorCode.SCHEMA_NOT_FOUND);
        }
        return new GetSchemaResponse("Ok", schema.deepCopy());
    }
}
