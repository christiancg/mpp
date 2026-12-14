package org.ccg.mpp.ops.resource;

import org.ccg.mpp.data.ResourceDefinition;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.req.OperationRequest;
import org.ccg.mpp.ops.req.SaveResourceRequest;
import org.ccg.mpp.ops.resp.OperationResponse;

public final class SecretForwarding {
    private static final String VALUE_FIELD = "value";
    private static final EJson eJson = IocContainer.get(EJson.class);

    private SecretForwarding() {
    }

    public record Sealed(String forwardBody, JsonObject sealed, OperationResponse refusal) {
    }

    public static Sealed sealBeforeForwarding(OperationRequest request, String rawJson) {
        if (!(request instanceof SaveResourceRequest save) || !ResourceDefinition.SECRET.equals(save.getKind())
                || !save.hasValue()) {
            return new Sealed(rawJson, null, null);
        }
        final var invalid = StoredValues.refusalOfCodeFields(save);
        final var outcome = invalid != null ? invalid : SecretKind.sealed(save);
        if (outcome.refusal() != null) {
            return new Sealed(null, null, outcome.refusal());
        }
        final var withoutValue = eJson.fromJson(rawJson, JsonObject.class);
        withoutValue.remove(VALUE_FIELD);
        return new Sealed(eJson.toJson(withoutValue), outcome.body().get(SecretKind.SEALED_FIELD).asJsonObject(), null);
    }

    public static void adoptForwarded(OperationRequest parsed, JsonObject sealed) {
        if (sealed != null && parsed instanceof SaveResourceRequest save) {
            save.setPresealed(sealed);
        }
    }
}
