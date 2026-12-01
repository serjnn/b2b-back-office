package com.corpbank.integration.service;

import com.corpbank.common.domain.CheckSource;
import com.corpbank.common.domain.CheckStatus;
import com.corpbank.common.domain.VerificationVerdict;
import com.corpbank.integration.dto.CheckExecutionOutcome;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Component
public class VerificationDecisionAggregator {

    public VerificationVerdict aggregate(Collection<CheckStatus> statuses) {
        if (statuses == null || statuses.isEmpty()) {
            return VerificationVerdict.MANUAL_REVIEW;
        }
        boolean hasStopFactor = statuses.stream().anyMatch(s -> s == CheckStatus.STOP_FACTOR);
        if (hasStopFactor) {
            return VerificationVerdict.AUTO_REJECT;
        }
        boolean hasWarningOrFallback = statuses.stream()
                .anyMatch(s -> s == CheckStatus.WARNING || s == CheckStatus.DEGRADED_FALLBACK);
        if (hasWarningOrFallback) {
            return VerificationVerdict.MANUAL_REVIEW;
        }
        return VerificationVerdict.AUTO_APPROVE;
    }

    public AggregationResult aggregateOutcomes(List<CheckExecutionOutcome> outcomes) {
        Map<CheckSource, CheckStatus> resultsMap = new EnumMap<>(CheckSource.class);
        for (CheckExecutionOutcome outcome : outcomes) {
            resultsMap.put(outcome.source(), outcome.status());
        }
        VerificationVerdict verdict = aggregate(resultsMap.values());
        String summary = outcomes.stream()
                .map(o -> o.source().name() + "=" + o.status().name())
                .collect(Collectors.joining(", "));
        return new AggregationResult(verdict, Map.copyOf(resultsMap), summary);
    }

    public record AggregationResult(
            VerificationVerdict verdict,
            Map<CheckSource, CheckStatus> checkResults,
            String summary
    ) {
    }
}
