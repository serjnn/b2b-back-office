package com.corpbank.client.domain;

import com.corpbank.common.domain.EntityType;
import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "individual_entrepreneurs", schema = "client_profile")
@DiscriminatorValue("IE")
@PrimaryKeyJoinColumn(name = "client_id")
public class IndividualEntrepreneur extends Client {

    @Column(name = "last_name", nullable = false, length = 120)
    private String lastName;

    @Column(name = "first_name", nullable = false, length = 120)
    private String firstName;

    @Column(name = "middle_name", length = 120)
    private String middleName;

    @Column(name = "birth_date", nullable = false)
    private LocalDate birthDate;

    protected IndividualEntrepreneur() {
    }

    public IndividualEntrepreneur(
            String inn,
            String ogrn,
            String lastName,
            String firstName,
            String middleName,
            LocalDate birthDate,
            String okvedMain,
            String segment,
            String riskLevel,
            Instant mdmSyncedAt) {
        super(EntityType.IE, inn, ogrn, okvedMain, segment, riskLevel, mdmSyncedAt);
        this.lastName = lastName;
        this.firstName = firstName;
        this.middleName = middleName;
        this.birthDate = birthDate;
    }

    @Override
    public EntityType resolveEntityType() {
        return EntityType.IE;
    }

    @Override
    public String resolveDisplayName() {
        if (middleName == null || middleName.isBlank()) {
            return "IP " + lastName + " " + firstName;
        }
        return "IP " + lastName + " " + firstName + " " + middleName;
    }

    public String getLastName() {
        return lastName;
    }

    public void setLastName(String lastName) {
        this.lastName = lastName;
    }

    public String getFirstName() {
        return firstName;
    }

    public void setFirstName(String firstName) {
        this.firstName = firstName;
    }

    public String getMiddleName() {
        return middleName;
    }

    public void setMiddleName(String middleName) {
        this.middleName = middleName;
    }

    public LocalDate getBirthDate() {
        return birthDate;
    }

    public void setBirthDate(LocalDate birthDate) {
        this.birthDate = birthDate;
    }
}
