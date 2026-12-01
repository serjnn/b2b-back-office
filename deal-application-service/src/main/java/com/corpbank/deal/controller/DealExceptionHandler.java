package com.corpbank.deal.controller;

import com.corpbank.common.api.ApiErrorResponse;
import com.corpbank.common.pagination.InvalidCursorException;
import com.corpbank.deal.domain.DealStateMachine.IllegalDealTransitionException;
import com.corpbank.deal.service.DealExceptions.ClientLookupException;
import com.corpbank.deal.service.DealExceptions.DealAccessDeniedException;
import com.corpbank.deal.service.DealExceptions.DealNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.List;

@RestControllerAdvice
public class DealExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(
            MethodArgumentNotValidException ex,
            HttpServletRequest request) {
        List<ApiErrorResponse.FieldViolation> violations = ex.getBindingResult().getFieldErrors().stream()
                .map(err -> new ApiErrorResponse.FieldViolation(err.getField(), err.getDefaultMessage()))
                .toList();
        return ResponseEntity.badRequest()
                .body(ApiErrorResponse.validation("Deal request validation failed", request.getRequestURI(), violations));
    }

    @ExceptionHandler({InvalidCursorException.class, HttpMessageNotReadableException.class, IllegalArgumentException.class})
    public ResponseEntity<ApiErrorResponse> handleBadRequest(RuntimeException ex, HttpServletRequest request) {
        return ResponseEntity.badRequest()
                .body(ApiErrorResponse.of(400, "Bad Request", ex.getMessage(), request.getRequestURI()));
    }

    @ExceptionHandler(DealAccessDeniedException.class)
    public ResponseEntity<ApiErrorResponse> handleForbidden(DealAccessDeniedException ex, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiErrorResponse.of(403, "Forbidden", ex.getMessage(), request.getRequestURI()));
    }

    @ExceptionHandler(DealNotFoundException.class)
    public ResponseEntity<ApiErrorResponse> handleNotFound(DealNotFoundException ex, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiErrorResponse.of(404, "Not Found", ex.getMessage(), request.getRequestURI()));
    }

    @ExceptionHandler({OptimisticLockingFailureException.class, IllegalDealTransitionException.class})
    public ResponseEntity<ApiErrorResponse> handleConflict(RuntimeException ex, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiErrorResponse.of(409, "Conflict", ex.getMessage(), request.getRequestURI()));
    }

    @ExceptionHandler(ClientLookupException.class)
    public ResponseEntity<ApiErrorResponse> handleClientLookup(ClientLookupException ex, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
                .body(ApiErrorResponse.of(502, "Client Profile Lookup Failed", ex.getMessage(), request.getRequestURI()));
    }
}
