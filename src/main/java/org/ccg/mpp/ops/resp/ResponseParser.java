package org.ccg.mpp.ops.resp;

import java.util.ArrayList;
import java.util.List;
import org.ccg.mpp.data.FileEncoding;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;

public final class ResponseParser {
    private ResponseParser() {
    }

    private static final EJson eJson = IocContainer.get(EJson.class);
    private static final String PATH = "path";
    private static final String VERSION = "version";
    private static final String SIZE_BYTES = "sizeBytes";

    public static OperationResponse parseResponse(final String json) {
        final var object = eJson.fromJson(json, JsonObject.class);
        final var type = OperationType.valueOf(text(object, "type"));
        final var status = OperationStatus.valueOf(text(object, "status"));
        final var message = text(object, "message");
        if (status != OperationStatus.OK) {
            final var errorCode = ErrorCode.byCode(text(object, "errorCode"));
            return errorCode != null
                    ? new OperationResponse(type, message, errorCode)
                    : new OperationResponse(type, status, message);
        }
        return switch (type) {
            case FIND_BY_ID -> new FindByIdResponse(message, document(object));
            case AGGREGATE -> new AggregateResponse(message, results(object));
            case SAVE -> saveResponse(object, message);
            case BULK_SAVE ->
                new BulkSaveResponse(message, strings(object, "insertedIds"), strings(object, "updatedIds"));
            case DELETE -> deleteResponse(object, message);
            case LIST_COLLECTIONS -> new ListCollectionsResponse(message, strings(object, "collections"));
            case LIST_PROJECTS -> new ListProjectsResponse(message, strings(object, "projects"));
            case START_TRANSACTION -> new StartTransactionResponse(message, text(object, "transactionId"));
            case READ_FILE -> new ReadFileResponse(text(object, PATH), text(object, VERSION),
                    number(object, SIZE_BYTES), number(object, "offset"), text(object, "content"),
                    FileEncoding.parse(text(object, "encoding")), reachesEnd(object));
            case STAT_FILE -> new StatFileResponse(fileInfo(object));
            case LIST_FILES -> new ListFilesResponse(fileInfos(object), text(object, "next"));
            case MAKE_DIRECTORY -> new MakeDirectoryResponse(text(object, PATH), text(object, VERSION),
                    (int) number(object, "createdCount"));
            default -> new OperationResponse(type, status, message);
        };
    }

    private static FileInfo fileInfo(final JsonObject object) {
        return new FileInfo(text(object, PATH), text(object, "kind"), number(object, SIZE_BYTES), text(object, VERSION),
                number(object, "updatedAt"));
    }

    private static List<FileInfo> fileInfos(final JsonObject object) {
        final var entries = new ArrayList<FileInfo>();
        for (final var element : array(object, "entries")) {
            entries.add(fileInfo(element.asJsonObject()));
        }
        return entries;
    }

    private static boolean reachesEnd(final JsonObject object) {
        final var value = value(object, "eof");
        return value != null && value.asJsonBoolean().getValue();
    }

    private static long number(final JsonObject object, final String field) {
        final var value = value(object, field);
        return value == null ? 0L : value.asJsonNumber().getValue().longValue();
    }

    private static OperationResponse saveResponse(final JsonObject object, final String message) {
        final var updatedCount = value(object, "updatedCount");
        return updatedCount != null && updatedCount.isJsonNumber()
                ? new ConditionalSaveResponse(updatedCount.asJsonNumber().getValue().longValue())
                : new SaveResponse(message, text(object, "_id"));
    }

    private static DeleteResponse deleteResponse(final JsonObject object, final String message) {
        final var deletedCount = value(object, "deletedCount");
        return deletedCount != null && deletedCount.isJsonNumber()
                ? new ConditionalDeleteResponse(deletedCount.asJsonNumber().getValue().longValue())
                : new DeleteResponse(message);
    }

    private static String text(final JsonObject object, final String field) {
        final var value = value(object, field);
        return value == null ? null : value.asJsonString().getValue();
    }

    private static JsonObject document(final JsonObject object) {
        final var value = value(object, "document");
        return value == null ? null : value.asJsonObject();
    }

    private static List<String> strings(final JsonObject object, final String field) {
        final var result = new ArrayList<String>();
        for (final var element : array(object, field)) {
            result.add(element.asJsonString().getValue());
        }
        return result;
    }

    private static List<JsonObject> results(final JsonObject object) {
        final var list = new ArrayList<JsonObject>();
        for (final var element : array(object, "results")) {
            list.add(element.asJsonObject());
        }
        return list;
    }

    private static JsonArray array(final JsonObject object, final String field) {
        final var value = value(object, field);
        return value == null ? new JsonArray() : value.asJsonArray();
    }

    private static JsonBaseElement value(final JsonObject object, final String field) {
        if (!object.has(field)) {
            return null;
        }
        final var value = object.get(field);
        return value == null || value.getJsonType() == JsonBaseElement.JsonType.NULL ? null : value;
    }
}
