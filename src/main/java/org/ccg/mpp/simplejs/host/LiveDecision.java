package org.ccg.mpp.simplejs.host;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import org.ccg.mpp.ejson.elements.JsonArray;
import org.ccg.mpp.ejson.elements.JsonObject;

public final class LiveDecision {
    public static final String DEFAULT_EVENT = "message";
    public static final String END_EVENT = "end";

    public record LiveQuery(String projectName, String collectionName, JsonArray pipeline) {
    }

    public record Stream(Map<String, LiveQuery> queries, JsonObject headers, LiveQuery whileQuery) {
        public Stream {
            queries = Collections.unmodifiableMap(new LinkedHashMap<>(queries));
        }
    }

    private final int maxQueries;
    private Stream outcome;

    public LiveDecision(int maxQueries) {
        this.maxQueries = maxQueries;
    }

    public synchronized void decide(Stream decided) {
        if (outcome != null) {
            throw new IllegalStateException("stream() was already called");
        }
        outcome = decided;
    }

    public synchronized Stream outcome() {
        return outcome;
    }

    public int maxQueries() {
        return maxQueries;
    }
}
