package com.corpbank.client.service;

import com.corpbank.client.domain.Client;
import com.corpbank.client.domain.Holding;
import com.corpbank.client.domain.IndividualEntrepreneur;
import com.corpbank.client.domain.LegalEntity;
import com.corpbank.client.domain.ManagerAssignment;
import com.corpbank.client.dto.ClientCreateRequest;
import com.corpbank.client.dto.ClientResponse;
import com.corpbank.client.dto.HoldingCreateRequest;
import com.corpbank.client.dto.HoldingResponse;
import com.corpbank.client.dto.IeCreateRequest;
import com.corpbank.client.dto.LegalEntityCreateRequest;
import com.corpbank.client.dto.ManagerAssignRequest;
import com.corpbank.client.dto.MdmOrganizationDto;
import com.corpbank.client.repository.ClientQueryRepository;
import com.corpbank.client.repository.ClientRepository;
import com.corpbank.client.repository.HoldingRepository;
import com.corpbank.client.repository.ManagerAssignmentRepository;
import com.corpbank.client.service.ClientExceptions.ClientNotFoundException;
import com.corpbank.client.service.ClientExceptions.DuplicateClientException;
import com.corpbank.client.service.ClientExceptions.HoldingNotFoundException;
import com.corpbank.client.service.ClientMapper.HoldingSummary;
import com.corpbank.common.domain.EntityType;
import com.corpbank.common.pagination.CursorCodec;
import com.corpbank.common.pagination.CursorPageResponse;
import com.corpbank.common.pagination.CursorToken;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Isolates all database transactions strictly to local PostgreSQL operations.
 * External Feign calls (MDM) and Redis I/O intentionally live outside this class so
 * HikariCP connections are never held open during network calls.
 */
@Service
public class ClientPersistenceService {

    private static final String DEFAULT_RISK_LEVEL = "LOW";
    private static final String DEFAULT_DEPARTMENT = "CORP_HQ";

    private final ClientRepository clientRepository;
    private final ClientQueryRepository clientQueryRepository;
    private final HoldingRepository holdingRepository;
    private final ManagerAssignmentRepository managerAssignmentRepository;

    public ClientPersistenceService(
            ClientRepository clientRepository,
            ClientQueryRepository clientQueryRepository,
            HoldingRepository holdingRepository,
            ManagerAssignmentRepository managerAssignmentRepository) {
        this.clientRepository = clientRepository;
        this.clientQueryRepository = clientQueryRepository;
        this.holdingRepository = holdingRepository;
        this.managerAssignmentRepository = managerAssignmentRepository;
    }

    @Transactional(readOnly = true)
    public Optional<ClientResponse> findByInn(String inn) {
        return clientRepository.findByInnWithAssignments(inn)
                .map(client -> toSingleClientResponse(client));
    }

    @Transactional(readOnly = true)
    public Optional<ClientResponse> findById(UUID clientId) {
        return clientRepository.findByIdWithAssignments(clientId)
                .map(client -> toSingleClientResponse(client));
    }

    @Transactional
    public ClientResponse createClient(ClientCreateRequest request, String effectiveManagerTab) {
        if (clientRepository.existsByInn(request.inn())) {
            throw new DuplicateClientException("Client with INN already exists");
        }

        String riskLevel = request.riskLevel() != null && !request.riskLevel().isBlank()
                ? request.riskLevel().trim()
                : DEFAULT_RISK_LEVEL;

        Client client;
        HoldingSummary holdingSummary = null;
        if (request instanceof LegalEntityCreateRequest leReq) {
            Holding holding = null;
            if (leReq.holdingId() != null) {
                holding = holdingRepository.findById(leReq.holdingId())
                        .orElseThrow(() -> new HoldingNotFoundException("Holding not found: " + leReq.holdingId()));
                holdingSummary = new HoldingSummary(holding.getHoldingId(), holding.getHoldingName());
            }
            client = new LegalEntity(
                    leReq.inn().trim(),
                    leReq.ogrn().trim(),
                    leReq.kpp().trim(),
                    leReq.fullName().trim(),
                    leReq.shortName().trim(),
                    leReq.okvedMain().trim(),
                    leReq.segment().trim(),
                    riskLevel,
                    holding,
                    null
            );
        } else if (request instanceof IeCreateRequest ieReq) {
            client = new IndividualEntrepreneur(
                    ieReq.inn().trim(),
                    ieReq.ogrn().trim(),
                    ieReq.lastName().trim(),
                    ieReq.firstName().trim(),
                    ieReq.middleName() != null ? ieReq.middleName().trim() : null,
                    ieReq.birthDate(),
                    ieReq.okvedMain().trim(),
                    ieReq.segment().trim(),
                    riskLevel,
                    null
            );
        } else {
            throw new IllegalArgumentException("Unsupported request type");
        }

        if (effectiveManagerTab != null && !effectiveManagerTab.isBlank()) {
            String dept = request.departmentCode() != null && !request.departmentCode().isBlank()
                    ? request.departmentCode().trim()
                    : DEFAULT_DEPARTMENT;
            client.assignActiveManager(effectiveManagerTab.trim(), dept);
        }

        try {
            Client saved = clientRepository.saveAndFlush(client);
            return ClientMapper.toResponse(
                    saved,
                    saved.findActiveManagerAssignment().orElse(null),
                    holdingSummary
            );
        } catch (DataIntegrityViolationException ex) {
            throw new DuplicateClientException("Client with INN already exists");
        }
    }

