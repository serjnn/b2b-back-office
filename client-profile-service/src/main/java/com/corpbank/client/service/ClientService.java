package com.corpbank.client.service;

import com.corpbank.client.dto.ClientCreateRequest;
import com.corpbank.client.dto.ClientResponse;
import com.corpbank.client.dto.ManagerAssignRequest;
import com.corpbank.client.dto.MdmOrganizationDto;
import com.corpbank.client.feign.MdmFeignClient;
import com.corpbank.client.security.UserPrincipal;
import com.corpbank.client.service.ClientExceptions.ClientAccessDeniedException;
import com.corpbank.client.service.ClientExceptions.ClientNotFoundException;
import com.corpbank.client.service.ClientExceptions.ExternalMdmException;
import com.corpbank.common.pagination.CursorPageResponse;
import feign.FeignException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;

/**
 * Coordinates client card retrieval and mutation across Redis cache, PostgreSQL, and external MDM.
 *
 * <p>CRITICAL: Methods here intentionally omit {@code @Transactional} because Redis lookups and
 * synchronous OpenFeign MDM HTTP calls must never hold HikariCP database connections open.
 */
@Service
public class ClientService {

    private static final Logger log = LoggerFactory.getLogger(ClientService.class);

    private final ClientPersistenceService persistenceService;
    private final ClientCardCacheService cacheService;
    private final MdmFeignClient mdmFeignClient;

    public ClientService(
            ClientPersistenceService persistenceService,
            ClientCardCacheService cacheService,
            MdmFeignClient mdmFeignClient) {
        this.persistenceService = persistenceService;
        this.cacheService = cacheService;
        this.mdmFeignClient = mdmFeignClient;
    }

    public ClientResponse createClient(ClientCreateRequest request, UserPrincipal principal) {
        String effectiveManagerTab = resolveEffectiveManagerTab(request, principal);
        ClientResponse created = persistenceService.createClient(request, effectiveManagerTab);
        cacheService.put(created);
        return created;
    }

    public ClientResponse getClientByInn(String inn, UserPrincipal principal) {
        Optional<ClientResponse> cached = cacheService.get(inn);
        if (cached.isPresent()) {
            log.debug("Redis cache hit for client inn={}", inn);
            ClientResponse hit = cached.get();
            enforceAccess(hit, principal);
            return hit;
        }

        Optional<ClientResponse> fromDb = persistenceService.findByInn(inn);
        if (fromDb.isPresent()) {
            ClientResponse found = fromDb.get();
            cacheService.put(found);
            enforceAccess(found, principal);
            return found;
        }

        // Feign HTTP call to MDM runs strictly outside any @Transactional boundary.
        MdmOrganizationDto mdmData = fetchFromMdm(inn);
        String managerTabForAutoAssign = principal.isManager() ? principal.tabNumber() : null;
        ClientResponse saved = persistenceService.upsertFromMdm(mdmData, managerTabForAutoAssign);
        cacheService.put(saved);
        enforceAccess(saved, principal);
        return saved;
    }

    public ClientResponse getClientById(UUID clientId, UserPrincipal principal) {
        ClientResponse found = persistenceService.findById(clientId)
                .orElseThrow(() -> new ClientNotFoundException("Client not found: " + clientId));
        enforceAccess(found, principal);
        return found;
    }

    public ClientResponse assignManager(String inn, ManagerAssignRequest request, UserPrincipal principal) {
        if (principal.isManager()) {
            throw new ClientAccessDeniedException("Managers cannot reassign client ownership");
        }
        ClientResponse updated = persistenceService.assignManager(inn, request);
        cacheService.evict(inn);
        cacheService.put(updated);
        return updated;
    }

    public CursorPageResponse<ClientResponse> listClients(
            String managerTabNumber,
            String segment,
            String cursor,
            int limit,
            UserPrincipal principal) {

        int boundedLimit = Math.min(Math.max(limit, 1), 100);
        String effectiveManagerFilter = managerTabNumber;
        if (principal.isManager()) {
            if (principal.tabNumber() == null || principal.tabNumber().isBlank()) {
                throw new ClientAccessDeniedException("Manager tab number header X-User-Tab is required");
            }
            if (managerTabNumber != null && !managerTabNumber.isBlank()
                    && !managerTabNumber.trim().equals(principal.tabNumber())) {
                throw new ClientAccessDeniedException("IDOR blocked: cannot list another manager's clients");
            }
            effectiveManagerFilter = principal.tabNumber();
        }
        return persistenceService.searchClients(effectiveManagerFilter, segment, cursor, boundedLimit);
    }

    private String resolveEffectiveManagerTab(ClientCreateRequest request, UserPrincipal principal) {
        if (request.managerTabNumber() != null && !request.managerTabNumber().isBlank()) {
            if (principal.isManager()
                    && (principal.tabNumber() == null || !principal.tabNumber().equals(request.managerTabNumber().trim()))) {
                throw new ClientAccessDeniedException("IDOR blocked: manager cannot assign client to another tab");
            }
            return request.managerTabNumber().trim();
        }
        return principal.isManager() ? principal.tabNumber() : null;
    }

    private void enforceAccess(ClientResponse client, UserPrincipal principal) {
        if (!principal.isManager()) {
            return;
        }
        if (principal.tabNumber() == null || principal.tabNumber().isBlank()) {
            throw new ClientAccessDeniedException("Manager tab number header X-User-Tab is required");
        }
        if (!principal.tabNumber().equals(client.activeManagerTabNumber())) {
            throw new ClientAccessDeniedException("IDOR blocked: client is not assigned to manager " + principal.tabNumber());
        }
    }

    private MdmOrganizationDto fetchFromMdm(String inn) {
        try {
            return mdmFeignClient.getOrganization(inn);
        } catch (FeignException.NotFound ex) {
            throw new ClientNotFoundException("Client not found locally or in MDM");
        } catch (FeignException ex) {
            throw new ExternalMdmException("Failed to retrieve organization from MDM", ex);
        }
    }
}
