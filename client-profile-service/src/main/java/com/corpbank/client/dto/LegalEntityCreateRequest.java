package com.corpbank.client.dto;

import com.corpbank.common.validation.TaxIdChecksums.InnLength;
import com.corpbank.common.validation.TaxIdChecksums.OgrnType;
import com.corpbank.common.validation.ValidInn;
import com.corpbank.common.validation.ValidOgrn;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record LegalEntityCreateRequest(
        @NotBlank
        @Pattern(regexp = "^\\d{10}$", message = "Legal Entity INN must be exactly 10 digits")
        @ValidInn(length = InnLength.LEGAL_ENTITY_10, message = "Legal Entity INN checksum is invalid")
        String inn,
        @NotBlank
        @Pattern(regexp = "^\\d{13}$", message = "Legal Entity OGRN must be exactly 13 digits")
        @ValidOgrn(type = OgrnType.OGRN_13, message = "Legal Entity OGRN checksum is invalid")
        String ogrn,
        @NotBlank @Pattern(regexp = "^\\d{9}$", message = "KPP is mandatory for Legal Entity and must be 9 digits")
        String kpp,
        @NotBlank @Size(max = 500) String fullName,
        @NotBlank @Size(max = 255) String shortName,
        UUID holdingId,
        @NotBlank @Size(max = 32) String okvedMain,
        @NotBlank @Size(max = 64) String segment,
        @Size(max = 32) String riskLevel,
        @Size(max = 64) String managerTabNumber,
        @Size(max = 64) String departmentCode
) implements ClientCreateRequest {

    public LegalEntityCreateRequest {
        inn = trimOrNull(inn);
        ogrn = trimOrNull(ogrn);
        kpp = trimOrNull(kpp);
        fullName = trimOrNull(fullName);
        shortName = trimOrNull(shortName);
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
