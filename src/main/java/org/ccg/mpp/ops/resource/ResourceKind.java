package org.ccg.mpp.ops.resource;

import org.ccg.mpp.data.ResourceDefinition;
import org.ccg.mpp.ejson.elements.JsonObject;
import org.ccg.mpp.ops.req.SaveResourceRequest;

public sealed interface ResourceKind permits ConfigKind, SecretKind, ServiceKind {
    String wireName();

    KindOutcome validated(SaveResourceRequest request, ResourceDefinition existing, String actingUser);

    JsonObject listed(ResourceDefinition definition, ListingView view);

    default void retired(String projectName, ResourceDefinition definition) {
    }
}
