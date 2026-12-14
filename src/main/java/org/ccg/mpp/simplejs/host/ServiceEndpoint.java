package org.ccg.mpp.simplejs.host;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBaseElement;

public interface ServiceEndpoint {
    List<String> exports();

    CompletableFuture<JsonBaseElement> call(String function, JsonArray arguments, long deadlineNanos);
}
