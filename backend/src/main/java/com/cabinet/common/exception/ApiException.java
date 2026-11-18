package com.cabinet.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Business error thrown by services. The message becomes the problem's {@code detail}, so it must be safe
 * to show to the client (no internal data, no personal data).
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final ErrorCode code;

    public ApiException(HttpStatus status, ErrorCode code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public ErrorCode getCode() {
        return code;
    }
}
