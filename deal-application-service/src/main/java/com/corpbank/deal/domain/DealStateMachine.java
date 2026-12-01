package com.corpbank.deal.domain;

import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.security.CorpBankPrincipal;
import com.corpbank.deal.service.DealExceptions.DealAccessDeniedException;
import org.springframework.stereotype.Component;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Enforces legal B2B deal lifecycle transitions, automated vs. human operator role boundaries,
 * 4-eyes segregation of duties, and Saga rollback rules.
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

    public void validateSystemTransition(DealStatus from, DealStatus to) {
        if (!canTransition(from, to)) {
            throw new IllegalDealTransitionException(
                    "Invalid deal state transition from " + from + " to " + to);
        }
    }

    public void validateTransition(DealStatus from, DealStatus to) {
        validateSystemTransition(from, to);
    }

    /**
     * Enforces operator FSM authorization and 4-eyes principle on public PATCH status endpoints:
     * <ul>
     *   <li>{@code DOCS_PENDING -> VERIFICATION}, {@code VERIFICATION -> *}, and {@code * -> DOCS_PENDING}
     *       are reserved strictly for internal Kafka events.</li>
     *   <li>{@code UNDERWRITING -> SIGNING|REJECTED} requires {@code UNDERWRITER}/{@code ANALYST}/{@code ADMIN}
     *       and blocks the deal's originating manager (maker != checker).</li>
     *   <li>{@code SIGNING -> CLOSED_WON} is restricted to the assigned {@code MANAGER} or {@code ADMIN}.</li>
     * </ul>
     */
    public void validateOperatorTransition(
            DealStatus from,
            DealStatus to,
            CorpBankPrincipal principal,
            Deal deal) {

        validateSystemTransition(from, to);

        if (principal == null) {
            throw new DealAccessDeniedException("Authenticated operator principal is required");
        }
        if ((from == DealStatus.DOCS_PENDING && to == DealStatus.VERIFICATION)
                || from == DealStatus.VERIFICATION
                || to == DealStatus.DOCS_PENDING) {
            throw new DealAccessDeniedException(
                    "Transition from " + from + " to " + to + " is reserved for automated verification events");
        }

        if (from == DealStatus.DOCS_PENDING && to == DealStatus.REJECTED) {
            if (!principal.hasAnyRole("ROLE_MANAGER", "ROLE_ANALYST", "ROLE_UNDERWRITER", "ROLE_ADMIN")) {
                throw new DealAccessDeniedException("Insufficient role to reject deal in DOCS_PENDING");
            }
            return;
        }

        if (from == DealStatus.UNDERWRITING && (to == DealStatus.SIGNING || to == DealStatus.REJECTED)) {
            if (!principal.hasAnyRole("ROLE_UNDERWRITER", "ROLE_ANALYST", "ROLE_ADMIN")) {
                throw new DealAccessDeniedException(
                        "Only UNDERWRITER, ANALYST, or ADMIN may decide deals in UNDERWRITING");
            }
            if (principal.tabNumber() == null || principal.tabNumber().isBlank()) {
                throw new DealAccessDeniedException(
                        "Operator tab number is required to enforce 4-eyes segregation of duties");
            }
            if (principal.tabNumber().equals(deal.getManagerTabNumber())) {
                throw new DealAccessDeniedException(
                        "4-eyes violation: deal originator cannot approve or reject own deal in UNDERWRITING");
            }
            return;
        }

        if (from == DealStatus.SIGNING && to == DealStatus.CLOSED_WON) {
            if (!principal.isManager() && !principal.isAdmin()) {
                throw new DealAccessDeniedException(
                        "Only the assigned MANAGER or ADMIN may close a deal in SIGNING");
            }
            return;
        }

        if (from == DealStatus.SIGNING && to == DealStatus.REJECTED) {
            if (!principal.hasAnyRole("ROLE_MANAGER", "ROLE_UNDERWRITER", "ROLE_ANALYST", "ROLE_ADMIN")) {
                throw new DealAccessDeniedException("Insufficient role to reject deal in SIGNING");
            }
            return;
        }

        throw new DealAccessDeniedException(
                "Operator transition from " + from + " to " + to + " is not permitted");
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
