package com.corpbank.integration.domain;

import com.corpbank.common.domain.CheckSource;
import com.corpbank.common.domain.CheckStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "verification_audit")
public class VerificationAudit {

    @Id
    @Column(name = "audit_id", nullable = false, updatable = false)
    private UUID auditId;

    @Column(name = "deal_id", nullable = false, updatable = false)
    private UUID dealId;

    @Column(name = "inn_hash", nullable = false, updatable = false, length = 64)
    private String innHash;

    @Column(name = "verification_cycle_id", nullable = false, updatable = false)
    private int verificationCycleId;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_system", nullable = false, updatable = false, length = 32)
    private CheckSource sourceSystem;

    @Enumerated(EnumType.STRING)
    @Column(name = "response_status", nullable = false, updatable = false, length = 32)
    private CheckStatus responseStatus;

    @Column(name = "execution_time_ms", nullable = false, updatable = false)
    private long executionTimeMs;

    @Column(name = "details", updatable = false, length = 500)
    private String details;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected VerificationAudit() {
    }

    public VerificationAudit(
            UUID dealId,
            String innHash,
            int verificationCycleId,
            CheckSource sourceSystem,
            CheckStatus responseStatus,
            long executionTimeMs,
            String details) {
        this.auditId = UUID.randomUUID();
        this.dealId = dealId;
        this.innHash = innHash;
        this.verificationCycleId = verificationCycleId;
        this.sourceSystem = sourceSystem;
        this.responseStatus = responseStatus;
        this.executionTimeMs = executionTimeMs;
        this.details = details != null && details.length() > 500 ? details.substring(0, 500) : details;
        this.createdAt = Instant.now();
    }

    public UUID getAuditId() {
        return auditId;
    }

    public UUID getDealId() {
        return dealId;
    }

    public String getInnHash() {
        return innHash;
    }

    public int getVerificationCycleId() {
        return verificationCycleId;
    }

    public CheckSource getSourceSystem() {
        return sourceSystem;
    }

    public CheckStatus getResponseStatus() {
        return responseStatus;
    }

    public long getExecutionTimeMs() {
        return executionTimeMs;
    }

    public String getDetails() {
        return details;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof VerificationAudit other)) {
            return false;
        }
        return auditId != null && Objects.equals(auditId, other.auditId);
    }

    @Override
    public int hashCode() {
        return VerificationAudit.class.hashCode();
    }
}
