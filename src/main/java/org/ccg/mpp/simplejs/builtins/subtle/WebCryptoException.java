package org.ccg.mpp.simplejs.builtins.subtle;

import java.io.Serial;

public final class WebCryptoException extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;

    private final String domName;

    private WebCryptoException(String domName, String message) {
        super(message);
        this.domName = domName;
    }

    public String getDomName() {
        return domName;
    }

    static WebCryptoException notSupported(String message) {
        return new WebCryptoException("NotSupportedError", message);
    }

    static WebCryptoException syntax(String message) {
        return new WebCryptoException("SyntaxError", message);
    }

    static WebCryptoException invalidAccess(String message) {
        return new WebCryptoException("InvalidAccessError", message);
    }

    static WebCryptoException data(String message) {
        return new WebCryptoException("DataError", message);
    }

    static WebCryptoException operation(String message) {
        return new WebCryptoException("OperationError", message);
    }
}
