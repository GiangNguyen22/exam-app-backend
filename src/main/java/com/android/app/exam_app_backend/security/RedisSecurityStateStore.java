package com.android.app.exam_app_backend.security;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

/**
 * Redis-backed distributed security state store.
 * Stores only opaque token keys (JTI or SHA-256 hash) with automatic TTL expiration.
 */
@Component
@ConditionalOnProperty(name = "app.security.redis.enabled", havingValue = "true")
public class RedisSecurityStateStore implements SecurityStateStore {

    public static final String RATE_LIMIT_PREFIX = "exam:ratelimit:auth:";
    public static final String DENYLIST_PREFIX = "exam:denylist:jwt:";
    public static final String ACTIVE_SESSION_PREFIX = "exam:session:active:";

    private final StringRedisTemplate redisTemplate;

    public RedisSecurityStateStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    @Override
    public long incrementRateLimit(String key, long windowMs) {
        String redisKey = RATE_LIMIT_PREFIX + key;
        Long count = redisTemplate.opsForValue().increment(redisKey);
        if (count != null && count == 1L) {
            redisTemplate.expire(redisKey, Duration.ofMillis(Math.max(1000L, windowMs)));
        }
        return count != null ? count : 1L;
    }

    @Override
    public void clearRateLimits() {
        Set<String> keys = redisTemplate.keys(RATE_LIMIT_PREFIX + "*");
        if (keys != null && !keys.isEmpty()) {
            redisTemplate.delete(keys);
        }
    }

    @Override
    public void denyToken(String tokenKey, long ttlMs) {
        if (tokenKey == null || tokenKey.trim().isEmpty()) {
            return;
        }
        long effectiveTtl = Math.max(1000L, ttlMs);
        redisTemplate.opsForValue().set(DENYLIST_PREFIX + tokenKey, "1", Duration.ofMillis(effectiveTtl));
    }

    @Override
    public boolean isTokenDenied(String tokenKey) {
        if (tokenKey == null || tokenKey.trim().isEmpty()) {
            return false;
        }
        Boolean exists = redisTemplate.hasKey(DENYLIST_PREFIX + tokenKey);
        return Boolean.TRUE.equals(exists);
    }

    @Override
    public Optional<String> getActiveSessionTokenKey(String username) {
        if (username == null || username.trim().isEmpty()) {
            return Optional.empty();
        }
        String value = redisTemplate.opsForValue().get(ACTIVE_SESSION_PREFIX + username);
        return (value == null || value.trim().isEmpty()) ? Optional.empty() : Optional.of(value);
    }

    @Override
    public void setActiveSessionTokenKey(String username, String tokenKey, long ttlMs) {
        if (username == null || username.trim().isEmpty() || tokenKey == null || tokenKey.trim().isEmpty()) {
            return;
        }
        long effectiveTtl = Math.max(1000L, ttlMs);
        redisTemplate.opsForValue().set(ACTIVE_SESSION_PREFIX + username, tokenKey, Duration.ofMillis(effectiveTtl));
    }

    @Override
    public void clearActiveSession(String username) {
        if (username == null || username.trim().isEmpty()) {
            return;
        }
        redisTemplate.delete(ACTIVE_SESSION_PREFIX + username);
    }
}
