package org.ccg.mpp.ops.resource;

import java.util.Map;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ejson.elements.JsonBaseElement;
import org.ccg.mpp.ejson.elements.JsonNumber;
import org.ccg.mpp.ejson.elements.JsonObject;

final class ServiceOptions {
    static final String IDLE_TIMEOUT_MS = "idleTimeoutMs";
    static final String CALL_TIMEOUT_MS = "callTimeoutMs";
    static final String MAX_PENDING_CALLS = "maxPendingCalls";
    private static final Configuration configuration = Configuration.getInstance();
    private static final Map<String, ConfigKey> CEILINGS = Map.of(CALL_TIMEOUT_MS,
            ConfigKey.SERVICE_MAX_CALL_TIMEOUT_MS, MAX_PENDING_CALLS, ConfigKey.SERVICE_MAX_PENDING_CALLS);

    private ServiceOptions() {
    }

    static KindOutcome validated(JsonObject options) {
        final var normalized = new JsonObject();
        if (options == null) {
            return KindOutcome.of(normalized);
        }
        for (final var entry : options.entrySet()) {
            final var name = entry.getKey();
            if (!IDLE_TIMEOUT_MS.equals(name) && !CEILINGS.containsKey(name)) {
                return KindOutcome.invalid("unknown service option '" + name + "'");
            }
            final var value = wholeNumber(entry.getValue());
            if (value == null || value < 1) {
                return KindOutcome.invalid("the service option '" + name + "' must be a whole number of at least 1");
            }
            final var ceiling = CEILINGS.get(name);
            final var max = ceilingOf(ceiling);
            if (value > max) {
                return KindOutcome
                        .invalid("the service option '" + name + "' is over " + ceiling.key() + " (" + max + ")");
            }
            normalized.add(name, new JsonNumber(value));
        }
        return KindOutcome.of(normalized);
    }

    private static long ceilingOf(ConfigKey ceiling) {
        if (ceiling == null) {
            return Long.MAX_VALUE;
        }
        return ceiling == ConfigKey.SERVICE_MAX_PENDING_CALLS
                ? configuration.intValue(ceiling)
                : configuration.longValue(ceiling);
    }

    private static Long wholeNumber(JsonBaseElement element) {
        if (element == null || !element.isJsonNumber()) {
            return null;
        }
        final var number = element.asJsonNumber().getValue().doubleValue();
        return number == Math.rint(number) && Math.abs(number) < 1e15 ? (long) number : null;
    }
}
