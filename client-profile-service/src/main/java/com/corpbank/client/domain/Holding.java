package com.corpbank.client.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.proxy.HibernateProxy;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "holdings", schema = "client_profile")
public class Holding {

    @Id
    @Column(name = "holding_id", nullable = false, updatable = false)
    private UUID holdingId;

    @Column(name = "holding_name", nullable = false, length = 255)
    private String holdingName;

    @Column(name = "head_company_id")
    private UUID headCompanyId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Holding() {
    }

    public Holding(String holdingName, UUID headCompanyId) {
        this.holdingId = UUID.randomUUID();
        this.holdingName = holdingName;
        this.headCompanyId = headCompanyId;
        this.createdAt = Instant.now();
    }

    public UUID getHoldingId() {
        return holdingId;
    }

    public String getHoldingName() {
        return holdingName;
    }

    public void setHoldingName(String holdingName) {
        this.holdingName = holdingName;
    }

    public UUID getHeadCompanyId() {
        return headCompanyId;
    }

    public void setHeadCompanyId(UUID headCompanyId) {
        this.headCompanyId = headCompanyId;
    }

    public Instant getCreatedAt() {
        return createdAt;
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
        Holding other = (Holding) o;
        return getHoldingId() != null && Objects.equals(getHoldingId(), other.getHoldingId());
    }

    @Override
    public final int hashCode() {
        return this instanceof HibernateProxy proxy
                ? proxy.getHibernateLazyInitializer().getPersistentClass().hashCode()
                : getClass().hashCode();
    }
}
