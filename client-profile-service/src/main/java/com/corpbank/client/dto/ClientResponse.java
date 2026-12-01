package com.corpbank.client.dto;

import com.corpbank.common.domain.EntityType;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record ClientResponse(
        UUID clientId,
        EntityType entityType,
        String inn,
        String ogrn,
        String kpp,
        String fullName,
        String shortName,
        String lastName,
        String firstName,
        String middleName,
        LocalDate birthDate,
        UUID holdingId,
        String holdingName,
        String okvedMain,
        String segment,
        String riskLevel,
        String activeManagerTabNumber,
        String activeDepartmentCode,
        Instant mdmSyncedAt,
        Instant createdAt,
        Long version
) {
}
