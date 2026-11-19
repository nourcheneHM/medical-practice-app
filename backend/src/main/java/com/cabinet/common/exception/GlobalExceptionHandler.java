package com.cabinet.common.exception;

import jakarta.validation.ConstraintViolationException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Converts every exception raised inside Spring MVC into RFC 7807 problem+json with a stable {@code code}
 * (see docs/api-conventions.md). Unexpected errors are logged server-side and never leak details.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** Unique constraints whose violation has a specific, documented meaning for the client. */
    private static final Map<String, ErrorCode> CONSTRAINT_CODES = Map.ofEntries(
            Map.entry("users_email_lower_uq", ErrorCode.EMAIL_ALREADY_EXISTS),
            Map.entry("users_verified_phone_uq", ErrorCode.PHONE_ALREADY_VERIFIED),
            Map.entry("patient_user_id_uq", ErrorCode.PATIENT_ALREADY_LINKED),
            Map.entry("dpa_active_uq", ErrorCode.ASSIGNMENT_EXISTS),
            Map.entry("appointment_doctor_no_overlap", ErrorCode.SLOT_CONFLICT),
            Map.entry("appointment_patient_no_overlap", ErrorCode.PATIENT_OVERLAP),
            Map.entry("appointment_doctor_unavailable", ErrorCode.SLOT_UNAVAILABLE),
            Map.entry("unavailability_appointment_conflict", ErrorCode.UNAVAILABILITY_CONFLICT),
            Map.entry("consultation_finalized_locked", ErrorCode.CONSULTATION_FINALIZED),
            // Phase 6: the database is the last line of defence behind the service checks
            Map.entry("invoice_one_per_appointment", ErrorCode.INVOICE_ALREADY_EXISTS),
            Map.entry("invoice_line_locked", ErrorCode.INVOICE_NOT_EDITABLE),
            Map.entry("invoice_amounts_check", ErrorCode.AMOUNT_EXCEEDS_BALANCE),
            Map.entry("scs_one_active_per_invoice", ErrorCode.ONLINE_PAYMENT_IN_PROGRESS));

    private static final Map<ErrorCode, String> CONSTRAINT_DETAILS = Map.ofEntries(
            Map.entry(ErrorCode.EMAIL_ALREADY_EXISTS, "An account with this email already exists."),
            Map.entry(ErrorCode.PHONE_ALREADY_VERIFIED, "This phone number is already verified on another account."),
            Map.entry(ErrorCode.PATIENT_ALREADY_LINKED, "This patient profile is already linked to an account."),
            Map.entry(ErrorCode.ASSIGNMENT_EXISTS, "This doctor is already assigned to this patient."),
            Map.entry(ErrorCode.SLOT_CONFLICT, "This time slot has just been booked by someone else."),
            Map.entry(ErrorCode.PATIENT_OVERLAP, "The patient already has an appointment at this time."),
            Map.entry(ErrorCode.SLOT_UNAVAILABLE, "This time slot is not available."),
            Map.entry(ErrorCode.UNAVAILABILITY_CONFLICT, "Appointments overlap this period; resolve them first."),
            Map.entry(ErrorCode.CONSULTATION_FINALIZED, "This consultation is finalized; add an addendum instead."),
            Map.entry(ErrorCode.INVOICE_ALREADY_EXISTS, "This appointment already has an invoice."),
            Map.entry(ErrorCode.INVOICE_NOT_EDITABLE, "Only a draft invoice can be changed."),
            Map.entry(ErrorCode.AMOUNT_EXCEEDS_BALANCE, "The amount exceeds the invoice balance."),
            Map.entry(ErrorCode.ONLINE_PAYMENT_IN_PROGRESS, "An online payment is in progress for this invoice."));

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ProblemDetail> handleApi(ApiException ex) {
        ResponseEntity<ProblemDetail> response = problem(ex.getStatus(), ex.getCode(), ex.getMessage(), ex.getErrors());
        ex.getProperties().forEach(response.getBody()::setProperty);
        if (ex.getHeaders().isEmpty()) {
            return response;
        }
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(response.getStatusCode())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON);
        ex.getHeaders().forEach(builder::header);
        return builder.body(response.getBody());
    }

    /**
     * The database is the final authority for uniqueness (e.g. two simultaneous verifications of the same phone).
     * Known constraints map to their documented code; anything else is a generic 409 without internal details.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ProblemDetail> handleDataIntegrity(DataIntegrityViolationException ex) {
        String constraint = constraintName(ex);
        ErrorCode code = constraint == null ? null : CONSTRAINT_CODES.get(constraint);
        if (code == null) {
            log.warn("Data integrity violation (constraint: {})", constraint);
            return problem(HttpStatus.CONFLICT, ErrorCode.CONFLICT,
                    "The request conflicts with the current state of the data.", List.of());
        }
        return problem(HttpStatus.CONFLICT, code, CONSTRAINT_DETAILS.get(code), List.of());
    }

    private static String constraintName(Throwable ex) {
        List<String> names = ConstraintNames.of(ex);
        return names.stream().filter(CONSTRAINT_CODES::containsKey).findFirst()
                .orElse(names.isEmpty() ? null : names.getFirst());
    }

    /** An upload above the multipart limit (set just above the document limit, which the service checks itself). */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ProblemDetail> handleUploadTooLarge(MaxUploadSizeExceededException ex) {
        return problem(HttpStatus.CONTENT_TOO_LARGE, ErrorCode.DOCUMENT_TOO_LARGE,
                "The file is too large (maximum 10 MB).", List.of());
    }

    /** Two concurrent changes of the same record (optimistic locking): the second is refused. */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ProblemDetail> handleOptimisticLock(OptimisticLockingFailureException ex) {
        return problem(HttpStatus.CONFLICT, ErrorCode.CONFLICT,
                "The record was changed by someone else at the same time. Reload and try again.", List.of());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleBodyValidation(MethodArgumentNotValidException ex) {
        List<Map<String, String>> errors = new ArrayList<>();
        ex.getBindingResult().getFieldErrors().forEach(e ->
                errors.add(Map.of("field", e.getField(), "message", String.valueOf(e.getDefaultMessage()))));
        ex.getBindingResult().getGlobalErrors().forEach(e ->
                errors.add(Map.of("field", e.getObjectName(), "message", String.valueOf(e.getDefaultMessage()))));
        return problem(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "Request validation failed.", errors);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ProblemDetail> handleConstraintViolation(ConstraintViolationException ex) {
        List<Map<String, String>> errors = new ArrayList<>();
        ex.getConstraintViolations().forEach(v ->
                errors.add(Map.of("field", v.getPropertyPath().toString(), "message", v.getMessage())));
        return problem(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "Request validation failed.", errors);
    }

    /** Constraints on controller parameters (e.g. {@code @Max} on a query parameter), Spring MVC method validation. */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ProblemDetail> handleMethodValidation(HandlerMethodValidationException ex) {
        List<Map<String, String>> errors = new ArrayList<>();
        ex.getParameterValidationResults().forEach(result -> {
            String name = String.valueOf(result.getMethodParameter().getParameterName());
            result.getResolvableErrors().forEach(e ->
                    errors.add(Map.of("field", name, "message", String.valueOf(e.getDefaultMessage()))));
        });
        return problem(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, "Request validation failed.", errors);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<ProblemDetail> handleMalformed(Exception ex) {
        return problem(HttpStatus.BAD_REQUEST, ErrorCode.MALFORMED_REQUEST, "The request is malformed.", List.of());
    }

    /** Raised by method security ({@code @PreAuthorize}) inside controllers and services. */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleAccessDenied(AccessDeniedException ex) {
        return problem(HttpStatus.FORBIDDEN, ErrorCode.ACCESS_DENIED,
                "You are not allowed to perform this action.", List.of());
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ProblemDetail> handleAuthentication(AuthenticationException ex) {
        return problem(HttpStatus.UNAUTHORIZED, ErrorCode.UNAUTHENTICATED,
                "Authentication is required to access this resource.", List.of());
    }

    /** Spring MVC's own errors already carry a ProblemDetail; only the {@code code} is added. */
    @ExceptionHandler({
            NoResourceFoundException.class,
            HttpRequestMethodNotSupportedException.class,
            HttpMediaTypeNotSupportedException.class,
            HttpMediaTypeNotAcceptableException.class,
            MissingServletRequestParameterException.class})
    public ResponseEntity<ProblemDetail> handleSpringMvc(Exception ex) {
        ErrorResponse error = (ErrorResponse) ex;
        ProblemDetail body = error.getBody();
        body.setProperty("code", codeFor(error.getStatusCode()).name());
        return ResponseEntity.status(error.getStatusCode())
                .headers(error.getHeaders())
                .contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(body);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleUnexpected(Exception ex) {
        log.error("Unhandled exception", ex);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, ErrorCode.INTERNAL_ERROR,
                "An unexpected error occurred.", List.of());
    }

    private static ErrorCode codeFor(HttpStatusCode status) {
        return switch (status.value()) {
            case 404 -> ErrorCode.NOT_FOUND;
            case 405 -> ErrorCode.METHOD_NOT_ALLOWED;
            case 406 -> ErrorCode.NOT_ACCEPTABLE;
            case 415 -> ErrorCode.UNSUPPORTED_MEDIA_TYPE;
            default -> ErrorCode.BAD_REQUEST;
        };
    }

    private static ResponseEntity<ProblemDetail> problem(HttpStatus status, ErrorCode code, String detail,
                                                         List<Map<String, String>> errors) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(status, detail);
        body.setTitle(status.getReasonPhrase());
        body.setProperty("code", code.name());
        if (!errors.isEmpty()) {
            body.setProperty("errors", errors);
        }
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }
}
