package com.corpbank.client.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

import java.util.UUID;

public record LegalEntityCreateRequest(
        @NotBlank @Pattern(regexp = "^\\d{10}$", message = "Legal Entity INN must be exactly 10 digits")
        String inn,
        @NotBlank @Pattern(regexp = "^\\d{13}$", message = "Legal Entity OGRN must be exactly 13 digits")
        String ogrn,
        @NotBlank @Pattern(regexp = "^\\d{9}$", message = "KPP is mandatory for Legal Entity and must be 9 digits")
        String kpp,
        @NotBlank String fullName,
        @NotBlank String shortName,
        UUID holdingId,
        @NotBlank String okvedMain,
        @NotBlank String segment,
        String riskLevel,
        String managerTabNumber,
        String departmentCode
) implements ClientCreateRequest {
}
