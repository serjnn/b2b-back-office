package com.corpbank.deal.service;

import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.domain.VerificationVerdict;
import com.corpbank.common.event.CorpBankEvent;
import com.corpbank.common.event.DealClosedEvent;
import com.corpbank.common.event.DealCreatedEvent;
import com.corpbank.common.event.DealStatusChangedEvent;
import com.corpbank.common.event.DossierInvalidatedEvent;
import com.corpbank.common.event.DossierReadyEvent;
import com.corpbank.common.event.KafkaTopics;
import com.corpbank.common.event.VerificationCompletedEvent;
import com.corpbank.common.pagination.CursorCodec;
import com.corpbank.common.pagination.CursorPageResponse;
import com.corpbank.common.pagination.CursorToken;
import com.corpbank.common.security.CorpBankPrincipal;
import com.corpbank.deal.domain.ApiIdempotency;
import com.corpbank.deal.domain.Deal;
import com.corpbank.deal.domain.DealStateMachine;
import com.corpbank.deal.domain.DealStatusHistory;
import com.corpbank.deal.domain.OutboxEvent;
import com.corpbank.deal.dto.ClientSummaryDto;
import com.corpbank.deal.dto.DealCreateRequest;
import com.corpbank.deal.dto.DealResponse;
import com.corpbank.deal.dto.DealStatusUpdateRequest;
import com.corpbank.deal.repository.ApiIdempotencyRepository;
import com.corpbank.deal.repository.DealQueryRepository;
import com.corpbank.deal.repository.DealRepository;
import com.corpbank.deal.repository.DealStatusHistoryRepository;
import com.corpbank.deal.repository.OutboxEventRepository;
import com.corpbank.deal.service.DealExceptions.DealAccessDeniedException;
import com.corpbank.deal.service.DealExceptions.DealNotFoundException;
import com.corpbank.deal.service.DealExceptions.IdempotencyConflictException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Owns strictly local PostgreSQL transactions (deals + deal_status_history + outbox_events + api_idempotency).
 * No external HTTP/Kafka blocking calls occur inside these transactional methods.
 */
@Service
public class DealPersistenceService {

    private static final Logger log = LoggerFactory.getLogger(DealPersistenceService.class);
    private static final Duration IDEMPOTENCY_TTL = Duration.ofHours(24);

    private final DealRepository dealRepository;
    private final DealStatusHistoryRepository historyRepository;
    private final DealQueryRepository dealQueryRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ApiIdempotencyRepository apiIdempotencyRepository;
    private final DealStateMachine stateMachine;
    private final ObjectMapper objectMapper;

