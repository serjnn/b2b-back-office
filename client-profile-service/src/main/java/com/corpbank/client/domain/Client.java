package com.corpbank.client.domain;

import com.corpbank.common.domain.EntityType;
import com.corpbank.common.logging.PiiMaskingUtils;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorColumn;
import jakarta.persistence.DiscriminatorType;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.InheritanceType;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.proxy.HibernateProxy;

import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Entity
@Table(name = "clients", schema = "client_profile")
@Inheritance(strategy = InheritanceType.JOINED)
@DiscriminatorColumn(name = "entity_type", discriminatorType = DiscriminatorType.STRING)
public abstract class Client {

    @Id
    @Column(name = "client_id", nullable = false, updatable = false)
    private UUID clientId;

    @Enumerated(EnumType.STRING)
    @Column(name = "entity_type", insertable = false, updatable = false, length = 32)
    private EntityType entityType;

    @Column(name = "inn", nullable = false, unique = true, length = 12)
    private String inn;

    @Column(name = "ogrn", nullable = false, length = 15)
    private String ogrn;

    @Column(name = "okved_main", nullable = false, length = 32)
    private String okvedMain;

    @Column(name = "segment", nullable = false, length = 64)
    private String segment;

    @Column(name = "risk_level", nullable = false, length = 32)
    private String riskLevel;

    @Column(name = "mdm_synced_at")
    private Instant mdmSyncedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @OneToMany(mappedBy = "client", fetch = FetchType.LAZY, cascade = CascadeType.ALL, orphanRemoval = true)
    private Set<ManagerAssignment> managerAssignments = new LinkedHashSet<>();

    protected Client() {
    }

    protected Client(
            EntityType entityType,
            String inn,
            String ogrn,
            String okvedMain,
            String segment,
            String riskLevel,
            Instant mdmSyncedAt) {
        this.clientId = UUID.randomUUID();
        this.entityType = entityType;
        this.inn = inn;
        this.ogrn = ogrn;
        this.okvedMain = okvedMain;
        this.segment = segment;
        this.riskLevel = riskLevel;
        this.mdmSyncedAt = mdmSyncedAt;
        this.createdAt = Instant.now();
    }

    public abstract EntityType resolveEntityType();

    public abstract String resolveDisplayName();

    /**
     * Used when creating a new {@link Client} before any persisted assignments exist.
     * For existing clients, {@code ManagerAssignmentRepository.deactivateActiveByClientId} must flush
     * deactivation before inserting a new active row to satisfy {@code uq_active_manager_per_client}.
     */
    public void assignActiveManager(String managerTabNumber, String departmentCode) {
        for (ManagerAssignment existing : managerAssignments) {
            if (existing.isActive()) {
                existing.deactivate();
            }
        }
        managerAssignments.add(new ManagerAssignment(this, managerTabNumber, departmentCode));
    }

    public Optional<ManagerAssignment> findActiveManagerAssignment() {
        return managerAssignments.stream()
                .filter(ManagerAssignment::isActive)
                .findFirst();
    }

    public UUID getClientId() {
        return clientId;
    }

    public EntityType getEntityType() {
        return entityType != null ? entityType : resolveEntityType();
    }

    public String getInn() {
        return inn;
    }

    public String getOgrn() {
        return ogrn;
    }

    public void setOgrn(String ogrn) {
        this.ogrn = ogrn;
    }

    public String getOkvedMain() {
        return okvedMain;
    }

    public void setOkvedMain(String okvedMain) {
        this.okvedMain = okvedMain;
    }

    public String getSegment() {
        return segment;
    }

    public void setSegment(String segment) {
        this.segment = segment;
    }

    public String getRiskLevel() {
        return riskLevel;
    }

    public void setRiskLevel(String riskLevel) {
        this.riskLevel = riskLevel;
    }

    public Instant getMdmSyncedAt() {
        return mdmSyncedAt;
    }

    public void setMdmSyncedAt(Instant mdmSyncedAt) {
        this.mdmSyncedAt = mdmSyncedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Long getVersion() {
        return version;
    }

    public Set<ManagerAssignment> getManagerAssignments() {
        return managerAssignments;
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
        Client other = (Client) o;
        return getClientId() != null && Objects.equals(getClientId(), other.getClientId());
    }

    @Override
    public final int hashCode() {
        return this instanceof HibernateProxy proxy
                ? proxy.getHibernateLazyInitializer().getPersistentClass().hashCode()
                : getClass().hashCode();
    }

    @Override
    public String toString() {
        return "Client{clientId=" + clientId + ", entityType=" + resolveEntityType()
                + ", inn=" + PiiMaskingUtils.maskInn(inn) + "}";
    }
}
