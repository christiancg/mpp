package org.ccg.mpp.client.mcp;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

final class BundledResources {
    private BundledResources() {
    }

    static String read(String path) {
        try (var in = BundledResources.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("the jar has no resource " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read the resource " + path, e);
        }
    }
}
