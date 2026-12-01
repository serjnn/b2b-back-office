package com.corpbank.client.dto;

import com.corpbank.common.validation.TaxIdChecksums.InnLength;
import com.corpbank.common.validation.TaxIdChecksums.OgrnType;
import com.corpbank.common.validation.ValidInn;
import com.corpbank.common.validation.ValidOgrn;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public record IeCreateRequest(
        @NotBlank
        @Pattern(regexp = "^\\d{12}$", message = "IE INN must be exactly 12 digits")
        @ValidInn(length = InnLength.IE_12, message = "IE INN checksum is invalid")
        String inn,
        @NotBlank
        @Pattern(regexp = "^\\d{15}$", message = "IE OGRNIP must be exactly 15 digits")
        @ValidOgrn(type = OgrnType.OGRNIP_15, message = "IE OGRNIP checksum is invalid")
        String ogrn,
        @NotBlank @Size(max = 120) String lastName,
        @NotBlank @Size(max = 120) String firstName,
        @Size(max = 120) String middleName,
        @NotNull @Past LocalDate birthDate,
        @NotBlank @Size(max = 32) String okvedMain,
        @NotBlank @Size(max = 64) String segment,
        @Size(max = 32) String riskLevel,
        @Size(max = 64) String managerTabNumber,
        @Size(max = 64) String departmentCode
) implements ClientCreateRequest {

    public IeCreateRequest {
        inn = trimOrNull(inn);
        ogrn = trimOrNull(ogrn);
        lastName = trimOrNull(lastName);
        firstName = trimOrNull(firstName);
        middleName = trimOrNull(middleName);
        okvedMain = trimOrNull(okvedMain);
        segment = trimOrNull(segment);
        riskLevel = trimOrNull(riskLevel);
        managerTabNumber = trimOrNull(managerTabNumber);
        departmentCode = trimOrNull(departmentCode);
    }

    private static String trimOrNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
