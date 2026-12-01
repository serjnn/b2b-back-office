package com.corpbank.common.validation;

import com.corpbank.common.validation.TaxIdChecksums.InnLength;
import com.corpbank.common.validation.TaxIdChecksums.OgrnType;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class TaxIdAndCurrencyValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    private record SamplePayload(
            @ValidInn(length = InnLength.LEGAL_ENTITY_10) String leInn,
            @ValidInn(length = InnLength.IE_12) String ieInn,
            @ValidOgrn(type = OgrnType.OGRN_13) String ogrn,
            @ValidOgrn(type = OgrnType.OGRNIP_15) String ogrnip,
            @ValidCurrency String currency
    ) {
    }

    @Test
    void shouldValidateRealAndGeneratedRussianTaxIdentifiers() {
        String sberInn = "7707083893";
        String sberOgrn = "1027700132195";
        String validIeInn = "500100732259";
        String generatedOgrnip = TaxIdChecksums.computeOgrnip15("30450010001234");

        assertThat(TaxIdChecksums.isValidInn(sberInn, InnLength.LEGAL_ENTITY_10)).isTrue();
        assertThat(TaxIdChecksums.isValidInn(validIeInn, InnLength.IE_12)).isTrue();
        assertThat(TaxIdChecksums.isValidOgrn(sberOgrn, OgrnType.OGRN_13)).isTrue();
        assertThat(TaxIdChecksums.isValidOgrn(generatedOgrnip, OgrnType.OGRNIP_15)).isTrue();

        assertThat(TaxIdChecksums.isValidInn("0000000000", InnLength.LEGAL_ENTITY_10)).isFalse();
        assertThat(TaxIdChecksums.isValidInn("000000000000", InnLength.IE_12)).isFalse();
        assertThat(TaxIdChecksums.isValidInn("7707083894", InnLength.LEGAL_ENTITY_10)).isFalse();
        assertThat(TaxIdChecksums.isValidInn("500100732258", InnLength.IE_12)).isFalse();
        assertThat(TaxIdChecksums.isValidOgrn("1027700132196", OgrnType.OGRN_13)).isFalse();
        assertThat(TaxIdChecksums.isValidOgrn("0000000000000", OgrnType.OGRN_13)).isFalse();

        String generatedInn10 = TaxIdChecksums.computeInn10("771000011");
        String generatedInn12 = TaxIdChecksums.computeInn12("5001000555");
        String generatedOgrn13 = TaxIdChecksums.computeOgrn13("102771000011");

        assertThat(TaxIdChecksums.isValidInn(generatedInn10, InnLength.LEGAL_ENTITY_10)).isTrue();
        assertThat(TaxIdChecksums.isValidInn(generatedInn12, InnLength.IE_12)).isTrue();
        assertThat(TaxIdChecksums.isValidOgrn(generatedOgrn13, OgrnType.OGRN_13)).isTrue();
    }

    @Test
    void shouldEnforceJakartaBeanValidationForTaxIdsAndCurrencyWhitelist() {
        SamplePayload valid = new SamplePayload(
                "7707083893",
                "500100732259",
                "1027700132195",
                TaxIdChecksums.computeOgrnip15("30450010001234"),
                "RUB"
        );
        assertThat(validator.validate(valid)).isEmpty();

        SamplePayload invalid = new SamplePayload(
                "7707083899",
                "500100732250",
                "1027700132199",
                "304500100012349",
                "XYZ"
        );
        Set<ConstraintViolation<SamplePayload>> violations = validator.validate(invalid);
        assertThat(violations).hasSize(5);
    }
}
