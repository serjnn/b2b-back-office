package com.corpbank.deal.service;

import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.domain.ProductType;
import com.corpbank.common.pagination.CursorPageResponse;
import com.corpbank.common.security.HmacPartitionKeyGenerator;
import com.corpbank.deal.dto.ClientSummaryDto;
import com.corpbank.deal.dto.DealCreateRequest;
import com.corpbank.deal.dto.DealResponse;
import com.corpbank.deal.dto.DealStatusUpdateRequest;
import com.corpbank.deal.feign.ClientProfileFeignClient;
import com.corpbank.deal.security.UserPrincipal;
import com.corpbank.deal.service.DealExceptions.ClientLookupException;
import com.corpbank.deal.service.DealExceptions.DealAccessDeniedException;
import feign.FeignException;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * Application service coordinating external client lookup (outside {@code @Transactional})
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

    public DealResponse createDeal(DealCreateRequest request, UserPrincipal principal) {
        // External Feign lookup runs outside @Transactional so DB connections are never held across HTTP I/O.
        ClientSummaryDto client = fetchClient(request.clientId());

        String effectiveManagerTab = resolveManagerTab(request, client, principal);
        String innHash = hmacPartitionKeyGenerator.generate(client.inn());
        return persistenceService.createDeal(request, client, innHash, effectiveManagerTab);
    }

    public DealResponse getDeal(UUID dealId, UserPrincipal principal) {
        return persistenceService.getDeal(dealId, principal);
    }

    public DealResponse updateStatus(UUID dealId, DealStatusUpdateRequest request, UserPrincipal principal) {
        return persistenceService.updateStatus(dealId, request, principal);
    }

    public CursorPageResponse<DealResponse> listDeals(
            DealStatus status,
            ProductType productType,
            String managerTabNumber,
            String cursor,
            int limit,
            UserPrincipal principal) {

        int boundedLimit = Math.min(Math.max(limit, 1), 100);
        String effectiveManagerFilter = managerTabNumber;
        if (principal.isManager()) {
            if (principal.tabNumber() == null || principal.tabNumber().isBlank()) {
                throw new DealAccessDeniedException("Manager X-User-Tab header is required");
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
            throw new ClientLookupException("Client not found in client-profile-service: " + clientId, ex);
        } catch (FeignException ex) {
            throw new ClientLookupException("Failed to fetch client profile for clientId=" + clientId, ex);
        }
    }

    private String resolveManagerTab(DealCreateRequest request, ClientSummaryDto client, UserPrincipal principal) {
        if (principal.isManager()) {
            if (principal.tabNumber() == null || principal.tabNumber().isBlank()) {
                throw new DealAccessDeniedException("Manager X-User-Tab header is required");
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
}
