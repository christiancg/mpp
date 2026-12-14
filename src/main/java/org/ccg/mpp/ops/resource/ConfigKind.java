package org.ccg.mpp.ops.resource;

import org.ccg.mpp.data.ResourceDefinition;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.req.SaveResourceRequest;

public final class ConfigKind implements ResourceKind {
    public static final String VALUE_FIELD = "value";

    ConfigKind() {
    }

    @Override
    public String wireName() {
        return ResourceDefinition.CONFIG;
    }

    @Override
    public KindOutcome validated(SaveResourceRequest request, ResourceDefinition existing, String actingUser) {
        final var refusal = StoredValues.refusalOfCodeFields(request);
        if (refusal != null) {
            return refusal;
        }
        if (!request.hasValue()) {
            return KindOutcome.invalid("a config needs a value");
        }
        final var tooLarge = StoredValues.refusalOfSize(StoredValues.serialized(request));
        if (tooLarge != null) {
            return tooLarge;
        }
        final var body = new JsonObject();
        body.add(VALUE_FIELD, request.getValue().deepCopy());
        return KindOutcome.of(body);
    }

    @Override
    public JsonObject listed(ResourceDefinition definition, ListingView view) {
        final var json = view.base(definition);
        if (view.includeValues()) {
            json.add(VALUE_FIELD, definition.bodyValue(VALUE_FIELD));
        }
        return json;
    }
}
