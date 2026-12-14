package org.ccg.mpp.simplejs;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonBaseElement;

public interface ScriptService {
    List<String> exports();

    CompletableFuture<JsonBaseElement> call(String function, JsonArray arguments);

    void serve();

    void end();
}
