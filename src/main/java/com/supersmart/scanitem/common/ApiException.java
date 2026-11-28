package com.supersmart.scanitem.common;

/** A business error that maps 1:1 to an {@link ErrorCode} (HTTP status + code in the body). */
public class ApiException extends RuntimeException {

    private final ErrorCode code;

    public ApiException(ErrorCode code, String detail) {
        super(detail);
        this.code = code;
    }

    public ErrorCode code() {
        return code;
    }
}
