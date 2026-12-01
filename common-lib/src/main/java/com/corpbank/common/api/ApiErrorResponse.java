package com.corpbank.common.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.slf4j.MDC;

import java.time.Instant;
import java.util.List;

/**
 * RFC 7807 ProblemDetail-compatible error payload returned by all B2B banking microservices.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiErrorResponse(
        String type,
        String title,
        int status,
        String detail,
        String instance,
        Instant timestamp,
        List<FieldViolation> errors,
        String traceId,
        String errorCode
) {

    public ApiErrorResponse {
        timestamp = timestamp != null ? timestamp : Instant.now();
        errors = errors != null ? List.copyOf(errors) : List.of();
        traceId = traceId != null ? traceId : currentTraceId();
    }

    public ApiErrorResponse(
            String type,
            String title,
            int status,
            String detail,
            String instance,
            Instant timestamp,
            List<FieldViolation> errors) {
        this(type, title, status, detail, instance, timestamp, errors, currentTraceId(), null);
    }

    public static ApiErrorResponse of(int status, String title, String detail, String instance) {
        return new ApiErrorResponse(
                "https://corpbank.internal/errors/" + status,
                title,
                status,
                detail,
                instance,
                Instant.now(),
                List.of(),
                currentTraceId(),
                null
        );
    }

    public static ApiErrorResponse of(
            int status,
            String title,
            String detail,
            String instance,
            String errorCode) {
        return new ApiErrorResponse(
                "https://corpbank.internal/errors/" + status,
                title,
                status,
                detail,
                instance,
                Instant.now(),
                List.of(),
                currentTraceId(),
                errorCode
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
                errors,
                currentTraceId(),
                "VALIDATION_FAILED"
        );
    }

    private static String currentTraceId() {
        String traceId = MDC.get("traceId");
        return (traceId != null && !traceId.isBlank()) ? traceId : null;
    }

    public record FieldViolation(String field, String message) {
    }
}
