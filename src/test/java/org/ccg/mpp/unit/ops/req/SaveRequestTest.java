package org.ccg.mpp.unit.ops.req;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.req.SaveRequest;
import org.junit.jupiter.api.Test;

public class SaveRequestTest {
    @Test
    public void test_create_save_request_with_valid_names() {
        String projectName = "testProject";
        String collName = "testCollection";

        SaveRequest saveRequest = new SaveRequest(projectName, collName);

        assertEquals(OperationType.SAVE, saveRequest.getType());
        assertEquals(projectName, saveRequest.getProjectName());
        assertEquals(collName, saveRequest.getCollectionName());
        assertNull(saveRequest.get_id());
        assertNull(saveRequest.getDocument());
    }

    @Test
    public void test_create_save_request_with_empty_project_name() {
        String projectName = "";
        String collName = "testCollection";

        SaveRequest saveRequest = new SaveRequest(projectName, collName);

        assertEquals(OperationType.SAVE, saveRequest.getType());
        assertEquals("", saveRequest.getProjectName());
        assertEquals(collName, saveRequest.getCollectionName());
        assertNull(saveRequest.get_id());
        assertNull(saveRequest.getDocument());
    }

    @Test
    public void test_getters_and_setters() {
        String projectName = "testProject";
        String collName = "testCollection";
        String id = "12345";
        JsonObject jsonObject = new JsonObject();
        jsonObject.addProperty("key", "value");

        SaveRequest saveRequest = new SaveRequest(projectName, collName);
        saveRequest.set_id(id);
        saveRequest.setDocument(jsonObject);

        assertEquals(OperationType.SAVE, saveRequest.getType());
        assertEquals(projectName, saveRequest.getProjectName());
        assertEquals(collName, saveRequest.getCollectionName());
        assertEquals(id, saveRequest.get_id());
        assertEquals(jsonObject, saveRequest.getDocument());
    }
}
