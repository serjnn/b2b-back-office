package com.corpbank.integration.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "corp.verification")
public record IntegrationProperties(
        String externalMocksBaseUrl,
        String clientProfileBaseUrl,
        String dealApplicationBaseUrl,
        Duration idempotencyTtl,
        Duration externalCacheTtl,
        int executorCorePoolSize,
        int executorMaxPoolSize,
        int executorQueueCapacity
) {
    public IntegrationProperties {
        idempotencyTtl = idempotencyTtl != null ? idempotencyTtl : Duration.ofHours(72);
        externalCacheTtl = externalCacheTtl != null ? externalCacheTtl : Duration.ofHours(24);
        executorCorePoolSize = executorCorePoolSize > 0 ? executorCorePoolSize : 8;
        executorMaxPoolSize = executorMaxPoolSize >= executorCorePoolSize ? executorMaxPoolSize : 16;
        executorQueueCapacity = executorQueueCapacity > 0 ? executorQueueCapacity : 100;
    }
}
