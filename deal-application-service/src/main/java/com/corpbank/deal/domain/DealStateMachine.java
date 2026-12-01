package com.corpbank.deal.domain;

import com.corpbank.common.domain.DealStatus;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Enforces legal B2B deal lifecycle transitions and Saga rollback rules.
 */
@Component
public class DealStateMachine {

    private static final Map<DealStatus, Set<DealStatus>> ALLOWED_TRANSITIONS = new EnumMap<>(DealStatus.class);
    private static final Set<DealStatus> ROLLBACK_ELIGIBLE = EnumSet.of(
            DealStatus.VERIFICATION,
            DealStatus.UNDERWRITING,
            DealStatus.SIGNING
    );

    static {
        ALLOWED_TRANSITIONS.put(DealStatus.NEW, EnumSet.of(DealStatus.DOCS_PENDING, DealStatus.REJECTED));
        ALLOWED_TRANSITIONS.put(DealStatus.DOCS_PENDING, EnumSet.of(DealStatus.VERIFICATION, DealStatus.REJECTED));
        ALLOWED_TRANSITIONS.put(DealStatus.VERIFICATION,
                EnumSet.of(DealStatus.UNDERWRITING, DealStatus.SIGNING, DealStatus.DOCS_PENDING, DealStatus.REJECTED));
        ALLOWED_TRANSITIONS.put(DealStatus.UNDERWRITING,
                EnumSet.of(DealStatus.SIGNING, DealStatus.DOCS_PENDING, DealStatus.REJECTED));
        ALLOWED_TRANSITIONS.put(DealStatus.SIGNING,
                EnumSet.of(DealStatus.CLOSED_WON, DealStatus.DOCS_PENDING, DealStatus.REJECTED));
        ALLOWED_TRANSITIONS.put(DealStatus.CLOSED_WON, EnumSet.noneOf(DealStatus.class));
        ALLOWED_TRANSITIONS.put(DealStatus.REJECTED, EnumSet.noneOf(DealStatus.class));
    }

    public boolean canTransition(DealStatus from, DealStatus to) {
        if (from == null || to == null) {
            return false;
        }
        return ALLOWED_TRANSITIONS.getOrDefault(from, EnumSet.noneOf(DealStatus.class)).contains(to);
    }

    public void validateTransition(DealStatus from, DealStatus to) {
        if (!canTransition(from, to)) {
            throw new IllegalDealTransitionException(
                    "Invalid deal state transition from " + from + " to " + to);
        }
    }

    public boolean isEligibleForDossierRollback(DealStatus currentStatus) {
        return currentStatus != null && ROLLBACK_ELIGIBLE.contains(currentStatus);
    }

    public static class IllegalDealTransitionException extends RuntimeException {
        public IllegalDealTransitionException(String message) {
            super(message);
        }
    }
}
