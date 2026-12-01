package com.corpbank.common.pagination;

/**
 * Thrown when a client supplies a malformed or tampered keyset pagination cursor.
 */
public class InvalidCursorException extends IllegalArgumentException {

    public InvalidCursorException(String message) {
        super(message);
    }

    public InvalidCursorException(String message, Throwable cause) {
        super(message, cause);
    }
}
