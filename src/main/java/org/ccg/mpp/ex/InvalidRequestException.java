package org.ccg.mpp.ex;

import org.ccg.mpp.ops.ErrorCode;
import org.ccg.mpp.ops.OperationType;

public class InvalidRequestException extends RuntimeException {
    private final OperationType requestType;

    public InvalidRequestException(Exception exception) {
        this(null, exception);
    }

    public InvalidRequestException(OperationType requestType, Exception exception) {
        super(ErrorCode.INVALID_REQUEST.getDefaultMessage(), exception);
        this.requestType = requestType;
    }

    public OperationType getRequestType() {
        return requestType;
    }
}
