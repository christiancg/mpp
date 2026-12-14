package org.ccg.mpp.ops.resource;

import org.ccg.mpp.data.ResourceDefinition;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonNull;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;

public record ListingView(String projectName, boolean includeValues) {
    JsonObject base(ResourceDefinition definition) {
        final var json = new JsonObject();
        json.add("name", new JsonString(definition.getName()));
        json.add("kind", new JsonString(definition.getKind()));
        json.add("description", textOrNull(definition.getDescription()));
        json.add("enabled", JsonBoolean.of(definition.isEnabled()));
        json.add("version", new JsonNumber(definition.getVersion()));
        json.add("createdAt", new JsonNumber(definition.getCreatedAt()));
        json.add("updatedAt", new JsonNumber(definition.getUpdatedAt()));
        json.add("updatedBy", textOrNull(definition.getUpdatedBy()));
        json.add("disabledReason", textOrNull(definition.getDisabledReason()));
        return json;
    }

    private static JsonBaseElement textOrNull(String text) {
        return text == null ? JsonNull.INSTANCE : new JsonString(text);
    }
}
