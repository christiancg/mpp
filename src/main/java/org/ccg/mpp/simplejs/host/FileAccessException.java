package org.ccg.mpp.simplejs.host;

public final class FileAccessException extends RuntimeException {
    private final String systemCode;
    private final String errorCode;

    public FileAccessException(String systemCode, String errorCode, String message) {
        super(message);
        this.systemCode = systemCode;
        this.errorCode = errorCode;
    }

    public String systemCode() {
        return systemCode;
    }

    public String errorCode() {
        return errorCode;
    }
}
