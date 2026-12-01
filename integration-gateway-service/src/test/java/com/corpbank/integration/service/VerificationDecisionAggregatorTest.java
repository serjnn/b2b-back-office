package com.corpbank.integration.service;

import com.corpbank.common.domain.CheckSource;
import com.corpbank.common.domain.CheckStatus;
import com.corpbank.common.domain.VerificationVerdict;
import com.corpbank.integration.dto.CheckExecutionOutcome;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class VerificationDecisionAggregatorTest {

    private final VerificationDecisionAggregator aggregator = new VerificationDecisionAggregator();

    @Test
    void shouldReturnAutoApproveWhenAllChecksAreOk() {
        var result = aggregator.aggregateOutcomes(List.of(
                outcome(CheckSource.FNS, CheckStatus.OK),
                outcome(CheckSource.SPARK, CheckStatus.OK),
                outcome(CheckSource.BKI, CheckStatus.OK),
                outcome(CheckSource.ANTIFRAUD, CheckStatus.OK)
        ));

        assertThat(result.verdict()).isEqualTo(VerificationVerdict.AUTO_APPROVE);
        assertThat(result.checkResults()).hasSize(4);
    }

    @Test
    void shouldReturnAutoRejectWhenAnyStopFactorPresent() {
        var result = aggregator.aggregateOutcomes(List.of(
                outcome(CheckSource.FNS, CheckStatus.STOP_FACTOR),
                outcome(CheckSource.SPARK, CheckStatus.WARNING),
                outcome(CheckSource.BKI, CheckStatus.OK),
                outcome(CheckSource.ANTIFRAUD, CheckStatus.DEGRADED_FALLBACK)
        ));

        assertThat(result.verdict()).isEqualTo(VerificationVerdict.AUTO_REJECT);
    }

    @Test
    void shouldReturnManualReviewWhenWarningOrDegradedFallbackPresent() {
        assertThat(aggregator.aggregate(List.of(CheckStatus.OK, CheckStatus.WARNING, CheckStatus.OK)))
                .isEqualTo(VerificationVerdict.MANUAL_REVIEW);
        assertThat(aggregator.aggregate(List.of(CheckStatus.OK, CheckStatus.DEGRADED_FALLBACK, CheckStatus.OK)))
                .isEqualTo(VerificationVerdict.MANUAL_REVIEW);
        assertThat(aggregator.aggregate(List.of()))
                .isEqualTo(VerificationVerdict.MANUAL_REVIEW);
    }

    private CheckExecutionOutcome outcome(CheckSource source, CheckStatus status) {
        return new CheckExecutionOutcome(source, status, 25L, status.name(), false);
    }
}