    public DealPersistenceService(
            DealRepository dealRepository,
            DealStatusHistoryRepository historyRepository,
            DealQueryRepository dealQueryRepository,
            OutboxEventRepository outboxEventRepository,
            ApiIdempotencyRepository apiIdempotencyRepository,
            DealStateMachine stateMachine,
            ObjectMapper objectMapper) {
        this.dealRepository = dealRepository;
        this.historyRepository = historyRepository;
        this.dealQueryRepository = dealQueryRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.apiIdempotencyRepository = apiIdempotencyRepository;
        this.stateMachine = stateMachine;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public Optional<DealResponse> findIdempotentDeal(String idempotencyKey, String requestHash) {
        Optional<ApiIdempotency> existingOpt = apiIdempotencyRepository.findById(idempotencyKey);
        if (existingOpt.isEmpty()) {
            return Optional.empty();
        }
        ApiIdempotency existing = existingOpt.get();
        if (existing.getExpiresAt().isBefore(Instant.now())) {
            return Optional.empty();
        }
        if (!existing.getRequestHash().equals(requestHash)) {
            throw new IdempotencyConflictException(
                    "Idempotency-Key '" + idempotencyKey + "' was already used with a different request payload");
        }
        Deal deal = dealRepository.findByIdWithHistory(existing.getResponseDealId())
                .orElseThrow(() -> new DealNotFoundException("Deal not found for idempotency record: "
                        + existing.getResponseDealId()));
        return Optional.of(DealMapper.toResponse(deal, deal.getStatusHistory()));
    }

    @Transactional
    public DealResponse createDeal(
            DealCreateRequest request,
            ClientSummaryDto client,
            String innHash,
            String managerTabNumber,
            String idempotencyKey,
            String requestHash) {

        Optional<ApiIdempotency> existingOpt = apiIdempotencyRepository.findById(idempotencyKey);
        if (existingOpt.isPresent()) {
            ApiIdempotency existing = existingOpt.get();
            if (existing.getExpiresAt().isAfter(Instant.now())) {
                if (!existing.getRequestHash().equals(requestHash)) {
                    throw new IdempotencyConflictException(
                            "Idempotency-Key '" + idempotencyKey + "' was already used with a different request payload");
                }
                Deal existingDeal = dealRepository.findByIdWithHistory(existing.getResponseDealId())
                        .orElseThrow(() -> new DealNotFoundException("Deal not found: " + existing.getResponseDealId()));
                return DealMapper.toResponse(existingDeal, existingDeal.getStatusHistory());
            }
            apiIdempotencyRepository.delete(existing);
            apiIdempotencyRepository.flush();
        }

        Deal deal = new Deal(
                client.clientId(),
                innHash,
                request.productType(),
                request.requestedAmount(),
                request.currency().trim(),
                request.termMonths(),
                managerTabNumber
        );

        Deal saved = dealRepository.saveAndFlush(deal);
        apiIdempotencyRepository.saveAndFlush(new ApiIdempotency(
                idempotencyKey,
                requestHash,
                saved.getDealId(),
                Instant.now().plus(IDEMPOTENCY_TTL)
        ));

        DealCreatedEvent event = new DealCreatedEvent(
                UUID.randomUUID(),
                saved.getDealId(),
                saved.getClientId(),
                saved.getInnHash(),
                client.entityType(),
                saved.getProductType(),
                saved.getRequestedAmount(),
                saved.getCurrency(),
                saved.getTermMonths(),
                saved.getVerificationCycleId(),
                saved.getManagerTabNumber(),
                saved.getCreatedAt()
        );
        persistOutboxEvent(KafkaTopics.DEALS_EVENTS, saved.getDealId(), saved.getInnHash(), event);

        return DealMapper.toResponse(saved, saved.getStatusHistory());
    }

    @Transactional(readOnly = true)
    public DealResponse getDeal(UUID dealId, CorpBankPrincipal principal) {
        Deal deal = dealRepository.findByIdWithHistory(dealId)
                .orElseThrow(() -> new DealNotFoundException("Deal not found: " + dealId));
        enforceAccess(deal, principal);
        return DealMapper.toResponse(deal, deal.getStatusHistory());
    }

    @Transactional
    public DealResponse updateStatus(UUID dealId, DealStatusUpdateRequest request, CorpBankPrincipal principal) {
        Deal deal = dealRepository.findByIdWithHistory(dealId)
                .orElseThrow(() -> new DealNotFoundException("Deal not found: " + dealId));
        enforceAccess(deal, principal);

        // Mandatory optimistic concurrency check guards against concurrent stale PATCH calls (409 Conflict).
        if (!request.expectedVersion().equals(deal.getVersion())) {
            throw new OptimisticLockingFailureException(
                    "Stale deal version: expected=" + request.expectedVersion() + ", actual=" + deal.getVersion());
        }

        DealStatus fromStatus = deal.getStatus();
        DealStatus targetStatus = request.targetStatus();
        stateMachine.validateOperatorTransition(fromStatus, targetStatus, principal, deal);

        if (targetStatus == DealStatus.REJECTED) {
            if (request.rejectionReason() == null || request.rejectionReason().isBlank()) {
                throw new IllegalArgumentException("rejectionReason is required when transitioning to REJECTED");
            }
            if (request.approvedAmount() != null) {
                throw new IllegalArgumentException("approvedAmount must not be provided when rejecting a deal");
            }
        }

        BigDecimal effectiveApprovedAmount = request.approvedAmount() != null
                ? request.approvedAmount().setScale(2, RoundingMode.HALF_UP)
                : null;
        if (effectiveApprovedAmount != null && effectiveApprovedAmount.compareTo(deal.getRequestedAmount()) > 0) {
            throw new IllegalArgumentException(
                    "approvedAmount (" + effectiveApprovedAmount + ") cannot exceed requestedAmount ("
                            + deal.getRequestedAmount() + ")");
        }
        if ((targetStatus == DealStatus.SIGNING || targetStatus == DealStatus.CLOSED_WON)
                && effectiveApprovedAmount == null && deal.getApprovedAmount() == null) {
            effectiveApprovedAmount = deal.getRequestedAmount();
        }

        // Only record analystTabNumber during underwriting decisions; closing in SIGNING preserves the underwriter.
        String analystTab = (fromStatus == DealStatus.UNDERWRITING && !principal.isManager() && principal.tabNumber() != null)
                ? principal.tabNumber()
                : null;

        deal.applyTransition(
                targetStatus,
                principal.actorIdentifier(),
                request.comment() != null ? request.comment() : "Status updated via API",
                effectiveApprovedAmount,
                request.rejectionReason(),
                analystTab
        );

        Deal saved = dealRepository.saveAndFlush(deal);

        DealStatusChangedEvent statusChangedEvent = new DealStatusChangedEvent(
                UUID.randomUUID(),
                saved.getDealId(),
                saved.getInnHash(),
                fromStatus,
                targetStatus,
                principal.actorIdentifier(),
                request.comment(),
                saved.getVerificationCycleId(),
                saved.getUpdatedAt()
        );
        persistOutboxEvent(KafkaTopics.DEALS_EVENTS, saved.getDealId(), saved.getInnHash(), statusChangedEvent);

        if (targetStatus == DealStatus.CLOSED_WON) {
            DealClosedEvent closedEvent = new DealClosedEvent(
                    UUID.randomUUID(),
                    saved.getDealId(),
                    saved.getClientId(),
                    saved.getInnHash(),
                    saved.getProductType(),
                    saved.getApprovedAmount() != null ? saved.getApprovedAmount() : saved.getRequestedAmount(),
                    saved.getCurrency(),
                    saved.getTermMonths(),
                    saved.getManagerTabNumber(),
                    saved.getAnalystTabNumber(),
                    Instant.now()
            );
            persistOutboxEvent(KafkaTopics.DEALS_CLOSED, saved.getDealId(), saved.getInnHash(), closedEvent);
        }

        return DealMapper.toResponse(saved, saved.getStatusHistory());
    }

    @Transactional
    public void handleDossierReady(DossierReadyEvent event) {
        dealRepository.findByIdWithHistory(event.dealId()).ifPresentOrElse(deal -> {
            if (event.verificationCycleId() != deal.getVerificationCycleId()) {
                log.warn("Ignoring stale DossierReadyEvent dealId={}, eventCycle={}, dealCycle={}",
                        event.dealId(), event.verificationCycleId(), deal.getVerificationCycleId());
                return;
            }
            if (deal.getStatus() != DealStatus.DOCS_PENDING) {
                log.info("Skipping DossierReadyEvent because dealId={} is already in status={}",
                        deal.getDealId(), deal.getStatus());
                return;
            }
            stateMachine.validateSystemTransition(deal.getStatus(), DealStatus.VERIFICATION);
            deal.applyTransition(
                    DealStatus.VERIFICATION,
                    "SYSTEM_DOSSIER",
                    "All required documents validated",
                    null,
                    null,
                    null
            );
            dealRepository.saveAndFlush(deal);
        }, () -> log.warn("Deal not found for DossierReadyEvent dealId={}", event.dealId()));
    }

    @Transactional
    public void handleDossierInvalidated(DossierInvalidatedEvent event) {
        dealRepository.findByIdWithHistory(event.dealId()).ifPresentOrElse(deal -> {
            if (deal.getStatus().isTerminal()) {
                log.info("Ignoring DossierInvalidatedEvent for terminal dealId={} status={}",
                        deal.getDealId(), deal.getStatus());
                return;
            }
            if (stateMachine.isEligibleForDossierRollback(deal.getStatus())) {
                String reason = "Dossier invalidated (" + event.revokedDocType() + "): " + event.reason();
                deal.rollbackToDocsPending(event.newVerificationCycleId(), reason);
                dealRepository.saveAndFlush(deal);
                log.info("Compensated dealId={} back to DOCS_PENDING, newCycleId={}",
                        deal.getDealId(), deal.getVerificationCycleId());
            } else if (deal.getStatus() == DealStatus.DOCS_PENDING) {
                deal.syncVerificationCycleId(event.newVerificationCycleId());
                dealRepository.saveAndFlush(deal);
            }
        }, () -> log.warn("Deal not found for DossierInvalidatedEvent dealId={}", event.dealId()));
    }

    @Transactional
    public void handleVerificationCompleted(VerificationCompletedEvent event) {
        dealRepository.findByIdWithHistory(event.dealId()).ifPresentOrElse(deal -> {
            if (event.verificationCycleId() != deal.getVerificationCycleId()) {
                log.warn("Rejected out-of-order VerificationCompletedEvent dealId={}, eventCycle={}, dealCycle={}",
                        event.dealId(), event.verificationCycleId(), deal.getVerificationCycleId());
                return;
            }
            if (deal.getStatus().isTerminal()) {
                log.info("Ignoring VerificationCompletedEvent for terminal dealId={} status={}",
                        deal.getDealId(), deal.getStatus());
                return;
            }

            if (deal.getStatus() == DealStatus.DOCS_PENDING) {
                deal.applyTransition(
                        DealStatus.VERIFICATION,
                        "SYSTEM_VERIFICATION",
                        "Implicit transition on verification completion",
                        null,
                        null,
                        null
                );
            }

            if (deal.getStatus() != DealStatus.VERIFICATION) {
                log.info("Ignoring VerificationCompletedEvent for dealId={} in non-verification status={}",
                        deal.getDealId(), deal.getStatus());
                return;
            }

            DealStatus targetStatus = switch (event.verdict()) {
                case AUTO_REJECT -> DealStatus.REJECTED;
                case AUTO_APPROVE -> DealStatus.SIGNING;
                case MANUAL_REVIEW -> DealStatus.UNDERWRITING;
            };

            BigDecimal approvedAmount = targetStatus == DealStatus.SIGNING && deal.getApprovedAmount() == null
                    ? deal.getRequestedAmount()
                    : null;
            String rejectionReason = targetStatus == DealStatus.REJECTED
                    ? event.summary()
                    : null;

            deal.applyTransition(
                    targetStatus,
                    "SYSTEM_VERIFICATION",
                    "Automated checks verdict=" + event.verdict() + ": " + event.summary(),
                    approvedAmount,
                    rejectionReason,
                    null
            );
            dealRepository.saveAndFlush(deal);
            log.info("Applied verification verdict={} to dealId={}, status={}",
                    event.verdict(), deal.getDealId(), targetStatus);
        }, () -> log.warn("Deal not found for VerificationCompletedEvent dealId={}", event.dealId()));
    }

    @Transactional(readOnly = true)
    public CursorPageResponse<DealResponse> searchDeals(
            DealStatus status,
            com.corpbank.common.domain.ProductType productType,
            String managerTabNumber,
            String cursor,
            int limit) {

        CursorToken decodedCursor = cursor != null && !cursor.isBlank() ? CursorCodec.decode(cursor) : null;
        List<Deal> rows = dealQueryRepository.findPage(status, productType, managerTabNumber, decodedCursor, limit + 1);

        boolean hasNext = rows.size() > limit;
        List<Deal> pageDeals = hasNext ? rows.subList(0, limit) : rows;
        if (pageDeals.isEmpty()) {
            return new CursorPageResponse<>(List.of(), null, false);
        }

        List<UUID> dealIds = pageDeals.stream().map(Deal::getDealId).toList();
        Map<UUID, List<DealStatusHistory>> historyByDealId = new HashMap<>();
        for (DealStatusHistory h : historyRepository.findByDealIdsOrdered(dealIds)) {
            historyByDealId.computeIfAbsent(h.getDeal().getDealId(), k -> new ArrayList<>()).add(h);
        }

        List<DealResponse> items = pageDeals.stream()
                .map(deal -> DealMapper.toResponse(deal, historyByDealId.getOrDefault(deal.getDealId(), List.of())))
                .toList();

        Deal last = pageDeals.get(pageDeals.size() - 1);
        String nextCursor = hasNext ? CursorCodec.encode(last.getCreatedAt(), last.getDealId()) : null;
        return new CursorPageResponse<>(items, nextCursor, hasNext);
    }

    private void enforceAccess(Deal deal, CorpBankPrincipal principal) {
        if (principal.isManager()) {
            if (principal.tabNumber() == null || !principal.tabNumber().equals(deal.getManagerTabNumber())) {
                throw new DealAccessDeniedException("IDOR blocked: deal belongs to another manager");
            }
        }
    }

    private void persistOutboxEvent(String topic, UUID aggregateId, String partitionKey, CorpBankEvent event) {
        try {
            String json = objectMapper.writeValueAsString(event);
            outboxEventRepository.save(new OutboxEvent(event.eventId(), aggregateId, partitionKey, topic, json));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize outbox event", ex);
        }
    }
}
