package com.android.app.exam_app_backend.security;

import java.util.Optional;

/**
 * Abstraction for transient security state (IP rate limiting, JWT access token denylist,
 * and active single-session tracking). Backed by Redis in production and an equivalent
 * in-memory store for isolated H2 tests or local development without Redis.
 */
public interface SecurityStateStore {

    long incrementRateLimit(String key, long windowMs);

    void clearRateLimits();

    void denyToken(String tokenKey, long ttlMs);

    boolean isTokenDenied(String tokenKey);

    Optional<String> getActiveSessionTokenKey(String username);

    void setActiveSessionTokenKey(String username, String tokenKey, long ttlMs);

    void clearActiveSession(String username);
}
