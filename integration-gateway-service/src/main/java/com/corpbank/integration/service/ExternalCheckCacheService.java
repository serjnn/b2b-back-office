package com.corpbank.integration.service;

import com.corpbank.common.domain.CheckSource;
import com.corpbank.common.domain.CheckStatus;
import com.corpbank.integration.config.IntegrationProperties;
import com.corpbank.integration.dto.CheckExecutionOutcome;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

@Service
public class ExternalCheckCacheService {

    private static final Logger log = LoggerFactory.getLogger(ExternalCheckCacheService.class);
    private static final String IDEMPOTENCY_PREFIX = "idemp:verify:";
    private static final String CACHE_PREFIX = "ext:cache:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final IntegrationProperties properties;

    public ExternalCheckCacheService(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            IntegrationProperties properties) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    public boolean tryAcquireEventLock(UUID eventId) {
        String key = IDEMPOTENCY_PREFIX + eventId;
        Boolean acquired = redisTemplate.opsForValue().setIfAbsent(key, "LOCKED", properties.idempotencyTtl());
        return Boolean.TRUE.equals(acquired);
    }

    public void releaseEventLock(UUID eventId) {
        try {
            redisTemplate.delete(IDEMPOTENCY_PREFIX + eventId);
        } catch (Exception ex) {
            log.warn("Failed to release idempotency lock for eventId={}: {}", eventId, ex.getMessage());
        }
    }

    /**
     * Anti-Fraud checks depend on deal amount and product type and MUST NEVER be cached by innHash.
     * High-value corporate deals above the configured threshold also bypass entity-level registry caches.
     */
    public boolean isEntityCacheEligible(CheckSource source, BigDecimal requestedAmount) {
        if (source == null || source == CheckSource.ANTIFRAUD) {
            return false;
        }
        if (requestedAmount != null && requestedAmount.compareTo(properties.highValueCacheBypassThreshold()) > 0) {
            return false;
        }
        return true;
    }

    public Optional<CheckExecutionOutcome> getCachedExternalCheck(CheckSource source, String innHash) {
        if (source == CheckSource.ANTIFRAUD) {
            return Optional.empty();
        }
        String key = cacheKey(source, innHash);
        try {
            String raw = redisTemplate.opsForValue().get(key);
            if (raw == null || raw.isBlank()) {
                return Optional.empty();
            }
            CachedOutcome cached = objectMapper.readValue(raw, CachedOutcome.class);
            return Optional.of(new CheckExecutionOutcome(
                    source,
                    cached.status(),
                    0L,
                    cached.details(),
                    true
            ));
        } catch (Exception ex) {
            log.warn("Redis read failed for key={}: {}", key, ex.getMessage());
            return Optional.empty();
        }
    }

    public void putCachedExternalCheck(CheckSource source, String innHash, CheckExecutionOutcome outcome) {
        // Never cache Anti-Fraud (amount/deal-specific) or degraded Resilience4j fallback states.
        if (source == CheckSource.ANTIFRAUD
                || outcome.status() == CheckStatus.DEGRADED_FALLBACK
                || outcome.cacheHit()) {
            return;
        }
        String key = cacheKey(source, innHash);
        Duration ttl = source == CheckSource.FNS ? properties.fnsCacheTtl() : properties.externalCacheTtl();
        try {
            String json = objectMapper.writeValueAsString(new CachedOutcome(outcome.status(), outcome.details()));
            redisTemplate.opsForValue().set(key, json, ttl);
        } catch (JsonProcessingException | RuntimeException ex) {
            log.warn("Redis write failed for key={}: {}", key, ex.getMessage());
        }
    }

    private String cacheKey(CheckSource source, String innHash) {
        return CACHE_PREFIX + source.name() + ":" + innHash;
    }

    private record CachedOutcome(CheckStatus status, String details) {
    }
}
