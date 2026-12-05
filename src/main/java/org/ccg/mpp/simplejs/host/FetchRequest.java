package org.ccg.mpp.simplejs.host;

import java.util.Map;

public record FetchRequest(String method, String url, Map<String, String> headers, byte[] body, long timeoutMillis,
        long maxResponseBytes, boolean privateAllowed, TlsSettings tls) {
}
