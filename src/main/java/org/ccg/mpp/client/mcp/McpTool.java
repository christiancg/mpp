package org.ccg.mpp.client.mcp;

import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ejson.elements.JsonString;

public record McpTool(String name, String operation, String title, String description, String reference,
        boolean adminOnly, JsonObject annotations, JsonObject inputSchema) {
    public boolean isWire() {
        return operation != null;
    }

    public JsonObject listing() {
        final var listing = new JsonObject();
        listing.add("name", new JsonString(name));
        listing.add("title", new JsonString(title));
        listing.add("description", new JsonString(
                reference == null ? description : description + " Field reference: resource " + reference + "."));
        listing.add("inputSchema", inputSchema);
        listing.add("annotations", annotations);
        return listing;
    }
}
