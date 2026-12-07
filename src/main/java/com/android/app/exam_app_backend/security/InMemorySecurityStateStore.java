package com.android.app.exam_app_backend.security;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * In-memory fallback implementation of SecurityStateStore used in H2 tests
 * or local development when app.security.redis.enabled=false.
 */
@Component
@ConditionalOnProperty(name = "app.security.redis.enabled", havingValue = "false", matchIfMissing = true)
public class InMemorySecurityStateStore implements SecurityStateStore {

    private static class WindowCounter {
        final long expiresAtMs;
        final AtomicLong count;

        WindowCounter(long expiresAtMs) {
            this.expiresAtMs = expiresAtMs;
            this.count = new AtomicLong(1);
        }
    }

    private static class ExpiringValue {
        final String value;
        final long expiresAtMs;

        ExpiringValue(String value, long expiresAtMs) {
            this.value = value;
            this.expiresAtMs = expiresAtMs;
        }
    }

    private final Map<String, WindowCounter> rateLimits = new ConcurrentHashMap<>();
    private final Map<String, Long> deniedTokens = new ConcurrentHashMap<>();
    private final Map<String, ExpiringValue> activeSessions = new ConcurrentHashMap<>();

    @Override
    public synchronized long incrementRateLimit(String key, long windowMs) {
        long now = System.currentTimeMillis();
        if (rateLimits.size() > 1000) {
            rateLimits.entrySet().removeIf(e -> e.getValue().expiresAtMs <= now);
        }

        WindowCounter existing = rateLimits.get(key);
        if (existing == null || existing.expiresAtMs <= now) {
            rateLimits.put(key, new WindowCounter(now + Math.max(1000L, windowMs)));
            return 1L;
        }
        return existing.count.incrementAndGet();
    }

    @Override
    public void clearRateLimits() {
        rateLimits.clear();
    }

    @Override
    public void denyToken(String tokenKey, long ttlMs) {
        if (tokenKey == null || tokenKey.trim().isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (deniedTokens.size() > 2000) {
            deniedTokens.entrySet().removeIf(e -> e.getValue() <= now);
        }
        deniedTokens.put(tokenKey, now + Math.max(1000L, ttlMs));
    }

    @Override
    public boolean isTokenDenied(String tokenKey) {
        if (tokenKey == null || tokenKey.trim().isEmpty()) {
            return false;
        }
        Long expiresAt = deniedTokens.get(tokenKey);
        if (expiresAt == null) {
            return false;
        }
        if (System.currentTimeMillis() > expiresAt) {
            deniedTokens.remove(tokenKey);
            return false;
        }
        return true;
    }

    @Override
    public Optional<String> getActiveSessionTokenKey(String username) {
        if (username == null || username.trim().isEmpty()) {
            return Optional.empty();
        }
        ExpiringValue entry = activeSessions.get(username);
        if (entry == null) {
            return Optional.empty();
        }
        if (System.currentTimeMillis() > entry.expiresAtMs) {
            activeSessions.remove(username);
            return Optional.empty();
        }
        return Optional.of(entry.value);
    }

    @Override
    public void setActiveSessionTokenKey(String username, String tokenKey, long ttlMs) {
        if (username == null || username.trim().isEmpty() || tokenKey == null || tokenKey.trim().isEmpty()) {
            return;
        }
        activeSessions.put(username, new ExpiringValue(tokenKey, System.currentTimeMillis() + Math.max(1000L, ttlMs)));
    }

    @Override
    public void clearActiveSession(String username) {
        if (username == null || username.trim().isEmpty()) {
            return;
        }
        activeSessions.remove(username);
    }
}
