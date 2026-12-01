package com.corpbank.client.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;

import java.time.LocalDate;

public record IeCreateRequest(
        @NotBlank @Pattern(regexp = "^\\d{12}$", message = "IE INN must be exactly 12 digits")
        String inn,
        @NotBlank @Pattern(regexp = "^\\d{15}$", message = "IE OGRNIP must be exactly 15 digits")
        String ogrn,
        @NotBlank String lastName,
        @NotBlank String firstName,
        String middleName,
        @NotNull @Past LocalDate birthDate,
        @NotBlank String okvedMain,
        @NotBlank String segment,
        String riskLevel,
        String managerTabNumber,
        String departmentCode
) implements ClientCreateRequest {
}
