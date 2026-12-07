package org.ccg.mpp.simplejs.host;

import java.io.ByteArrayInputStream;

public interface NetworkAccess {
    FetchResponse fetch(FetchRequest request);

    default FetchStream open(FetchRequest request) {
        final var response = fetch(request);
        return new FetchStream(response.status(), response.statusText(), response.headers(), response.charset(),
                new ByteArrayInputStream(response.body()), () -> {
                });
    }
}
