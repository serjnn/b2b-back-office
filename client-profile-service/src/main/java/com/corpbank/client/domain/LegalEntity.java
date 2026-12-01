package com.corpbank.client.domain;

import com.corpbank.common.domain.EntityType;
import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "legal_entities", schema = "client_profile")
@DiscriminatorValue("LEGAL_ENTITY")
@PrimaryKeyJoinColumn(name = "client_id")
public class LegalEntity extends Client {

    @Column(name = "full_name", nullable = false, length = 500)
    private String fullName;

    @Column(name = "short_name", nullable = false, length = 255)
    private String shortName;

    @Column(name = "kpp", nullable = false, length = 9)
    private String kpp;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "holding_id")
    private Holding holding;

    protected LegalEntity() {
    }

    public LegalEntity(
            String inn,
            String ogrn,
            String kpp,
            String fullName,
            String shortName,
            String okvedMain,
            String segment,
            String riskLevel,
            Holding holding,
            Instant mdmSyncedAt) {
        super(EntityType.LEGAL_ENTITY, inn, ogrn, okvedMain, segment, riskLevel, mdmSyncedAt);
        this.kpp = kpp;
        this.fullName = fullName;
        this.shortName = shortName;
        this.holding = holding;
    }

    @Override
    public EntityType resolveEntityType() {
        return EntityType.LEGAL_ENTITY;
    }

    @Override
    public String resolveDisplayName() {
        return shortName != null && !shortName.isBlank() ? shortName : fullName;
    }

    public String getFullName() {
        return fullName;
    }

    public void setFullName(String fullName) {
        this.fullName = fullName;
    }

    public String getShortName() {
        return shortName;
    }

    public void setShortName(String shortName) {
        this.shortName = shortName;
    }

    public String getKpp() {
        return kpp;
    }

    public void setKpp(String kpp) {
        this.kpp = kpp;
    }

    public Holding getHolding() {
        return holding;
    }

    public void setHolding(Holding holding) {
        this.holding = holding;
    }
}
