package org.ccg.mpp.ops.resource;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.ccg.mpp.config.ConfigKey;
import org.ccg.mpp.config.Configuration;
import org.ccg.mpp.ejson.EJson;
import org.ccg.mpp.ioc.IocContainer;
import org.ccg.mpp.ops.req.SaveResourceRequest;

final class StoredValues {
    private static final EJson eJson = IocContainer.get(EJson.class);
    private static final Configuration configuration = Configuration.getInstance();

    private StoredValues() {
    }

    static KindOutcome refusalOfCodeFields(SaveResourceRequest request) {
        if (request.getSource() != null) {
            return KindOutcome
                    .invalid("a " + request.getKind().toLowerCase(Locale.ROOT) + " takes a value, not a source");
        }
        if (request.getOptions() != null) {
            return KindOutcome.invalid("a " + request.getKind().toLowerCase(Locale.ROOT) + " takes no options");
        }
        return null;
    }

    static String serialized(SaveResourceRequest request) {
        return eJson.toJson(request.getValue());
    }

    static KindOutcome refusalOfSize(String serialized) {
        final var max = configuration.sizeValue(ConfigKey.RESOURCE_MAX_VALUE_BYTES);
        final var bytes = serialized.getBytes(StandardCharsets.UTF_8).length;
        return bytes > max
                ? KindOutcome.invalid("the value takes " + bytes + " bytes, over resourceMaxValueBytes (" + max + ")")
                : null;
    }
}
