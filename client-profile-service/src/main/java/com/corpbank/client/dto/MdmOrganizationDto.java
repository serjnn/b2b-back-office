package com.corpbank.client.dto;

import com.corpbank.common.domain.EntityType;

import java.time.LocalDate;

public record MdmOrganizationDto(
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
