package com.corpbank.common.domain;

/**
 * Finite state machine statuses for corporate banking deal applications.
 */
public enum DealStatus {
    NEW,
    DOCS_PENDING,
    VERIFICATION,
    UNDERWRITING,
    SIGNING,
    CLOSED_WON,
    REJECTED;

    public boolean isTerminal() {
        return this == CLOSED_WON || this == REJECTED;
    }
}
