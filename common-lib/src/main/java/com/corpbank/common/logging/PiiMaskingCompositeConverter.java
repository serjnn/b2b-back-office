package com.corpbank.common.logging;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.pattern.CompositeConverter;

/**
 * Logback composite converter for wrapping arbitrary pattern expressions (including exceptions) with PII masking.
 */
public class PiiMaskingCompositeConverter extends CompositeConverter<ILoggingEvent> {

    @Override
    protected String transform(ILoggingEvent event, String in) {
        return PiiMaskingUtils.maskLogMessage(in);
    }
}
