package org.ccg.mpp.unit.ops.resp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Arrays;
import java.util.List;
import org.ccg.mpp.ops.OperationStatus;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.resp.BulkSaveResponse;
import org.junit.jupiter.api.Test;

public class BulkSaveResponseTest {
    @Test
    public void test_bulk_save_response_with_non_empty_lists() {
        List<String> inserted = Arrays.asList("doc1", "doc2");
        List<String> updated = Arrays.asList("doc3", "doc4");
        String message = "Successfully saved documents";

        BulkSaveResponse response = new BulkSaveResponse(message, inserted, updated);

        assertEquals(OperationType.BULK_SAVE, response.getType());
        assertEquals(OperationStatus.OK, response.getStatus());
        assertEquals(message, response.getMessage());
        assertEquals(inserted, response.getInsertedIds());
        assertEquals(updated, response.getUpdatedIds());
    }

    @Test
    public void test_bulk_save_response_with_null_inserted_list() {
        List<String> updated = List.of("doc1");
        String message = "Partially saved documents";

        BulkSaveResponse response = new BulkSaveResponse(message, null, updated);

        assertEquals(OperationType.BULK_SAVE, response.getType());
        assertEquals(OperationStatus.OK, response.getStatus());
        assertEquals(message, response.getMessage());
        assertNull(response.getInsertedIds());
        assertEquals(updated, response.getUpdatedIds());
    }

    @Test
    public void test_bulk_save_response_getters_and_setters() {
        List<String> inserted = Arrays.asList("item1", "item2");
        List<String> updated = Arrays.asList("item3", "item4");
        String message = "Operation completed";

        BulkSaveResponse response = new BulkSaveResponse(message, inserted, updated);

        assertEquals(OperationType.BULK_SAVE, response.getType());
        assertEquals(OperationStatus.OK, response.getStatus());
        assertEquals(message, response.getMessage());
        assertEquals(inserted, response.getInsertedIds());
        assertEquals(updated, response.getUpdatedIds());

        List<String> newInserted = List.of("item5");
        List<String> newUpdated = List.of("item6");
        response.setInsertedIds(newInserted);
        response.setUpdatedIds(newUpdated);

        assertEquals(newInserted, response.getInsertedIds());
        assertEquals(newUpdated, response.getUpdatedIds());
    }
}
