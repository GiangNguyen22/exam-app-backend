package com.android.app.exam_app_backend.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Date;
import java.util.Optional;

@Service
public class TokenRevocationService {

    private static final Logger log = LoggerFactory.getLogger(TokenRevocationService.class);

    private final SecurityStateStore securityStateStore;
    private final JwtTokenProvider jwtTokenProvider;

    public TokenRevocationService(SecurityStateStore securityStateStore, JwtTokenProvider jwtTokenProvider) {
        this.securityStateStore = securityStateStore;
        this.jwtTokenProvider = jwtTokenProvider;
    }

    public void revokeToken(String token, Date expirationDate) {
        if (token == null || token.trim().isEmpty()) {
            return;
        }
        String tokenKey = resolveTokenKey(token);
        long ttlMs = expirationDate != null
                ? Math.max(1000L, expirationDate.getTime() - System.currentTimeMillis())
                : jwtTokenProvider.getJwtExpirationInMs();
        securityStateStore.denyToken(tokenKey, ttlMs);
        log.info("Access token revoked key={} ttlMs={}", tokenKey, ttlMs);
    }

    public boolean isTokenRevoked(String token) {
        if (token == null || token.trim().isEmpty()) {
            return false;
        }
        return securityStateStore.isTokenDenied(resolveTokenKey(token));
    }

    public boolean registerActiveSession(String username, String newAccessToken, long ttlMs) {
        return registerActiveSession(username, newAccessToken, ttlMs, true);
    }

    /**
     * Registers the active access token for a user. When {@code enforceSingleSession} is true
     * and a previous active token exists, immediately denies the old token so only one active
     * session can remain valid.
     *
     * @return true if a previous active session was displaced and revoked
     */
    public boolean registerActiveSession(String username,
                                         String newAccessToken,
                                         long ttlMs,
                                         boolean enforceSingleSession) {
        if (username == null || username.trim().isEmpty() || newAccessToken == null || newAccessToken.trim().isEmpty()) {
            return false;
        }
        String newTokenKey = resolveTokenKey(newAccessToken);
        boolean displaced = false;
        if (enforceSingleSession) {
            Optional<String> previousKeyOpt = securityStateStore.getActiveSessionTokenKey(username);
            if (previousKeyOpt.isPresent() && !previousKeyOpt.get().equals(newTokenKey)) {
                securityStateStore.denyToken(previousKeyOpt.get(), Math.max(1000L, ttlMs));
                displaced = true;
                log.info("Displaced previous active session for username={}", username);
            }
        }
        securityStateStore.setActiveSessionTokenKey(username, newTokenKey, Math.max(1000L, ttlMs));
        return displaced;
    }

    /**
     * Revokes the current active access token (if any) for the given user immediately.
     */
    public void revokeActiveSession(String username) {
        if (username == null || username.trim().isEmpty()) {
            return;
        }
        securityStateStore.getActiveSessionTokenKey(username)
                .ifPresent(tokenKey -> securityStateStore.denyToken(tokenKey, jwtTokenProvider.getJwtExpirationInMs()));
        securityStateStore.clearActiveSession(username);
        log.info("Active access session revoked for username={}", username);
    }

    public String resolveTokenKey(String jwt) {
        try {
            String jti = jwtTokenProvider.getJtiFromJWT(jwt);
            if (jti != null && !jti.trim().isEmpty()) {
                return jti.trim();
            }
        } catch (Exception ignored) {
            // Fallback to SHA-256 hash when token has no jti or cannot be parsed cleanly
        }
        return sha256Hex(jwt);
    }

    private String sha256Hex(String raw) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                String h = Integer.toHexString(0xff & b);
                if (h.length() == 1) {
                    hex.append('0');
                }
                hex.append(h);
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}
