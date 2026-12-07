package org.ccg.mpp.simplejs.host;

import java.io.InputStream;
import java.util.Map;

public record FetchRequest(String method, String url, Map<String, String> headers, byte[] body, long timeoutMillis,
        long maxResponseBytes, boolean privateAllowed, TlsSettings tls, InputStream bodyStream) {
    public FetchRequest(String method, String url, Map<String, String> headers, byte[] body, long timeoutMillis,
            long maxResponseBytes, boolean privateAllowed, TlsSettings tls) {
        this(method, url, headers, body, timeoutMillis, maxResponseBytes, privateAllowed, tls, null);
    }
}
