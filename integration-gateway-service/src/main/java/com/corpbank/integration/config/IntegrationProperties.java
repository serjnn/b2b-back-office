package com.corpbank.integration.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.time.Duration;

@ConfigurationProperties(prefix = "corp.verification")
public record IntegrationProperties(
        String externalMocksBaseUrl,
        String clientProfileBaseUrl,
        String dealApplicationBaseUrl,
        Duration idempotencyTtl,
        Duration externalCacheTtl,
        Duration fnsCacheTtl,
        BigDecimal highValueCacheBypassThreshold,
        int executorCorePoolSize,
        int executorMaxPoolSize,
        int executorQueueCapacity
) {
    private static final BigDecimal DEFAULT_HIGH_VALUE_THRESHOLD = new BigDecimal("100000000");

    public IntegrationProperties {
        idempotencyTtl = idempotencyTtl != null ? idempotencyTtl : Duration.ofHours(72);
        externalCacheTtl = externalCacheTtl != null ? externalCacheTtl : Duration.ofHours(24);
        fnsCacheTtl = fnsCacheTtl != null ? fnsCacheTtl : Duration.ofMinutes(15);
        highValueCacheBypassThreshold = highValueCacheBypassThreshold != null
                ? highValueCacheBypassThreshold
                : DEFAULT_HIGH_VALUE_THRESHOLD;
        executorCorePoolSize = executorCorePoolSize > 0 ? executorCorePoolSize : 8;
        executorMaxPoolSize = executorMaxPoolSize >= executorCorePoolSize ? executorMaxPoolSize : 16;
        executorQueueCapacity = executorQueueCapacity > 0 ? executorQueueCapacity : 100;
    }
}
