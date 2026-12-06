package org.ccg.mpp.simplejs.builtins.web;

final class ResponseState extends BodyState {
    private int status = 200;
    private String statusText = "";
    private String type = "default";
    private String url = "";

    int getStatus() {
        return status;
    }

    void setStatus(int status) {
        this.status = status;
    }

    boolean isOk() {
        return status >= 200 && status < 300;
    }

    String getStatusText() {
        return statusText;
    }

    void setStatusText(String statusText) {
        this.statusText = statusText;
    }

    String getType() {
        return type;
    }

    void setType(String type) {
        this.type = type;
    }

    String getUrl() {
        return url;
    }

    void setUrl(String url) {
        this.url = url;
    }

    ResponseState copy() {
        final var copy = new ResponseState();
        copyBodyInto(copy);
        copy.status = status;
        copy.statusText = statusText;
        copy.type = type;
        copy.url = url;
        return copy;
    }
}
