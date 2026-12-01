package com.corpbank.integration.repository;

import com.corpbank.integration.domain.VerificationAudit;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface VerificationAuditRepository extends JpaRepository<VerificationAudit, UUID> {

    List<VerificationAudit> findByDealIdOrderByCreatedAtAsc(UUID dealId);
}
