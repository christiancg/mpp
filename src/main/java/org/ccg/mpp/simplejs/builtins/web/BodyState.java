package org.ccg.mpp.simplejs.builtins.web;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import org.ccg.mpp.simplejs.values.JsObject;

class BodyState {
    private byte[] body;
    private Charset charset = StandardCharsets.UTF_8;
    private HeadersState headers = new HeadersState();
    private boolean used;
    private JsObject headersObject;
    private JsObject stream;
    private NetworkBody networkBody;

    byte[] getBody() {
        return body;
    }

    void setBody(byte[] body) {
        this.body = body;
    }

    boolean hasBody() {
        return body != null || stream != null;
    }

    JsObject getStream() {
        return stream;
    }

    NetworkBody getNetworkBody() {
        return networkBody;
    }

    void setNetworkBody(NetworkBody networkBody) {
        this.networkBody = networkBody;
    }

    void setStream(JsObject stream) {
        this.stream = stream;
        body = null;
    }

    Charset getCharset() {
        return charset;
    }

    void setCharset(Charset charset) {
        this.charset = charset;
    }

    public HeadersState getHeaders() {
        return headers;
    }

    void setHeaders(HeadersState headers) {
        this.headers = headers;
        headersObject = null;
    }

    JsObject getHeadersObject() {
        return headersObject;
    }

    void setHeadersObject(JsObject headersObject) {
        this.headersObject = headersObject;
    }

    boolean isUsed() {
        return used;
    }

    byte[] consume() {
        used = body != null;
        return body == null ? new byte[0] : body;
    }

    void copyBodyInto(BodyState target) {
        target.body = body == null ? null : body.clone();
        target.stream = stream;
        target.networkBody = networkBody;
        target.charset = charset;
        target.headers = headers.copy();
        if (headers.isImmutable()) {
            target.headers.markImmutable();
        }
    }
}
