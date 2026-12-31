package com.stockflow.error;

import java.util.List;

import com.stockflow.catalog.CatalogExceptions;
import com.stockflow.inventory.InventoryExceptions;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;

class ApiExceptionHandlerTest {

    private final ApiExceptionHandler handler = new ApiExceptionHandler();
    private final WebRequest request = new ServletWebRequest(new MockHttpServletRequest());

    @Test
    void mapsDomainExceptions() {
        assertError(handler.handleNotFound(new CatalogExceptions.NotFoundException("gone"), request),
                404, "not_found", "gone");
        assertError(handler.handleNotFound(new InventoryExceptions.NotFoundException("gone"), request),
                404, "not_found", "gone");
        assertError(handler.handleConflict(new CatalogExceptions.ConflictException("taken"), request),
                409, "conflict", "taken");
        assertError(handler.handleConflict(new InventoryExceptions.ConflictException("taken"), request),
                409, "conflict", "taken");
        assertError(handler.handleBadRequest(new InventoryExceptions.BadRequestException("bad"), request),
                400, "bad_request", "bad");
    }

    @Test
    void integrityViolationHidesTheDatabaseMessage() {
        assertError(handler.handleIntegrity(
                        new DataIntegrityViolationException("insert into products ... uk_products_sku"), request),
                409, "conflict", "request conflicts with existing data");
    }

    @Test
    void unexpectedExceptionHasAFixedMessage() {
        assertError(handler.handleUnexpected(new IllegalStateException("java.lang.Secret at line 3"), request),
                500, "internal_server_error", "An unexpected error occurred");
    }

    @Test
    void validationMessagesAreSortedAndJoined() throws Exception {
        BeanPropertyBindingResult result = new BeanPropertyBindingResult(new Object(), "request");
        result.addError(new FieldError("request", "sku", "must not be blank"));
        result.addError(new FieldError("request", "name", "must not be blank"));
        MethodParameter parameter = new MethodParameter(Object.class.getMethod("equals", Object.class), 0);

        assertError(handler.handleException(new MethodArgumentNotValidException(parameter, result), request),
                400, "bad_request", "name: must not be blank; sku: must not be blank");
    }

    @Test
    void responseStatusReasonIsKept() throws Exception {
        assertError(handler.handleException(
                        new ResponseStatusException(HttpStatus.NOT_FOUND, "warehouse not found: 1"), request),
                404, "not_found", "warehouse not found: 1");
    }

    @Test
    void frameworkHeadersArePreserved() throws Exception {
        ResponseEntity<Object> response = handler.handleException(
                new HttpRequestMethodNotSupportedException("PATCH", List.of("GET")), request);

        assertError(response, 405, "method_not_allowed", "Method Not Allowed");
        assertThat(response.getHeaders().getAllow()).containsExactly(HttpMethod.GET);
    }

    private static void assertError(ResponseEntity<Object> response, int status, String error, String message) {
        assertThat(response.getStatusCode().value()).isEqualTo(status);
        assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_TYPE))
                .isEqualTo(MediaType.APPLICATION_JSON_VALUE);
        assertThat(response.getBody()).isEqualTo(new ApiError(status, error, message));
    }
}
