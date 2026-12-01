package com.corpbank.common.domain;

/**
 * Individual external risk check outcome including Resilience4j degraded fallback state.
 */
public enum CheckStatus {
    OK,
    WARNING,
    STOP_FACTOR,
    DEGRADED_FALLBACK
}
