package com.corpbank.client.controller;

import com.corpbank.client.service.ClientExceptions.ClientAccessDeniedException;
import com.corpbank.client.service.ClientExceptions.ClientNotFoundException;
import com.corpbank.client.service.ClientExceptions.DuplicateClientException;
import com.corpbank.client.service.ClientExceptions.ExternalMdmException;
import com.corpbank.client.service.ClientExceptions.HoldingNotFoundException;
import com.corpbank.common.api.ApiErrorResponse;
import com.corpbank.common.pagination.InvalidCursorException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

import java.util.List;

@RestControllerAdvice
public class ClientExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleBodyValidation(
            MethodArgumentNotValidException ex,
            HttpServletRequest request) {
        List<ApiErrorResponse.FieldViolation> violations = ex.getBindingResult().getFieldErrors().stream()
                .map(err -> new ApiErrorResponse.FieldViolation(err.getField(), err.getDefaultMessage()))
                .toList();
        return ResponseEntity.badRequest()
                .body(ApiErrorResponse.validation("Client payload validation failed", request.getRequestURI(), violations));
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ApiErrorResponse> handleMethodValidation(
            HandlerMethodValidationException ex,
            HttpServletRequest request) {
        List<ApiErrorResponse.FieldViolation> violations = ex.getAllValidationResults().stream()
                .flatMap(res -> res.getResolvableErrors().stream()
                        .map(err -> new ApiErrorResponse.FieldViolation(
                                res.getMethodParameter().getParameterName(),
                                err.getDefaultMessage())))
                .toList();
        return ResponseEntity.badRequest()
                .body(ApiErrorResponse.validation("Parameter validation failed", request.getRequestURI(), violations));
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiErrorResponse> handleConstraintViolation(
            ConstraintViolationException ex,
            HttpServletRequest request) {
        List<ApiErrorResponse.FieldViolation> violations = ex.getConstraintViolations().stream()
                .map(cv -> new ApiErrorResponse.FieldViolation(cv.getPropertyPath().toString(), cv.getMessage()))
                .toList();
        return ResponseEntity.badRequest()
                .body(ApiErrorResponse.validation("Constraint violation", request.getRequestURI(), violations));
    }

    @ExceptionHandler({InvalidCursorException.class, HttpMessageNotReadableException.class, IllegalArgumentException.class})
    public ResponseEntity<ApiErrorResponse> handleBadRequest(RuntimeException ex, HttpServletRequest request) {
        return ResponseEntity.badRequest()
                .body(ApiErrorResponse.of(400, "Bad Request", ex.getMessage(), request.getRequestURI()));
    }

    @ExceptionHandler({ClientAccessDeniedException.class, AccessDeniedException.class, AuthorizationDeniedException.class})
    public ResponseEntity<ApiErrorResponse> handleForbidden(RuntimeException ex, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiErrorResponse.of(403, "Forbidden", ex.getMessage(), request.getRequestURI()));
    }

    @ExceptionHandler({ClientNotFoundException.class, HoldingNotFoundException.class})
    public ResponseEntity<ApiErrorResponse> handleNotFound(RuntimeException ex, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiErrorResponse.of(404, "Not Found", ex.getMessage(), request.getRequestURI()));
    }

    @ExceptionHandler(DuplicateClientException.class)
    public ResponseEntity<ApiErrorResponse> handleConflict(DuplicateClientException ex, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiErrorResponse.of(409, "Conflict", ex.getMessage(), request.getRequestURI()));
    }

    @ExceptionHandler(ExternalMdmException.class)
    public ResponseEntity<ApiErrorResponse> handleUpstreamFailure(ExternalMdmException ex, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(ApiErrorResponse.of(503, "MDM Unavailable", ex.getMessage(), request.getRequestURI()));
    }
}
