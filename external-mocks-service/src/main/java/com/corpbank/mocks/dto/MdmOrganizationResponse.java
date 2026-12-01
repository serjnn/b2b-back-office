package com.corpbank.mocks.dto;

import com.corpbank.common.domain.EntityType;

import java.time.LocalDate;

public record MdmOrganizationResponse(
        String inn,
        EntityType entityType,
        String ogrn,
        String kpp,
        String fullName,
        String shortName,
        String lastName,
        String firstName,
        String middleName,
        LocalDate birthDate,
        String okvedMain,
        String segment,
        String riskLevel
) {
}
