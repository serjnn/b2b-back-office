package com.corpbank.common.logging;

import ch.qos.logback.classic.pattern.MessageConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;

/**
 * Logback {@link MessageConverter} that automatically redacts INNs, passport numbers,
 * and beneficiary names before log events leave the JVM.
 */
public class PiiMaskingConverter extends MessageConverter {

    @Override
    public String convert(ILoggingEvent event) {
        return PiiMaskingUtils.maskLogMessage(super.convert(event));
    }
}
