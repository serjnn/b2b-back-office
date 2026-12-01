package com.corpbank.client.service;

public final class ClientExceptions {

    private ClientExceptions() {
    }

    public static class ClientNotFoundException extends RuntimeException {
        public ClientNotFoundException(String message) {
            super(message);
        }
    }

    public static class DuplicateClientException extends RuntimeException {
        public DuplicateClientException(String message) {
            super(message);
        }
    }

    public static class HoldingNotFoundException extends RuntimeException {
        public HoldingNotFoundException(String message) {
            super(message);
        }
    }

    public static class ClientAccessDeniedException extends RuntimeException {
        public ClientAccessDeniedException(String message) {
            super(message);
        }
    }

    public static class ExternalMdmException extends RuntimeException {
        public ExternalMdmException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
