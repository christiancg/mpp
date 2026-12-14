package org.ccg.mpp.ops.resource;

import java.util.concurrent.CompletableFuture;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBaseElement;

record ServiceCall(String function, JsonArray arguments, CompletableFuture<JsonBaseElement> answer) {
    ServiceCall(String function, JsonArray arguments) {
        this(function, arguments, new CompletableFuture<>());
    }

    boolean isWaiting() {
        return !answer.isDone();
    }
}
