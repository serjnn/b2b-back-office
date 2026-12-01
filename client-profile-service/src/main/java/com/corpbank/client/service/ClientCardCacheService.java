package com.corpbank.client.service;

import com.corpbank.client.config.ClientProfileProperties;
import com.corpbank.client.dto.ClientResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.Optional;

@Service
public class ClientCardCacheService {

    private static final Logger log = LoggerFactory.getLogger(ClientCardCacheService.class);
    private static final String KEY_PREFIX = "client:card:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final ClientProfileProperties properties;

    public ClientCardCacheService(
            StringRedisTemplate redisTemplate,
            ObjectMapper objectMapper,
            ClientProfileProperties properties) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    public Optional<ClientResponse> get(String inn) {
        String key = KEY_PREFIX + inn;
        try {
            String raw = redisTemplate.opsForValue().get(key);
            if (raw == null || raw.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(objectMapper.readValue(raw, ClientResponse.class));
        } catch (JsonProcessingException ex) {
            log.warn("Corrupted Redis cache entry for inn={}, evicting", inn);
            redisTemplate.delete(key);
            return Optional.empty();
        } catch (RuntimeException ex) {
            log.warn("Redis read failed for inn={}, falling back to database", inn, ex);
            return Optional.empty();
        }
    }

    public void put(ClientResponse response) {
        String key = KEY_PREFIX + response.inn();
        try {
            String json = objectMapper.writeValueAsString(response);
            redisTemplate.opsForValue().set(key, json, properties.cacheTtl());
        } catch (JsonProcessingException | RuntimeException ex) {
            log.warn("Failed to cache client card in Redis for inn={}", response.inn(), ex);
        }
    }

    public void evict(String inn) {
        try {
            redisTemplate.delete(KEY_PREFIX + inn);
        } catch (RuntimeException ex) {
            log.warn("Failed to evict Redis cache entry for inn={}", inn, ex);
        }
    }
}
