package com.stockflow.error;

import java.util.stream.Collectors;

import com.stockflow.catalog.CatalogExceptions;
import com.stockflow.inventory.InventoryExceptions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Turns every exception raised by MVC or a controller into an {@link ApiError}. Messages come only from
 * application code or from fixed text, never from framework or database exception messages.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler({CatalogExceptions.NotFoundException.class, InventoryExceptions.NotFoundException.class})
    public ResponseEntity<Object> handleNotFound(RuntimeException ex, WebRequest request) {
        return respond(ex, HttpStatus.NOT_FOUND, ex.getMessage(), request);
    }

    @ExceptionHandler({CatalogExceptions.ConflictException.class, InventoryExceptions.ConflictException.class})
    public ResponseEntity<Object> handleConflict(RuntimeException ex, WebRequest request) {
        return respond(ex, HttpStatus.CONFLICT, ex.getMessage(), request);
    }

    @ExceptionHandler(InventoryExceptions.BadRequestException.class)
    public ResponseEntity<Object> handleBadRequest(RuntimeException ex, WebRequest request) {
        return respond(ex, HttpStatus.BAD_REQUEST, ex.getMessage(), request);
    }

    // Backstop for unique and foreign-key races that slip past the service pre-checks.
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Object> handleIntegrity(DataIntegrityViolationException ex, WebRequest request) {
        return respond(ex, HttpStatus.CONFLICT, "request conflicts with existing data", request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Object> handleUnexpected(Exception ex, WebRequest request) {
        return respond(ex, HttpStatus.INTERNAL_SERVER_ERROR, ApiError.INTERNAL_MESSAGE, request);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        String message = ex.getBindingResult().getAllErrors().stream()
                .map(error -> (error instanceof FieldError field ? field.getField() : error.getObjectName())
                        + ": " + error.getDefaultMessage())
                .sorted()
                .collect(Collectors.joining("; "));
        return handleExceptionInternal(ex, ApiError.of(status, message), headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleTypeMismatch(TypeMismatchException ex, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        String name = ex instanceof MethodArgumentTypeMismatchException argument
                ? argument.getName() : ex.getPropertyName();
        String message = (name == null ? "parameter" : name) + ": invalid value";
        return handleExceptionInternal(ex, ApiError.of(status, message), headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return handleExceptionInternal(ex, ApiError.of(status, "Malformed request body"), headers, status, request);
    }

    // Every response passes through here, including the ones the superclass builds for MVC exceptions.
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, Object body, HttpHeaders headers,
            HttpStatusCode statusCode, WebRequest request) {
        if (request instanceof ServletWebRequest servletRequest && servletRequest.getResponse() != null
                && servletRequest.getResponse().isCommitted()) {
            return null;
        }
        if (statusCode.is5xxServerError()) {
            LOG.error("Request failed with status {}", statusCode.value(), ex);
        }
        // Any other body (the superclass supplies ProblemDetail) is replaced.
        ApiError error = body instanceof ApiError apiError
                ? apiError
                : ApiError.of(statusCode, defaultMessage(ex, statusCode));
        HttpHeaders responseHeaders = new HttpHeaders();
        responseHeaders.putAll(headers);
        responseHeaders.setContentType(MediaType.APPLICATION_JSON);
        return new ResponseEntity<>(error, responseHeaders, statusCode);
    }

    private ResponseEntity<Object> respond(Exception ex, HttpStatus status, String message, WebRequest request) {
        return handleExceptionInternal(ex, ApiError.of(status, message), new HttpHeaders(), status, request);
    }

    // A ResponseStatusException reason is written by application code, so it is safe to show.
    private static String defaultMessage(Exception ex, HttpStatusCode statusCode) {
        if (ex instanceof ResponseStatusException statusException && statusException.getReason() != null) {
            return statusException.getReason();
        }
        return ApiError.reasonPhrase(statusCode);
    }
}
