package com.corpbank.deal.service;

public final class DealExceptions {

    private DealExceptions() {
    }

    public static class DealNotFoundException extends RuntimeException {
        public DealNotFoundException(String message) {
            super(message);
        }
    }

    public static class DealAccessDeniedException extends RuntimeException {
        public DealAccessDeniedException(String message) {
            super(message);
        }
    }

    public static class ClientNotFoundForDealException extends RuntimeException {
        public ClientNotFoundForDealException(String message) {
            super(message);
        }
    }

    public static class IdempotencyConflictException extends RuntimeException {
        public IdempotencyConflictException(String message) {
            super(message);
        }
    }

    public static class ClientLookupException extends RuntimeException {
        public ClientLookupException(String message, Throwable cause) {
            super(message, cause);
        }

        public ClientLookupException(String message) {
            super(message);
        }
    }
}
