package com.corpbank.common.domain;

/**
 * Aggregated risk assessment outcome produced by integration-gateway-service.
 */
public enum VerificationVerdict {
    AUTO_APPROVE,
    AUTO_REJECT,
    MANUAL_REVIEW
}
