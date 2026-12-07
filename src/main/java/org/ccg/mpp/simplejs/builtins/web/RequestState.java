package org.ccg.mpp.simplejs.builtins.web;

import org.ccg.mpp.simplejs.values.JsObject;

public final class RequestState extends BodyState {
    private String url;
    private String method = "GET";
    private String redirect = "follow";
    private JsObject signal;

    public String getUrl() {
        return url;
    }

    void setUrl(String url) {
        this.url = url;
    }

    public String getMethod() {
        return method;
    }

    void setMethod(String method) {
        this.method = method;
    }

    String getRedirect() {
        return redirect;
    }

    void setRedirect(String redirect) {
        this.redirect = redirect;
    }

    public JsObject getSignal() {
        return signal;
    }

    void setSignal(JsObject signal) {
        this.signal = signal;
    }

    public byte[] copyOfBody() {
        final var body = getBody();
        return body == null ? null : body.clone();
    }

    RequestState copy() {
        final var copy = new RequestState();
        copyBodyInto(copy);
        copy.url = url;
        copy.method = method;
        copy.redirect = redirect;
        copy.signal = signal;
        return copy;
    }
}
