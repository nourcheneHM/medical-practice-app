package com.cabinet.common.exception;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;

/**
 * Business error thrown by services. The message becomes the problem's {@code detail}, so it must be safe
 * to show to the client (no internal data, no personal data). Extra properties (e.g. the file numbers of
 * possible duplicates) are added to the problem body.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final ErrorCode code;
    private final List<Map<String, String>> errors;
    private final Map<String, Object> properties = new LinkedHashMap<>();
    private final Map<String, String> headers = new LinkedHashMap<>();

    public ApiException(HttpStatus status, ErrorCode code, String message) {
        this(status, code, message, List.of());
    }

    public ApiException(HttpStatus status, ErrorCode code, String message, List<Map<String, String>> errors) {
        super(message);
        this.status = status;
        this.code = code;
        this.errors = List.copyOf(errors);
    }

    /** 400 VALIDATION_FAILED for a rule that Bean Validation cannot express (e.g. "new password differs"). */
    public static ApiException fieldError(String field, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "Request validation failed.",
                List.of(Map.of("field", field, "message", message)));
    }

    public static ApiException notFound(String what) {
        return new ApiException(HttpStatus.NOT_FOUND, ErrorCode.NOT_FOUND, what + " not found.");
    }

    public static ApiException conflict(ErrorCode code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }

    /** Adds a property to the problem body (never personal data beyond what the caller may already see). */
    public ApiException with(String name, Object value) {
        properties.put(name, value);
        return this;
    }

    /** Adds an HTTP response header (e.g. {@code Retry-After}). */
    public ApiException withHeader(String name, String value) {
        headers.put(name, value);
        return this;
    }

    public Map<String, String> getHeaders() {
        return headers;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public ErrorCode getCode() {
        return code;
    }

    public List<Map<String, String>> getErrors() {
        return errors;
    }

    public Map<String, Object> getProperties() {
        return properties;
    }
}
