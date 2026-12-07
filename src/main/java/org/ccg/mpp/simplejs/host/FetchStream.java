package org.ccg.mpp.simplejs.host;

import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.Map;

public record FetchStream(int status, String statusText, Map<String, String> headers, Charset charset, InputStream body,
        Runnable onClose) {
}
