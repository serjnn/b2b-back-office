package com.corpbank.deal.service;

import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.domain.ProductType;
import com.corpbank.common.pagination.CursorPageResponse;
import com.corpbank.common.security.CorpBankPrincipal;
import com.corpbank.common.security.HmacPartitionKeyGenerator;
import com.corpbank.deal.dto.ClientSummaryDto;
import com.corpbank.deal.dto.DealCreateRequest;
import com.corpbank.deal.dto.DealResponse;
import com.corpbank.deal.dto.DealStatusUpdateRequest;
import com.corpbank.deal.feign.ClientProfileFeignClient;
import com.corpbank.deal.service.DealExceptions.ClientLookupException;
import com.corpbank.deal.service.DealExceptions.ClientNotFoundForDealException;
import com.corpbank.deal.service.DealExceptions.DealAccessDeniedException;
import feign.FeignException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Application service coordinating idempotency checks, external client lookup (outside {@code @Transactional}),
 * and local PostgreSQL deal mutations.
 */
@Service
public class DealService {

    private final DealPersistenceService persistenceService;
    private final ClientProfileFeignClient clientProfileFeignClient;
    private final HmacPartitionKeyGenerator hmacPartitionKeyGenerator;

    public DealService(
            DealPersistenceService persistenceService,
            ClientProfileFeignClient clientProfileFeignClient,
            HmacPartitionKeyGenerator hmacPartitionKeyGenerator) {
        this.persistenceService = persistenceService;
        this.clientProfileFeignClient = clientProfileFeignClient;
        this.hmacPartitionKeyGenerator = hmacPartitionKeyGenerator;
    }

    public DealCreateResult createDeal(
            DealCreateRequest request,
            String idempotencyKey,
            CorpBankPrincipal principal) {

        String trimmedKey = idempotencyKey != null ? idempotencyKey.trim() : "";
        if (trimmedKey.isEmpty()) {
            throw new IllegalArgumentException("Idempotency-Key header must not be blank");
        }
        String requestHash = computeRequestHash(request, principal);

        Optional<DealResponse> existing = persistenceService.findIdempotentDeal(trimmedKey, requestHash);
        if (existing.isPresent()) {
            return new DealCreateResult(existing.get(), true);
        }

        // External Feign lookup runs outside @Transactional so DB connections are never held across HTTP I/O.
        ClientSummaryDto client = fetchClient(request.clientId());

        String effectiveManagerTab = resolveManagerTab(request, client, principal);
        String innHash = hmacPartitionKeyGenerator.generate(client.inn());

        try {
            DealResponse created = persistenceService.createDeal(
                    request, client, innHash, effectiveManagerTab, trimmedKey, requestHash);
            return new DealCreateResult(created, false);
        } catch (DataIntegrityViolationException ex) {
            return persistenceService.findIdempotentDeal(trimmedKey, requestHash)
                    .map(found -> new DealCreateResult(found, true))
                    .orElseThrow(() -> ex);
        }
    }

    public DealResponse getDeal(UUID dealId, CorpBankPrincipal principal) {
        return persistenceService.getDeal(dealId, principal);
    }

    public DealResponse updateStatus(UUID dealId, DealStatusUpdateRequest request, CorpBankPrincipal principal) {
        return persistenceService.updateStatus(dealId, request, principal);
    }

    public CursorPageResponse<DealResponse> listDeals(
            DealStatus status,
            ProductType productType,
            String managerTabNumber,
            String cursor,
            int limit,
            CorpBankPrincipal principal) {

        int boundedLimit = Math.min(Math.max(limit, 1), 100);
        String effectiveManagerFilter = managerTabNumber;
        if (principal.isManager()) {
            if (principal.tabNumber() == null || principal.tabNumber().isBlank()) {
                throw new DealAccessDeniedException("Manager tab number is required");
            }
            if (managerTabNumber != null && !managerTabNumber.isBlank()
                    && !managerTabNumber.trim().equals(principal.tabNumber())) {
                throw new DealAccessDeniedException("IDOR blocked: cannot query another manager's deals");
            }
            effectiveManagerFilter = principal.tabNumber();
        }
        return persistenceService.searchDeals(status, productType, effectiveManagerFilter, cursor, boundedLimit);
    }

    private ClientSummaryDto fetchClient(UUID clientId) {
        try {
            return clientProfileFeignClient.getClientById(clientId, "ROLE_SYSTEM");
        } catch (FeignException.NotFound ex) {
            throw new ClientNotFoundForDealException("Client not found in client-profile-service: " + clientId);
        } catch (FeignException ex) {
            throw new ClientLookupException("Failed to fetch client profile for clientId=" + clientId, ex);
        }
    }

    private String resolveManagerTab(DealCreateRequest request, ClientSummaryDto client, CorpBankPrincipal principal) {
        if (principal.isManager()) {
            if (principal.tabNumber() == null || principal.tabNumber().isBlank()) {
                throw new DealAccessDeniedException("Manager tab number is required");
            }
            if (client.activeManagerTabNumber() != null
                    && !client.activeManagerTabNumber().equals(principal.tabNumber())) {
                throw new DealAccessDeniedException("IDOR blocked: client is assigned to another manager");
            }
            return principal.tabNumber();
        }
        if (request.managerTabNumber() != null && !request.managerTabNumber().isBlank()) {
            return request.managerTabNumber().trim();
        }
        if (client.activeManagerTabNumber() != null && !client.activeManagerTabNumber().isBlank()) {
            return client.activeManagerTabNumber();
        }
        return principal.actorIdentifier();
    }

    private static String computeRequestHash(DealCreateRequest request, CorpBankPrincipal principal) {
        String canonical = String.join("|",
                principal.actorIdentifier(),
                request.clientId().toString(),
                request.productType().name(),
                request.requestedAmount().setScale(2, RoundingMode.HALF_UP).toPlainString(),
                request.currency(),
                Integer.toString(request.termMonths()),
                Objects.toString(request.managerTabNumber(), "")
        );
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    public record DealCreateResult(DealResponse deal, boolean replayed) {
    }
}
