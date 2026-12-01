package com.corpbank.client.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties(prefix = "corp.client")
public record ClientProfileProperties(
        String mdmBaseUrl,
        Duration cacheTtl
) {
    public ClientProfileProperties {
        if (cacheTtl == null) {
            cacheTtl = Duration.ofMinutes(20);
        }
    }
}
