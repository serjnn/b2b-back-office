package com.corpbank.deal.domain;

import com.corpbank.common.domain.DealStatus;
import com.corpbank.deal.domain.DealStateMachine.IllegalDealTransitionException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DealStateMachineTest {

    private final DealStateMachine stateMachine = new DealStateMachine();

    @Test
    void shouldAllowValidLifecycleTransitionsAndRejectIllegalOrTerminalTransitions() {
        assertThat(stateMachine.canTransition(DealStatus.DOCS_PENDING, DealStatus.VERIFICATION)).isTrue();
        assertThat(stateMachine.canTransition(DealStatus.VERIFICATION, DealStatus.UNDERWRITING)).isTrue();
        assertThat(stateMachine.canTransition(DealStatus.UNDERWRITING, DealStatus.SIGNING)).isTrue();
        assertThat(stateMachine.canTransition(DealStatus.SIGNING, DealStatus.CLOSED_WON)).isTrue();
        assertThat(stateMachine.canTransition(DealStatus.UNDERWRITING, DealStatus.REJECTED)).isTrue();

        assertThatThrownBy(() -> stateMachine.validateTransition(DealStatus.DOCS_PENDING, DealStatus.CLOSED_WON))
                .isInstanceOf(IllegalDealTransitionException.class);
        assertThatThrownBy(() -> stateMachine.validateTransition(DealStatus.CLOSED_WON, DealStatus.DOCS_PENDING))
                .isInstanceOf(IllegalDealTransitionException.class);
        assertThatThrownBy(() -> stateMachine.validateTransition(DealStatus.REJECTED, DealStatus.SIGNING))
                .isInstanceOf(IllegalDealTransitionException.class);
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
