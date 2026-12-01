package com.corpbank.deal.domain;

import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.domain.ProductType;
import com.corpbank.common.security.CorpBankPrincipal;
import com.corpbank.deal.domain.DealStateMachine.IllegalDealTransitionException;
import com.corpbank.deal.service.DealExceptions.DealAccessDeniedException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DealStateMachineTest {

    private final DealStateMachine stateMachine = new DealStateMachine();

    @Test
    void shouldAllowValidSystemTransitionsAndRejectIllegalOrTerminalTransitions() {
        assertThat(stateMachine.canTransition(DealStatus.DOCS_PENDING, DealStatus.VERIFICATION)).isTrue();
        assertThat(stateMachine.canTransition(DealStatus.VERIFICATION, DealStatus.UNDERWRITING)).isTrue();
        assertThat(stateMachine.canTransition(DealStatus.UNDERWRITING, DealStatus.SIGNING)).isTrue();
        assertThat(stateMachine.canTransition(DealStatus.SIGNING, DealStatus.CLOSED_WON)).isTrue();
        assertThat(stateMachine.canTransition(DealStatus.UNDERWRITING, DealStatus.REJECTED)).isTrue();

        assertThatThrownBy(() -> stateMachine.validateSystemTransition(DealStatus.DOCS_PENDING, DealStatus.CLOSED_WON))
                .isInstanceOf(IllegalDealTransitionException.class);
        assertThatThrownBy(() -> stateMachine.validateSystemTransition(DealStatus.CLOSED_WON, DealStatus.DOCS_PENDING))
                .isInstanceOf(IllegalDealTransitionException.class);
        assertThatThrownBy(() -> stateMachine.validateSystemTransition(DealStatus.REJECTED, DealStatus.SIGNING))
                .isInstanceOf(IllegalDealTransitionException.class);
    }

    @Test
    void shouldEnforceOperatorRoleMatrixAndFourEyesPrinciple() {
        Deal deal = new Deal(
                UUID.randomUUID(), "a".repeat(64), ProductType.CREDIT_LINE,
                new BigDecimal("10000000.00"), "RUB", 12, "MGR001");

        CorpBankPrincipal manager = CorpBankPrincipal.ofUser("ROLE_MANAGER", "MGR001");
        CorpBankPrincipal sameTabAnalyst = CorpBankPrincipal.ofUser("ROLE_ANALYST", "MGR001");
        CorpBankPrincipal independentAnalyst = CorpBankPrincipal.ofUser("ROLE_ANALYST", "ANL001");
        CorpBankPrincipal underwriter = CorpBankPrincipal.ofUser("ROLE_UNDERWRITER", "UND001");

        // System-only transitions must be rejected via operator API.
        assertThatThrownBy(() -> stateMachine.validateOperatorTransition(
                DealStatus.DOCS_PENDING, DealStatus.VERIFICATION, manager, deal))
                .isInstanceOf(DealAccessDeniedException.class);
        assertThatThrownBy(() -> stateMachine.validateOperatorTransition(
                DealStatus.VERIFICATION, DealStatus.SIGNING, independentAnalyst, deal))
                .isInstanceOf(DealAccessDeniedException.class);

        // Manager cannot approve UNDERWRITING; maker == checker is blocked (4-eyes); independent underwriter succeeds.
        assertThatThrownBy(() -> stateMachine.validateOperatorTransition(
                DealStatus.UNDERWRITING, DealStatus.SIGNING, manager, deal))
                .isInstanceOf(DealAccessDeniedException.class);
        assertThatThrownBy(() -> stateMachine.validateOperatorTransition(
                DealStatus.UNDERWRITING, DealStatus.SIGNING, sameTabAnalyst, deal))
                .isInstanceOf(DealAccessDeniedException.class);
        stateMachine.validateOperatorTransition(DealStatus.UNDERWRITING, DealStatus.SIGNING, underwriter, deal);

        // Analyst cannot close deal directly in SIGNING; owning manager can.
        assertThatThrownBy(() -> stateMachine.validateOperatorTransition(
                DealStatus.SIGNING, DealStatus.CLOSED_WON, independentAnalyst, deal))
                .isInstanceOf(DealAccessDeniedException.class);
        stateMachine.validateOperatorTransition(DealStatus.SIGNING, DealStatus.CLOSED_WON, manager, deal);
    }

    @Test
    void shouldIdentifyRollbackEligibleStates() {
        assertThat(stateMachine.isEligibleForDossierRollback(DealStatus.VERIFICATION)).isTrue();
        assertThat(stateMachine.isEligibleForDossierRollback(DealStatus.UNDERWRITING)).isTrue();
        assertThat(stateMachine.isEligibleForDossierRollback(DealStatus.SIGNING)).isTrue();

        assertThat(stateMachine.isEligibleForDossierRollback(DealStatus.DOCS_PENDING)).isFalse();
        assertThat(stateMachine.isEligibleForDossierRollback(DealStatus.CLOSED_WON)).isFalse();
        assertThat(stateMachine.isEligibleForDossierRollback(DealStatus.REJECTED)).isFalse();
    }
}
