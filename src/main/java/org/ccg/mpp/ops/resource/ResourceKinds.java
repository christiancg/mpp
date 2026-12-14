package org.ccg.mpp.ops.resource;

import java.util.List;

public final class ResourceKinds {
    public static final ConfigKind CONFIG = new ConfigKind();
    public static final SecretKind SECRET = new SecretKind();
    public static final ServiceKind SERVICE = new ServiceKind();
    private static final List<ResourceKind> ALL = List.of(CONFIG, SECRET, SERVICE);

    private ResourceKinds() {
    }

    public static ResourceKind of(String wireName) {
        for (final var kind : ALL) {
            if (kind.wireName().equals(wireName)) {
                return kind;
            }
        }
        return null;
    }
}