    @Transactional
    public ClientResponse upsertFromMdm(MdmOrganizationDto mdm, String optionalManagerTab) {
        Optional<Client> existing = clientRepository.findByInnWithAssignments(mdm.inn());
        if (existing.isPresent()) {
            return toSingleClientResponse(existing.get());
        }

        Instant now = Instant.now();
        Client created;
        if (mdm.entityType() == EntityType.LEGAL_ENTITY) {
            created = new LegalEntity(
                    mdm.inn(),
                    mdm.ogrn(),
                    mdm.kpp(),
                    mdm.fullName(),
                    mdm.shortName(),
                    mdm.okvedMain(),
                    mdm.segment(),
                    mdm.riskLevel(),
                    null,
                    now
            );
        } else {
            created = new IndividualEntrepreneur(
                    mdm.inn(),
                    mdm.ogrn(),
                    mdm.lastName(),
                    mdm.firstName(),
                    mdm.middleName(),
                    mdm.birthDate(),
                    mdm.okvedMain(),
                    mdm.segment(),
                    mdm.riskLevel(),
                    now
            );
        }

        if (optionalManagerTab != null && !optionalManagerTab.isBlank()) {
            created.assignActiveManager(optionalManagerTab.trim(), DEFAULT_DEPARTMENT);
        }

        try {
            Client saved = clientRepository.saveAndFlush(created);
            return ClientMapper.toResponse(saved, saved.findActiveManagerAssignment().orElse(null), null);
        } catch (DataIntegrityViolationException ex) {
            return clientRepository.findByInnWithAssignments(mdm.inn())
                    .map(this::toSingleClientResponse)
                    .orElseThrow(() -> ex);
        }
    }

    @Transactional
    public ClientResponse assignManager(String inn, ManagerAssignRequest request) {
        Client client = clientRepository.findByInnWithAssignments(inn)
                .orElseThrow(() -> new ClientNotFoundException("Client not found"));
        client.assignActiveManager(request.managerTabNumber().trim(), request.departmentCode().trim());
        clientRepository.saveAndFlush(client);
        return toSingleClientResponse(client);
    }

    @Transactional(readOnly = true)
    public CursorPageResponse<ClientResponse> searchClients(
            String managerTabNumber,
            String segment,
            String cursor,
            int limit) {

        CursorToken decodedCursor = cursor != null && !cursor.isBlank() ? CursorCodec.decode(cursor) : null;
        List<Client> rows = clientQueryRepository.findPage(managerTabNumber, segment, decodedCursor, limit + 1);

        boolean hasNext = rows.size() > limit;
        List<Client> pageClients = hasNext ? rows.subList(0, limit) : rows;
        if (pageClients.isEmpty()) {
            return new CursorPageResponse<>(List.of(), null, false);
        }

        List<UUID> clientIds = pageClients.stream().map(Client::getClientId).toList();

        // Batch-load active manager assignments and holdings in O(1) queries to prevent N+1.
        Map<UUID, ManagerAssignment> assignmentsByClientId = new HashMap<>();
        for (ManagerAssignment assignment : managerAssignmentRepository.findActiveByClientIds(clientIds)) {
            assignmentsByClientId.put(assignment.getClient().getClientId(), assignment);
        }

        Map<UUID, HoldingSummary> holdingsByClientId = loadHoldingSummariesIfNeeded(pageClients, clientIds);

        List<ClientResponse> items = pageClients.stream()
                .map(client -> ClientMapper.toResponse(
                        client,
                        assignmentsByClientId.get(client.getClientId()),
                        holdingsByClientId.get(client.getClientId())
                ))
                .toList();

        Client last = pageClients.get(pageClients.size() - 1);
        String nextCursor = hasNext ? CursorCodec.encode(last.getCreatedAt(), last.getClientId()) : null;
        return new CursorPageResponse<>(items, nextCursor, hasNext);
    }

    @Transactional
    public HoldingResponse createHolding(HoldingCreateRequest request) {
        Holding holding = new Holding(request.holdingName().trim(), request.headCompanyId());
        Holding saved = holdingRepository.saveAndFlush(holding);
        return new HoldingResponse(
                saved.getHoldingId(),
                saved.getHoldingName(),
                saved.getHeadCompanyId(),
                saved.getCreatedAt()
        );
    }

    @Transactional(readOnly = true)
    public List<HoldingResponse> listHoldings() {
        return holdingRepository.findAll().stream()
                .map(h -> new HoldingResponse(h.getHoldingId(), h.getHoldingName(), h.getHeadCompanyId(), h.getCreatedAt()))
                .toList();
    }

    private ClientResponse toSingleClientResponse(Client client) {
        HoldingSummary holdingSummary = null;
        if (client instanceof LegalEntity le && le.getHolding() != null) {
            List<Object[]> summaries = clientRepository.findHoldingSummariesByClientIds(List.of(client.getClientId()));
            if (!summaries.isEmpty()) {
                Object[] row = summaries.get(0);
                holdingSummary = new HoldingSummary((UUID) row[1], (String) row[2]);
            }
        }
        return ClientMapper.toResponse(
                client,
                client.findActiveManagerAssignment().orElse(null),
                holdingSummary
        );
    }

    private Map<UUID, HoldingSummary> loadHoldingSummariesIfNeeded(List<Client> pageClients, List<UUID> clientIds) {
        boolean anyLegalEntityHasHolding = pageClients.stream()
                .filter(LegalEntity.class::isInstance)
                .map(LegalEntity.class::cast)
                .anyMatch(le -> le.getHolding() != null);
        if (!anyLegalEntityHasHolding) {
            return Map.of();
        }
        Map<UUID, HoldingSummary> result = new HashMap<>();
        for (Object[] row : clientRepository.findHoldingSummariesByClientIds(clientIds)) {
            result.put((UUID) row[0], new HoldingSummary((UUID) row[1], (String) row[2]));
        }
        return result;
    }
}
