package org.ccg.mpp.simplejs.host;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Map;

public record FetchResponse(int status, String statusText, Map<String, String> headers, byte[] body, Charset charset) {
    public FetchResponse {
        body = body == null ? new byte[0] : body;
        charset = charset == null ? StandardCharsets.UTF_8 : charset;
    }

    public FetchResponse(int status, String statusText, Map<String, String> headers, String bodyText) {
        this(status, statusText, headers, bodyText == null ? null : bodyText.getBytes(StandardCharsets.UTF_8),
                StandardCharsets.UTF_8);
    }

    public String bodyText() {
        return new String(body, charset);
    }
}
