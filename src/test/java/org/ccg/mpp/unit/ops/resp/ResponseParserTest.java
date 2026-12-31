package org.ccg.mpp.unit.ops.resp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.ccg.mpp.data.FileEncoding;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.resp.AggregateResponse;
import org.ccg.mpp.ops.resp.BulkSaveResponse;
import org.ccg.mpp.ops.resp.ConditionalDeleteResponse;
import org.ccg.mpp.ops.resp.ConditionalSaveResponse;
import org.ccg.mpp.ops.resp.DeleteResponse;
import org.ccg.mpp.ops.resp.FileInfo;
import org.ccg.mpp.ops.resp.FindByIdResponse;
import org.ccg.mpp.ops.resp.ListCollectionsResponse;
import org.ccg.mpp.ops.resp.ListFilesResponse;
import org.ccg.mpp.ops.resp.ListProjectsResponse;
import org.ccg.mpp.ops.resp.MakeDirectoryResponse;
import org.ccg.mpp.ops.resp.OperationResponse;
import org.ccg.mpp.ops.resp.ReadFileResponse;
import org.ccg.mpp.ops.resp.ResponseParser;
import org.ccg.mpp.ops.resp.SaveResponse;
import org.ccg.mpp.ops.resp.StartTransactionResponse;
import org.ccg.mpp.ops.resp.StatFileResponse;
import org.junit.jupiter.api.Test;

public class ResponseParserTest {
    private final EJson eJson = IocContainer.get(EJson.class);

    private OperationResponse roundTrip(OperationResponse response) {
        return ResponseParser.parseResponse(eJson.toJson(response));
    }

    private static JsonObject document(String id) {
        final var object = new JsonObject();
        object.add("_id", new JsonString(id));
        return object;
    }

    @Test
    public void test_parses_find_by_id_response() {
        final var parsed = roundTrip(new FindByIdResponse("ok", document("a")));
        final var response = assertInstanceOf(FindByIdResponse.class, parsed);
        assertEquals(OperationType.FIND_BY_ID, response.getType());
        assertEquals(OperationStatus.OK, response.getStatus());
        assertEquals("a", response.getDocument().get("_id").asJsonString().getValue());
    }

    @Test
    public void test_parses_save_response() {
        final var response = assertInstanceOf(SaveResponse.class, roundTrip(new SaveResponse("saved", "id-1")));
        assertEquals("id-1", response.get_id());
        assertEquals("saved", response.getMessage());
    }

    @Test
    public void test_parses_bulk_save_response() {
        final var parsed = roundTrip(new BulkSaveResponse("ok", List.of("a", "b"), List.of("c")));
        final var response = assertInstanceOf(BulkSaveResponse.class, parsed);
        assertEquals(List.of("a", "b"), response.getInsertedIds());
        assertEquals(List.of("c"), response.getUpdatedIds());
    }

    @Test
    public void test_parses_aggregate_response() {
        final var parsed = roundTrip(new AggregateResponse("ok", List.of(document("a"), document("b"))));
        final var response = assertInstanceOf(AggregateResponse.class, parsed);
        assertEquals(2, response.getResults().size());
        assertEquals("b", response.getResults().get(1).get("_id").asJsonString().getValue());
    }

    @Test
    public void test_parses_delete_response() {
        final var response = assertInstanceOf(DeleteResponse.class, roundTrip(new DeleteResponse("deleted")));
        assertEquals(OperationType.DELETE, response.getType());
    }

    @Test
    public void test_parses_a_conditional_save_response_with_its_count() {
        final var response = assertInstanceOf(ConditionalSaveResponse.class,
                roundTrip(new ConditionalSaveResponse(12L)));
        assertEquals(12L, response.getUpdatedCount());
        assertEquals("Updated 12 document(s)", response.getMessage());
        assertEquals(OperationType.SAVE, response.getType());
    }

    @Test
    public void test_parses_a_conditional_delete_response_with_its_count() {
        final var response = assertInstanceOf(ConditionalDeleteResponse.class,
                roundTrip(new ConditionalDeleteResponse(42L)));
        assertEquals(42L, response.getDeletedCount());
        assertEquals("Deleted 42 document(s)", response.getMessage());
    }

    @Test
    public void test_parses_list_collections_response() {
        final var parsed = roundTrip(new ListCollectionsResponse("ok", List.of("one", "two")));
        assertEquals(List.of("one", "two"), assertInstanceOf(ListCollectionsResponse.class, parsed).getCollections());
    }

    @Test
    public void test_parses_list_projects_response() {
        final var parsed = roundTrip(new ListProjectsResponse("ok", List.of("project1")));
        assertEquals(List.of("project1"), assertInstanceOf(ListProjectsResponse.class, parsed).getProjects());
    }

