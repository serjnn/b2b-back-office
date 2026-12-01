package com.corpbank.client.dto;

import com.corpbank.common.domain.EntityType;
import com.corpbank.common.validation.ValidInn;
import com.corpbank.common.validation.ValidOgrn;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public record MdmOrganizationDto(
        @NotBlank @ValidInn String inn,
        @NotNull EntityType entityType,
        @NotBlank @ValidOgrn String ogrn,
        @Size(max = 9) String kpp,
        @Size(max = 500) String fullName,
        @Size(max = 255) String shortName,
        @Size(max = 120) String lastName,
        @Size(max = 120) String firstName,
        @Size(max = 120) String middleName,
        LocalDate birthDate,
        @NotBlank @Size(max = 32) String okvedMain,
        @NotBlank @Size(max = 64) String segment,
        @NotBlank @Size(max = 32) String riskLevel
) {
}
