package com.corpbank.common.api;

import java.time.Instant;
import java.util.List;

/**
 * RFC 7807 ProblemDetail-compatible error payload returned by all B2B banking microservices.
 */
public record ApiErrorResponse(
        String type,
        String title,
        int status,
        String detail,
        String instance,
        Instant timestamp,
        List<FieldViolation> errors
) {

    public ApiErrorResponse {
        timestamp = timestamp != null ? timestamp : Instant.now();
        errors = errors != null ? List.copyOf(errors) : List.of();
    }

    public static ApiErrorResponse of(int status, String title, String detail, String instance) {
        return new ApiErrorResponse(
                "https://corpbank.internal/errors/" + status,
                title,
                status,
                detail,
                instance,
                Instant.now(),
                List.of()
        );
    }

    public static ApiErrorResponse validation(String detail, String instance, List<FieldViolation> errors) {
        return new ApiErrorResponse(
                "https://corpbank.internal/errors/validation",
                "Validation Failed",
                400,
                detail,
                instance,
                Instant.now(),
                errors
        );
    }

    public record FieldViolation(String field, String message) {
    }
}
