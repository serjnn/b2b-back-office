package com.corpbank.mocks.controller;

import com.corpbank.common.domain.EntityType;
import com.corpbank.common.validation.TaxIdChecksums;
import com.corpbank.mocks.controller.MockExceptionHandler.MockNotFoundException;
import com.corpbank.mocks.dto.MdmOrganizationResponse;
import jakarta.validation.constraints.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@RestController
@RequestMapping("/mock/mdm")
@Validated
public class MdmMockController {

    private static final Logger log = LoggerFactory.getLogger(MdmMockController.class);

    @GetMapping("/organizations/{inn}")
    public MdmOrganizationResponse getOrganization(
            @PathVariable
            @Pattern(regexp = "^(\\d{10}|\\d{12})$", message = "INN must be 10 or 12 digits")
            String inn) {
        log.info("MDM lookup requested for inn={}", inn);
        if (inn.endsWith("0000")) {
            throw new MockNotFoundException("Organization not found in MDM");
        }
        if (inn.length() == 10) {
            String suffix = inn.substring(6);
            String ogrn = TaxIdChecksums.computeOgrn13("102" + inn.substring(0, 9));
            return new MdmOrganizationResponse(
                    inn,
                    EntityType.LEGAL_ENTITY,
                    ogrn,
                    inn.substring(0, 4) + "01001",
                    "OOO Corporate Partner " + suffix,
                    "CorpPartner-" + suffix,
                    null,
                    null,
                    null,
                    null,
                    "62.01",
                    "CORPORATE",
                    inn.endsWith("999") ? "HIGH" : (inn.endsWith("555") ? "MEDIUM" : "LOW")
            );
        }
        String suffix = inn.substring(8);
        String ogrnip = TaxIdChecksums.computeOgrnip15("318" + inn.substring(0, 11));
        return new MdmOrganizationResponse(
                inn,
                EntityType.IE,
                ogrnip,
                null,
                null,
                null,
                "Sokolov",
                "Alexey",
                "Petrovich-" + suffix,
                LocalDate.of(1985, 5, 14),
                "47.91",
                "SME",
                inn.endsWith("999") ? "HIGH" : (inn.endsWith("555") ? "MEDIUM" : "LOW")
        );
    }
}
