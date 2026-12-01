package com.corpbank.deal.domain;

import com.corpbank.common.domain.DealStatus;
import com.corpbank.common.domain.ProductType;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.proxy.HibernateProxy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "deals", schema = "deals")
public class Deal {

    @Id
    @Column(name = "deal_id", nullable = false, updatable = false)
    private UUID dealId;

    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    @Column(name = "inn_hash", nullable = false, updatable = false, length = 64)
    private String innHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "product_type", nullable = false, updatable = false, length = 32)
    private ProductType productType;

    @Column(name = "requested_amount", nullable = false, precision = 19, scale = 2)
    private BigDecimal requestedAmount;

    @Column(name = "approved_amount", precision = 19, scale = 2)
    private BigDecimal approvedAmount;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "term_months", nullable = false)
    private int termMonths;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private DealStatus status;

    @Column(name = "verification_cycle_id", nullable = false)
    private int verificationCycleId;

    @Column(name = "rejection_reason", length = 1000)
    private String rejectionReason;

    @Column(name = "manager_tab_number", nullable = false, length = 64)
    private String managerTabNumber;

    @Column(name = "analyst_tab_number", length = 64)
    private String analystTabNumber;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @OneToMany(mappedBy = "deal", fetch = FetchType.LAZY, cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("changedAt ASC")
    private List<DealStatusHistory> statusHistory = new ArrayList<>();

    protected Deal() {
    }

    public Deal(
            UUID clientId,
            String innHash,
            ProductType productType,
            BigDecimal requestedAmount,
            String currency,
            int termMonths,
            String managerTabNumber) {
        Instant now = Instant.now();
        this.dealId = UUID.randomUUID();
        this.clientId = clientId;
        this.innHash = innHash;
        this.productType = productType;
        this.requestedAmount = requestedAmount;
        this.currency = currency;
        this.termMonths = termMonths;
        this.status = DealStatus.DOCS_PENDING;
        this.verificationCycleId = 1;
        this.managerTabNumber = managerTabNumber;
        this.createdAt = now;
        this.updatedAt = now;
        this.statusHistory.add(new DealStatusHistory(
                this, DealStatus.NEW, DealStatus.DOCS_PENDING, managerTabNumber, "Deal created"));
    }

    public void applyTransition(
            DealStatus targetStatus,
            String changedBy,
            String comment,
            BigDecimal approvedAmount,
            String rejectionReason,
            String analystTabNumber) {
        this.status = targetStatus;
        this.updatedAt = Instant.now();
        if (approvedAmount != null) {
            this.approvedAmount = approvedAmount;
        }
        if (rejectionReason != null) {
            this.rejectionReason = rejectionReason;
        }
        if (analystTabNumber != null && !analystTabNumber.isBlank()) {
            this.analystTabNumber = analystTabNumber;
        }
        DealStatus previous = this.statusHistory.isEmpty()
                ? null
                : this.statusHistory.get(this.statusHistory.size() - 1).getToStatus();
        this.statusHistory.add(new DealStatusHistory(this, previous, targetStatus, changedBy, comment));
    }

    public void rollbackToDocsPending(int newCycleId, String reason) {
        DealStatus previous = this.status;
        this.status = DealStatus.DOCS_PENDING;
        this.verificationCycleId = Math.max(this.verificationCycleId + 1, newCycleId);
        this.updatedAt = Instant.now();
        this.statusHistory.add(new DealStatusHistory(
                this, previous, DealStatus.DOCS_PENDING, "SYSTEM_SAGA", reason));
    }

    public void syncVerificationCycleId(int newCycleId) {
        this.verificationCycleId = Math.max(this.verificationCycleId, newCycleId);
        this.updatedAt = Instant.now();
    }

    public UUID getDealId() {
        return dealId;
    }

    public UUID getClientId() {
        return clientId;
    }

    public String getInnHash() {
        return innHash;
    }

    public ProductType getProductType() {
        return productType;
    }

    public BigDecimal getRequestedAmount() {
        return requestedAmount;
    }

    public BigDecimal getApprovedAmount() {
        return approvedAmount;
    }

    public void setApprovedAmount(BigDecimal approvedAmount) {
        this.approvedAmount = approvedAmount;
    }

    public String getCurrency() {
        return currency;
    }

    public int getTermMonths() {
        return termMonths;
    }

    public DealStatus getStatus() {
        return status;
    }

    public int getVerificationCycleId() {
        return verificationCycleId;
    }

    public String getRejectionReason() {
        return rejectionReason;
    }

    public String getManagerTabNumber() {
        return managerTabNumber;
    }

    public String getAnalystTabNumber() {
        return analystTabNumber;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Long getVersion() {
        return version;
    }

    public List<DealStatusHistory> getStatusHistory() {
        return statusHistory;
    }

    @Override
    public final boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null) {
            return false;
        }
        Class<?> oEffectiveClass = o instanceof HibernateProxy proxy
                ? proxy.getHibernateLazyInitializer().getPersistentClass() : o.getClass();
        Class<?> thisEffectiveClass = this instanceof HibernateProxy proxy
                ? proxy.getHibernateLazyInitializer().getPersistentClass() : this.getClass();
        if (thisEffectiveClass != oEffectiveClass) {
            return false;
        }
        Deal other = (Deal) o;
        return getDealId() != null && Objects.equals(getDealId(), other.getDealId());
    }

    @Override
    public final int hashCode() {
        return this instanceof HibernateProxy proxy
                ? proxy.getHibernateLazyInitializer().getPersistentClass().hashCode()
                : getClass().hashCode();
    }
}
