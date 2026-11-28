package com.supersmart.scanitem.common;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.persistence.LockTimeoutException;
import jakarta.persistence.PessimisticLockException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Single error shape for the whole API (RFC 7807 problem+json):
 * {@code { type, title, status, detail, code, traceId }}.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    public static final String IDEMPOTENCY_HEADER = "Idempotency-Key";
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ProblemDetail> api(ApiException ex) {
        return problem(ex.code(), ex.getMessage(), Map.of());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ProblemDetail> unreadable(HttpMessageNotReadableException ex) {
        return problem(ErrorCode.MALFORMED_JSON, "Request body is missing or is not valid JSON", Map.of());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ProblemDetail> invalid(MethodArgumentNotValidException ex) {
        List<Map<String, String>> errors = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> Map.of("field", fe.getField(), "message", String.valueOf(fe.getDefaultMessage())))
                .toList();
        return problem(ErrorCode.VALIDATION_ERROR, "One or more fields are invalid", Map.of("errors", errors));
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    ResponseEntity<ProblemDetail> missingHeader(MissingRequestHeaderException ex) {
        if (IDEMPOTENCY_HEADER.equalsIgnoreCase(ex.getHeaderName())) {
            return problem(ErrorCode.MISSING_IDEMPOTENCY_KEY, "Send a UUID per scan in the Idempotency-Key header", Map.of());
        }
        return problem(ErrorCode.VALIDATION_ERROR, "Missing header " + ex.getHeaderName(), Map.of());
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ProblemDetail> typeMismatch(MethodArgumentTypeMismatchException ex) {
        if (IDEMPOTENCY_HEADER.equalsIgnoreCase(ex.getName())) {
            return problem(ErrorCode.INVALID_IDEMPOTENCY_KEY, "Idempotency-Key '" + ex.getValue() + "' is not a UUID", Map.of());
        }
        if ("cartId".equals(ex.getName())) {
            return problem(ErrorCode.INVALID_CART_ID, "'" + ex.getValue() + "' is not a UUID", Map.of());
        }
        return problem(ErrorCode.VALIDATION_ERROR, "Invalid value for '" + ex.getName() + "'", Map.of());
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ProblemDetail> mediaType(HttpMediaTypeNotSupportedException ex) {
        return problem(ErrorCode.UNSUPPORTED_MEDIA_TYPE, ex.getMessage(), Map.of());
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ProblemDetail> method(HttpRequestMethodNotSupportedException ex) {
        return problem(ErrorCode.METHOD_NOT_ALLOWED, ex.getMessage(), Map.of());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ProblemDetail> noResource(NoResourceFoundException ex) {
        return problem(ErrorCode.NOT_FOUND, "No endpoint " + ex.getResourcePath(), Map.of());
    }

    /** Cart row lock not obtained within lock_timeout, or a @Version conflict: safe to retry with the same key. */
    @ExceptionHandler({PessimisticLockingFailureException.class, OptimisticLockingFailureException.class,
            LockTimeoutException.class, PessimisticLockException.class})
    ResponseEntity<ProblemDetail> lockFailure(Exception ex) {
        log.debug("Lock failure", ex);
        return problem(ErrorCode.CART_BUSY, "Another scan of this cart is in progress", Map.of());
    }

    @ExceptionHandler({QueryTimeoutException.class, TransactionTimedOutException.class})
    ResponseEntity<ProblemDetail> timeout(Exception ex) {
        log.warn("Scan timed out: {}", ex.getMessage());
        return problem(ErrorCode.REQUEST_TIMEOUT, "The request exceeded its deadline and was rolled back", Map.of());
    }

    /** Connection pool exhausted (Hikari connection-timeout): shed load instead of queueing. */
    @ExceptionHandler({CannotCreateTransactionException.class, CannotGetJdbcConnectionException.class})
    ResponseEntity<ProblemDetail> noConnection(Exception ex) {
        log.warn("No DB connection available: {}", ex.getMessage());
        return problem(ErrorCode.SERVICE_OVERLOADED, "No database capacity available right now", Map.of());
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpected(Exception ex) {
        String traceId = newTraceId();
        log.error("Unexpected error traceId={}", traceId, ex);
        return problem(ErrorCode.INTERNAL_ERROR, "Unexpected error", Map.of(), traceId);
    }

    private ResponseEntity<ProblemDetail> problem(ErrorCode code, String detail, Map<String, Object> extra) {
        return problem(code, detail, extra, newTraceId());
    }

    private ResponseEntity<ProblemDetail> problem(ErrorCode code, String detail, Map<String, Object> extra, String traceId) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(code.status(), detail);
        body.setType(URI.create("urn:supersmart:error:" + code.name()));
        body.setTitle(code.title());
        body.setProperty("code", code.name());
        body.setProperty("traceId", traceId);
        extra.forEach(body::setProperty);
        ResponseEntity.BodyBuilder response = ResponseEntity.status(code.status());
        if (code.retryable()) {
            response.header(HttpHeaders.RETRY_AFTER, "1");
        }
        return response.body(body);
    }

    private static String newTraceId() {
        return UUID.randomUUID().toString();
    }
}
