package com.stockflow.error;

import java.util.Locale;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

/** Body of every 4xx and 5xx response. */
public record ApiError(int status, String error, String message) {

    static final String INTERNAL_MESSAGE = "An unexpected error occurred";

    /** Derives the error code from the status. Server errors always get the fixed message. */
    static ApiError of(HttpStatusCode statusCode, String message) {
        HttpStatus status = HttpStatus.resolve(statusCode.value());
        String code;
        if (status != null) {
            code = status.name().toLowerCase(Locale.ROOT);
        } else {
            code = statusCode.is5xxServerError() ? "server_error" : "client_error";
        }
        return new ApiError(statusCode.value(), code,
                statusCode.is5xxServerError() ? INTERNAL_MESSAGE : message);
    }

    static String reasonPhrase(HttpStatusCode statusCode) {
        HttpStatus status = HttpStatus.resolve(statusCode.value());
        return status != null ? status.getReasonPhrase() : "Request failed";
    }
}
