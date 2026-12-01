package com.corpbank.common.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.LoggingEvent;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;

class PiiMaskingUtilsTest {

    @Test
    void shouldMaskInnsPassportsAndBeneficiaryNamesWithoutCorruptingIdsOrOgrn() {
        String raw = "Checking client inn=7707083893, ieInn=\"770708389312\", ogrn=1027700132195, " +
                "kpp=773601001, passport=4510 123456, beneficiary=\"Ivanov Ivan Ivanovich\", " +
                "dealId=550e8400-e29b-41d4-a716-446655440000";

        String masked = PiiMaskingUtils.maskLogMessage(raw);

        assertThat(masked)
                .contains("inn=7707******")
                .contains("ieInn=\"7707********\"")
                .contains("ogrn=1027700132195")
                .contains("kpp=773601001")
                .contains("passport=**** ******")
                .contains("beneficiary=\"***REDACTED***\"")
                .contains("dealId=550e8400-e29b-41d4-a716-446655440000")
                .doesNotContain("7707083893")
                .doesNotContain("4510 123456")
                .doesNotContain("Ivanov Ivan Ivanovich");
    }

    @Test
    void shouldMaskViaLogbackMessageConverter() {
        PiiMaskingConverter converter = new PiiMaskingConverter();
        converter.start();
        Logger logger = (Logger) LoggerFactory.getLogger(PiiMaskingUtilsTest.class);
        LoggingEvent event = new LoggingEvent(
                Logger.FQCN,
                logger,
                Level.INFO,
                "Failed MDM lookup for INN {} passport {}",
                null,
                new Object[]{"7707083999", "4511 987654"}
        );

        String converted = converter.convert(event);

        assertThat(converted)
                .contains("7707******")
                .contains("**** ******")
                .doesNotContain("7707083999")
                .doesNotContain("4511 987654");
    }
}
