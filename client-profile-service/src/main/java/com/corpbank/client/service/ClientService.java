package com.corpbank.client.service;

import com.corpbank.client.dto.ClientCreateRequest;
import com.corpbank.client.dto.ClientResponse;
import com.corpbank.client.dto.ManagerAssignRequest;
import com.corpbank.client.dto.MdmOrganizationDto;
import com.corpbank.client.feign.MdmFeignClient;
import com.corpbank.client.service.ClientExceptions.ClientAccessDeniedException;
import com.corpbank.client.service.ClientExceptions.ClientNotFoundException;
import com.corpbank.client.service.ClientExceptions.ExternalMdmException;
import com.corpbank.common.domain.EntityType;
import com.corpbank.common.pagination.CursorPageResponse;
import com.corpbank.common.security.CorpBankPrincipal;
import com.corpbank.common.validation.TaxIdChecksums;
import com.corpbank.common.validation.TaxIdChecksums.InnLength;
import com.corpbank.common.validation.TaxIdChecksums.OgrnType;
import feign.FeignException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.Optional;
import java.util.Set;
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
    private final Validator validator;

    @Autowired
    public ClientService(
            ClientPersistenceService persistenceService,
            ClientCardCacheService cacheService,
            MdmFeignClient mdmFeignClient,
            Validator validator) {
        this.persistenceService = persistenceService;
        this.cacheService = cacheService;
        this.mdmFeignClient = mdmFeignClient;
        this.validator = validator;
    }

    public ClientService(
            ClientPersistenceService persistenceService,
            ClientCardCacheService cacheService,
            MdmFeignClient mdmFeignClient) {
        this(persistenceService, cacheService, mdmFeignClient,
                Validation.buildDefaultValidatorFactory().getValidator());
    }

    public ClientResponse createClient(ClientCreateRequest request, CorpBankPrincipal principal) {
        String effectiveManagerTab = resolveEffectiveManagerTab(request, principal);
        ClientResponse created = persistenceService.createClient(request, effectiveManagerTab);
        cacheService.put(created);
        return created;
    }

    public ClientResponse getClientByInn(String inn, CorpBankPrincipal principal) {
        String normalizedInn = inn.trim();
        Optional<ClientResponse> cached = cacheService.get(normalizedInn);
        if (cached.isPresent()) {
            log.debug("Redis cache hit for client inn={}", normalizedInn);
            ClientResponse hit = cached.get();
            enforceAccess(hit, principal);
            return hit;
        }

        Optional<ClientResponse> fromDb = persistenceService.findByInn(normalizedInn);
        if (fromDb.isPresent()) {
            ClientResponse found = fromDb.get();
            cacheService.put(found);
            enforceAccess(found, principal);
            return found;
        }

        // Feign HTTP call to MDM runs strictly outside any @Transactional boundary.
        MdmOrganizationDto mdmData = fetchAndValidateFromMdm(normalizedInn);
        String managerTabForAutoAssign = principal.isManager() ? principal.tabNumber() : null;
        ClientResponse saved = persistenceService.upsertFromMdm(mdmData, managerTabForAutoAssign);
        cacheService.put(saved);
        enforceAccess(saved, principal);
        return saved;
    }

    public ClientResponse getClientById(UUID clientId, CorpBankPrincipal principal) {
        ClientResponse found = persistenceService.findById(clientId)
                .orElseThrow(() -> new ClientNotFoundException("Client not found: " + clientId));
        enforceAccess(found, principal);
        return found;
    }

    public ClientResponse assignManager(String inn, ManagerAssignRequest request, CorpBankPrincipal principal) {
        if (principal.isManager()) {
            throw new ClientAccessDeniedException("Managers cannot reassign client ownership");
        }
        String normalizedInn = inn.trim();
        ClientResponse updated = persistenceService.assignManager(normalizedInn, request);
        cacheService.evict(normalizedInn);
        cacheService.put(updated);
        return updated;
    }

    public CursorPageResponse<ClientResponse> listClients(
            String managerTabNumber,
            String segment,
            String cursor,
            int limit,
            CorpBankPrincipal principal) {

        int boundedLimit = Math.min(Math.max(limit, 1), 100);
        String effectiveManagerFilter = managerTabNumber;
        if (principal.isManager()) {
            if (principal.tabNumber() == null || principal.tabNumber().isBlank()) {
                throw new ClientAccessDeniedException("Manager tab number is required");
            }
            if (managerTabNumber != null && !managerTabNumber.isBlank()
                    && !managerTabNumber.trim().equals(principal.tabNumber())) {
                throw new ClientAccessDeniedException("IDOR blocked: cannot list another manager's clients");
            }
            effectiveManagerFilter = principal.tabNumber();
        }
        return persistenceService.searchClients(effectiveManagerFilter, segment, cursor, boundedLimit);
    }

    private String resolveEffectiveManagerTab(ClientCreateRequest request, CorpBankPrincipal principal) {
        if (request.managerTabNumber() != null && !request.managerTabNumber().isBlank()) {
            if (principal.isManager()
                    && (principal.tabNumber() == null || !principal.tabNumber().equals(request.managerTabNumber().trim()))) {
                throw new ClientAccessDeniedException("IDOR blocked: manager cannot assign client to another tab");
            }
            return request.managerTabNumber().trim();
        }
        return principal.isManager() ? principal.tabNumber() : null;
    }

    private void enforceAccess(ClientResponse client, CorpBankPrincipal principal) {
        if (!principal.isManager()) {
            return;
        }
        if (principal.tabNumber() == null || principal.tabNumber().isBlank()) {
            throw new ClientAccessDeniedException("Manager tab number is required");
        }
        if (!principal.tabNumber().equals(client.activeManagerTabNumber())) {
            throw new ClientAccessDeniedException("IDOR blocked: client is not assigned to manager " + principal.tabNumber());
        }
    }

    private MdmOrganizationDto fetchAndValidateFromMdm(String inn) {
        MdmOrganizationDto mdmData;
        try {
            mdmData = mdmFeignClient.getOrganization(inn);
        } catch (FeignException.NotFound ex) {
            throw new ClientNotFoundException("Client not found locally or in MDM");
        } catch (FeignException ex) {
            throw new ExternalMdmException("Failed to retrieve organization from MDM", ex);
        }
        validateMdmOrganization(mdmData);
        return mdmData;
    }

    private void validateMdmOrganization(MdmOrganizationDto mdmData) {
        if (mdmData == null) {
            throw new ExternalMdmException("Empty response received from MDM", null);
        }
        if (validator != null) {
            Set<ConstraintViolation<MdmOrganizationDto>> violations = validator.validate(mdmData);
            if (!violations.isEmpty()) {
                throw new ExternalMdmException("Invalid organization payload received from MDM", null);
            }
        }
        if (mdmData.entityType() == EntityType.LEGAL_ENTITY) {
            if (!TaxIdChecksums.isValidInn(mdmData.inn(), InnLength.LEGAL_ENTITY_10)
                    || !TaxIdChecksums.isValidOgrn(mdmData.ogrn(), OgrnType.OGRN_13)
                    || mdmData.kpp() == null || !mdmData.kpp().matches("^\\d{9}$")
                    || mdmData.fullName() == null || mdmData.fullName().isBlank()
                    || mdmData.shortName() == null || mdmData.shortName().isBlank()) {
                throw new ExternalMdmException("Incomplete Legal Entity fields received from MDM", null);
            }
        } else if (mdmData.entityType() == EntityType.IE) {
            if (!TaxIdChecksums.isValidInn(mdmData.inn(), InnLength.IE_12)
                    || !TaxIdChecksums.isValidOgrn(mdmData.ogrn(), OgrnType.OGRNIP_15)
                    || mdmData.lastName() == null || mdmData.lastName().isBlank()
                    || mdmData.firstName() == null || mdmData.firstName().isBlank()
                    || mdmData.birthDate() == null || !mdmData.birthDate().isBefore(LocalDate.now())) {
                throw new ExternalMdmException("Incomplete Individual Entrepreneur fields received from MDM", null);
            }
        } else {
            throw new ExternalMdmException("Unsupported entityType received from MDM", null);
        }
    }
}
