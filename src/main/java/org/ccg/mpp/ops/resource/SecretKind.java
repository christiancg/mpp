package org.ccg.mpp.ops.resource;

import org.ccg.mpp.data.ResourceDefinition;
import org.ccg.mpp.ejson.elements.JsonBoolean;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationType;
import org.ccg.mpp.ops.req.SaveResourceRequest;
import org.ccg.mpp.ops.resp.OperationResponse;

public final class SecretKind implements ResourceKind {
    public static final String SEALED_FIELD = "sealed";
    private static final ResourceKey resourceKey = IocContainer.get(ResourceKey.class);

    SecretKind() {
    }

    @Override
    public String wireName() {
        return ResourceDefinition.SECRET;
    }

    @Override
    public KindOutcome validated(SaveResourceRequest request, ResourceDefinition existing, String actingUser) {
        final var refusal = StoredValues.refusalOfCodeFields(request);
        if (refusal != null) {
            return refusal;
        }
        if (request.getPresealed() != null) {
            return adopted(request);
        }
        if (!request.hasValue()) {
            return existing == null
                    ? KindOutcome.invalid("a secret needs a value when it is created")
                    : KindOutcome.of(existing.getBody());
        }
        return sealed(request);
    }

    static KindOutcome sealed(SaveResourceRequest request) {
        final var plaintext = StoredValues.serialized(request);
        final var tooLarge = StoredValues.refusalOfSize(plaintext);
        if (tooLarge != null) {
            return tooLarge;
        }
        final var key = resourceKey.current();
        if (key == null) {
            return failed("no resource key is loaded, so the secret cannot be sealed (resourceKeyPath)");
        }
        return KindOutcome.of(bodyOf(SecretSealer.seal(key, request.getProjectName(), request.getName(), plaintext)));
    }

    private static KindOutcome adopted(SaveResourceRequest request) {
        final var key = resourceKey.current();
        if (key == null) {
            return failed("no resource key is loaded, so the forwarded secret cannot be checked (resourceKeyPath)");
        }
        final var sealed = request.getPresealed();
        final var keyId = SecretSealer.keyIdOf(sealed);
        if (!key.keyId().equals(keyId)) {
            return failed("the forwarded secret is sealed with resource key " + keyId + ", and this node's is "
                    + key.keyId());
        }
        final String plaintext;
        try {
            plaintext = SecretSealer.unseal(key, request.getProjectName(), request.getName(), sealed);
        } catch (SecretUnsealException tampered) {
            return failed("the forwarded secret cannot be unsealed: " + tampered.getMessage());
        }
        final var tooLarge = StoredValues.refusalOfSize(plaintext);
        return tooLarge != null ? tooLarge : KindOutcome.of(bodyOf(sealed));
    }

    private static JsonObject bodyOf(JsonObject sealed) {
        final var body = new JsonObject();
        body.add(SEALED_FIELD, sealed);
        return body;
    }

    private static KindOutcome failed(String reason) {
        return KindOutcome.refused(new OperationResponse(OperationType.SAVE_RESOURCE,
                ErrorCode.ERROR_SAVING_RESOURCE.getDefaultMessage() + ": " + reason, ErrorCode.ERROR_SAVING_RESOURCE));
    }

    @Override
    public JsonObject listed(ResourceDefinition definition, ListingView view) {
        final var json = view.base(definition);
        json.add("hasValue", JsonBoolean.of(definition.bodyValue(SEALED_FIELD) != null));
        return json;
    }
}
