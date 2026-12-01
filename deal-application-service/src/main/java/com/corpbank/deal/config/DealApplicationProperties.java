package com.corpbank.deal.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "corp.deals")
public record DealApplicationProperties(
        String clientProfileBaseUrl,
        String hmacPepper,
        int outboxBatchSize,
        long outboxSendTimeoutMs,
        int outboxMaxConsecutiveFailures
) {
    public DealApplicationProperties {
        if (outboxBatchSize <= 0) {
            outboxBatchSize = 50;
        }
        if (outboxSendTimeoutMs <= 0) {
            outboxSendTimeoutMs = 3000L;
        }
        if (outboxMaxConsecutiveFailures <= 0) {
            outboxMaxConsecutiveFailures = 5;
        }
    }
}
