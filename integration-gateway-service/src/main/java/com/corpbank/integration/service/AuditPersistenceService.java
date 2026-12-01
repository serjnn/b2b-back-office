package com.corpbank.integration.service;

import com.corpbank.integration.domain.VerificationAudit;
import com.corpbank.integration.dto.CheckExecutionOutcome;
import com.corpbank.integration.dto.VerificationAuditResponse;
import com.corpbank.integration.repository.VerificationAuditRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/**
 * Isolates short local PostgreSQL transactions on audit.verification_audit from external HTTP/Kafka I/O.
 */
@Service
public class AuditPersistenceService {

    private final VerificationAuditRepository auditRepository;

    public AuditPersistenceService(VerificationAuditRepository auditRepository) {
        this.auditRepository = auditRepository;
    }

    @Transactional
    public void saveVerificationAudits(
            UUID dealId,
            String innHash,
            int verificationCycleId,
            List<CheckExecutionOutcome> outcomes) {
        List<VerificationAudit> entities = outcomes.stream()
                .map(o -> new VerificationAudit(
                        dealId,
                        innHash,
                        verificationCycleId,
                        o.source(),
                        o.status(),
                        o.executionTimeMs(),
                        o.details()
                ))
                .toList();
        auditRepository.saveAll(entities);
    }

    @Transactional(readOnly = true)
    public List<VerificationAuditResponse> getAuditsByDealId(UUID dealId) {
        return auditRepository.findByDealIdOrderByCreatedAtAsc(dealId).stream()
                .map(a -> new VerificationAuditResponse(
                        a.getAuditId(),
                        a.getDealId(),
                        a.getInnHash(),
                        a.getVerificationCycleId(),
                        a.getSourceSystem(),
                        a.getResponseStatus(),
                        a.getExecutionTimeMs(),
                        a.getDetails(),
                        a.getCreatedAt()
                ))
                .toList();
    }
}
