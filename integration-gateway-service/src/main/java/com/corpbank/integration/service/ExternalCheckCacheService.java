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

    public Optional<CheckExecutionOutcome> getCachedExternalCheck(CheckSource source, String innHash) {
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
        // Never cache degraded Resilience4j fallback states so subsequent requests recover automatically.
        if (outcome.status() == CheckStatus.DEGRADED_FALLBACK || outcome.cacheHit()) {
            return;
        }
        String key = cacheKey(source, innHash);
        try {
            String json = objectMapper.writeValueAsString(new CachedOutcome(outcome.status(), outcome.details()));
            redisTemplate.opsForValue().set(key, json, properties.externalCacheTtl());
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