    // START_TRANSACTION round-trips as its own type because it carries a transactionId; the other two
    // carry nothing beyond the base fields, so they parse back as a plain OperationResponse.
    @Test
    public void test_parses_transaction_control_responses() {
        final var started = roundTrip(new StartTransactionResponse("ok", "tx-1"));
        assertEquals("tx-1", assertInstanceOf(StartTransactionResponse.class, started).getTransactionId());
        assertEquals(OperationType.COMMIT_TRANSACTION,
                roundTrip(OperationResponse.ok(OperationType.COMMIT_TRANSACTION, "ok")).getType());
        assertEquals(OperationType.ROLLBACK_TRANSACTION,
                roundTrip(OperationResponse.ok(OperationType.ROLLBACK_TRANSACTION, "ok")).getType());
    }

    @Test
    public void test_parses_error_response_preserving_error_code() {
        final var source = new OperationResponse(OperationType.SAVE, "nope", ErrorCode.NOT_COLLECTION_OWNER);
        final var parsed = roundTrip(source);
        assertEquals(OperationStatus.ERROR, parsed.getStatus());
        assertEquals("nope", parsed.getMessage());
        assertEquals("421-1", parsed.getErrorCode());
    }

    @Test
    public void test_unknown_error_code_falls_back_to_plain_response() {
        final var json = "{\"type\":\"SAVE\",\"status\":\"ERROR\",\"message\":\"boom\",\"errorCode\":\"999-9\"}";
        final var parsed = ResponseParser.parseResponse(json);
        assertEquals(OperationType.SAVE, parsed.getType());
        assertEquals(OperationStatus.ERROR, parsed.getStatus());
        assertEquals("boom", parsed.getMessage());
        assertNull(parsed.getErrorCode());
    }

    @Test
    public void test_error_response_without_error_code() {
        final var json = "{\"type\":\"DELETE\",\"status\":\"NOT_FOUND\",\"message\":\"gone\",\"errorCode\":null}";
        final var parsed = ResponseParser.parseResponse(json);
        assertEquals(OperationStatus.NOT_FOUND, parsed.getStatus());
        assertNull(parsed.getErrorCode());
    }

    @Test
    public void test_unmapped_operation_type_yields_base_response() {
        final var json = "{\"type\":\"REINDEX\",\"status\":\"OK\",\"message\":\"done\",\"errorCode\":null}";
        final var parsed = ResponseParser.parseResponse(json);
        assertEquals(OperationResponse.class, parsed.getClass());
        assertEquals(OperationType.REINDEX, parsed.getType());
        assertEquals("done", parsed.getMessage());
    }

    @Test
    public void test_missing_list_field_yields_empty_list() {
        final var json = "{\"type\":\"LIST_PROJECTS\",\"status\":\"OK\",\"message\":\"ok\"}";
        final var parsed = assertInstanceOf(ListProjectsResponse.class, ResponseParser.parseResponse(json));
        assertTrue(parsed.getProjects().isEmpty());
    }

    @Test
    public void test_null_object_field_yields_null() {
        final var json = "{\"type\":\"FIND_BY_ID\",\"status\":\"OK\",\"message\":\"ok\",\"document\":null}";
        final var parsed = assertInstanceOf(FindByIdResponse.class, ResponseParser.parseResponse(json));
        assertNull(parsed.getDocument());
    }

    @Test
    public void test_parses_the_file_responses_a_script_reads() {
        final var read = assertInstanceOf(ReadFileResponse.class,
                roundTrip(new ReadFileResponse("/a.bin", "42", 9, 3, "AQID", FileEncoding.BASE64, true)));
        assertEquals("/a.bin", read.getPath());
        assertEquals("42", read.getVersion());
        assertEquals(9, read.getSizeBytes());
        assertEquals(3, read.getOffset());
        assertEquals("AQID", read.getContent());
        assertEquals(FileEncoding.BASE64, read.getEncoding());
        assertTrue(read.isEof());
        final var info = new FileInfo("/d", "DIRECTORY", 0, "7", 1_700_000_000_000L);
        final var stat = assertInstanceOf(StatFileResponse.class, roundTrip(new StatFileResponse(info)));
        assertEquals("DIRECTORY", stat.getKind());
        assertEquals(1_700_000_000_000L, stat.getUpdatedAt());
        final var list = assertInstanceOf(ListFilesResponse.class,
                roundTrip(new ListFilesResponse(List.of(info, new FileInfo("/d/f", "FILE", 5, "8", 2L)), "/d/f")));
        assertEquals(2, list.getEntries().size());
        assertEquals("/d/f", list.getEntries().get(1).getPath());
        assertEquals(5, list.getEntries().get(1).getSizeBytes());
        assertEquals("/d/f", list.getNext());
        final var made = assertInstanceOf(MakeDirectoryResponse.class,
                roundTrip(new MakeDirectoryResponse("/x/y", "9", 2)));
        assertEquals(2, made.getCreatedCount());
        assertEquals("9", made.getVersion());
    }
}
