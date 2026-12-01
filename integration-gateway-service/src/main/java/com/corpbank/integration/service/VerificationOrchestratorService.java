package com.corpbank.integration.service;

import com.corpbank.common.domain.CheckSource;
import com.corpbank.common.event.DossierReadyEvent;
import com.corpbank.common.event.KafkaTopics;
import com.corpbank.common.event.VerificationCompletedEvent;
import com.corpbank.integration.dto.AntiFraudRequest;
import com.corpbank.integration.dto.CheckExecutionOutcome;
import com.corpbank.integration.dto.ClientLookupResponse;
import com.corpbank.integration.dto.DealLookupResponse;
import com.corpbank.integration.feign.ClientProfileFeignClient;
import com.corpbank.integration.feign.DealApplicationFeignClient;
import com.corpbank.integration.service.VerificationDecisionAggregator.AggregationResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

@Service
public class VerificationOrchestratorService {

    private static final Logger log = LoggerFactory.getLogger(VerificationOrchestratorService.class);
    private static final String SYSTEM_ROLE = "ROLE_SYSTEM";

    private final ExternalCheckCacheService cacheService;
    private final ClientProfileFeignClient clientProfileClient;
    private final DealApplicationFeignClient dealApplicationClient;
    private final ResilientExternalChecksClient externalChecksClient;
    private final VerificationDecisionAggregator decisionAggregator;
    private final AuditPersistenceService auditPersistenceService;
    private final KafkaTemplate<String, Object> kafkaTemplate;

    public VerificationOrchestratorService(
            ExternalCheckCacheService cacheService,
            ClientProfileFeignClient clientProfileClient,
            DealApplicationFeignClient dealApplicationClient,
            ResilientExternalChecksClient externalChecksClient,
            VerificationDecisionAggregator decisionAggregator,
            AuditPersistenceService auditPersistenceService,
            KafkaTemplate<String, Object> kafkaTemplate) {
        this.cacheService = cacheService;
        this.clientProfileClient = clientProfileClient;
        this.dealApplicationClient = dealApplicationClient;
        this.externalChecksClient = externalChecksClient;
        this.decisionAggregator = decisionAggregator;
        this.auditPersistenceService = auditPersistenceService;
        this.kafkaTemplate = kafkaTemplate;
    }

    /**
     * Executes parallel risk checks outside any database transaction, writes local audit rows,
     * and emits VerificationCompletedEvent using innHash as Kafka partition key.
     */
    public boolean processDossierReady(DossierReadyEvent event) {
        if (!cacheService.tryAcquireEventLock(event.eventId())) {
            log.info("Skipping duplicate DossierReadyEvent eventId={}, dealId={}", event.eventId(), event.dealId());
            return false;
        }

        try {
            ClientLookupResponse client = clientProfileClient.getClientById(event.clientId(), SYSTEM_ROLE);
            DealLookupResponse deal = dealApplicationClient.getDealById(event.dealId(), SYSTEM_ROLE);

            String inn = client.inn();
            String innHash = event.innHash();
            AntiFraudRequest antiFraudRequest = new AntiFraudRequest(
                    event.dealId(),
                    innHash,
                    inn,
                    event.entityType(),
                    event.productType(),
                    deal.requestedAmount()
            );

            CompletableFuture<CheckExecutionOutcome> fnsFuture = executeWithCache(
                    CheckSource.FNS, innHash, () -> externalChecksClient.checkFnsAsync(inn));
            CompletableFuture<CheckExecutionOutcome> sparkFuture = executeWithCache(
                    CheckSource.SPARK, innHash, () -> externalChecksClient.checkSparkAsync(inn));
            CompletableFuture<CheckExecutionOutcome> bkiFuture = executeWithCache(
                    CheckSource.BKI, innHash, () -> externalChecksClient.checkBkiAsync(inn));
            CompletableFuture<CheckExecutionOutcome> antiFraudFuture = executeWithCache(
                    CheckSource.ANTIFRAUD, innHash, () -> externalChecksClient.checkAntiFraudAsync(antiFraudRequest));

            CompletableFuture.allOf(fnsFuture, sparkFuture, bkiFuture, antiFraudFuture).join();

            List<CheckExecutionOutcome> outcomes = List.of(
                    fnsFuture.join(),
                    sparkFuture.join(),
                    bkiFuture.join(),
                    antiFraudFuture.join()
            );

            AggregationResult aggregation = decisionAggregator.aggregateOutcomes(outcomes);
            auditPersistenceService.saveVerificationAudits(
                    event.dealId(), innHash, event.verificationCycleId(), outcomes);

            VerificationCompletedEvent completedEvent = new VerificationCompletedEvent(
                    UUID.randomUUID(),
                    event.dealId(),
                    innHash,
                    event.verificationCycleId(),
                    aggregation.verdict(),
                    aggregation.checkResults(),
                    aggregation.summary(),
                    Instant.now()
            );

            kafkaTemplate.send(KafkaTopics.VERIFICATION_RESULTS, innHash, completedEvent)
                    .get(5, TimeUnit.SECONDS);

            log.info("Completed verification dealId={}, cycleId={}, verdict={}, summary={}",
                    event.dealId(), event.verificationCycleId(), aggregation.verdict(), aggregation.summary());
            return true;
        } catch (Exception ex) {
            // Release idempotency lock on failure so Kafka error handler retries and DLT recovery can process it.
            cacheService.releaseEventLock(event.eventId());
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("Failed to verify dossier dealId=" + event.dealId(), ex);
        }
    }

    private CompletableFuture<CheckExecutionOutcome> executeWithCache(
            CheckSource source,
            String innHash,
            Supplier<CompletableFuture<CheckExecutionOutcome>> remoteSupplier) {
        return cacheService.getCachedExternalCheck(source, innHash)
                .map(CompletableFuture::completedFuture)
                .orElseGet(() -> remoteSupplier.get()
                        .thenApply(outcome -> {
                            cacheService.putCachedExternalCheck(source, innHash, outcome);
                            return outcome;
                        }));
    }
}
