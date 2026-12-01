package com.flashledger.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flashledger.exception.MissingIdempotencyKeyException;
import java.time.Duration;
import java.util.function.Supplier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

@Service
public class IdempotencyService {

    private static final String IN_PROGRESS = "__IN_PROGRESS__";
    private static final Duration IN_PROGRESS_TTL = Duration.ofSeconds(30);
    private static final Duration COMPLETED_TTL = Duration.ofHours(24);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public IdempotencyService(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public <T> T executeIdempotent(String idempotencyKey, String scope, Class<T> responseType, Supplier<T> action) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new MissingIdempotencyKeyException("Idempotency-Key header is required");
        }

        String redisKey = "idempotency:" + scope + ":" + idempotencyKey.trim();
        String existing = redisTemplate.opsForValue().get(redisKey);
        if (existing != null) {
            return resolveExisting(existing, responseType);
        }

        Boolean acquired = redisTemplate.opsForValue().setIfAbsent(redisKey, IN_PROGRESS, IN_PROGRESS_TTL);
        if (Boolean.FALSE.equals(acquired)) {
            String raced = redisTemplate.opsForValue().get(redisKey);
            if (raced != null) {
                return resolveExisting(raced, responseType);
            }
            throw new IllegalStateException("Duplicate request in progress for Idempotency-Key");
        }

        try {
            T result = action.get();
            redisTemplate.opsForValue().set(redisKey, serialize(result), COMPLETED_TTL);
            return result;
        } catch (RuntimeException ex) {
            redisTemplate.delete(redisKey);
            throw ex;
        }
    }

    private <T> T resolveExisting(String storedValue, Class<T> responseType) {
        if (IN_PROGRESS.equals(storedValue)) {
            throw new IllegalStateException("Request with this Idempotency-Key is already in progress");
        }
        try {
            return objectMapper.readValue(storedValue, responseType);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to deserialize cached idempotent response", ex);
        }
    }

    private String serialize(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize idempotent response", ex);
        }
    }
}
