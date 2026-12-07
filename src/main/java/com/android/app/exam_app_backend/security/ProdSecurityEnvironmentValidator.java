package com.android.app.exam_app_backend.security;

import com.android.app.exam_app_backend.common.constants.AppConstants;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import javax.annotation.PostConstruct;
import java.util.Arrays;
import java.util.Locale;

/**
 * Enforces fail-fast startup validation in production profiles so missing,
 * blank, or placeholder secrets never boot into a degraded insecure mode.
 */
@Component
public class ProdSecurityEnvironmentValidator {

    private final Environment environment;
    private final String datasourcePassword;
    private final String jwtSecret;
    private final String examEncryptionKey;
    private final String integrityHmacKey;
    private final boolean seedTestUsers;
    private final boolean redisEnabled;
    private final String redisPassword;

    public ProdSecurityEnvironmentValidator(
            Environment environment,
            @Value("${spring.datasource.password:}") String datasourcePassword,
            @Value("${jwt.secret:}") String jwtSecret,
            @Value("${app.security.encryption.exam-key:}") String examEncryptionKey,
            @Value("${app.security.integrity.hmac-key:}") String integrityHmacKey,
            @Value("${app.security.seed-test-users:false}") boolean seedTestUsers,
            @Value("${app.security.redis.enabled:false}") boolean redisEnabled,
            @Value("${spring.redis.password:}") String redisPassword) {
        this.environment = environment;
        this.datasourcePassword = datasourcePassword;
        this.jwtSecret = jwtSecret;
        this.examEncryptionKey = examEncryptionKey;
        this.integrityHmacKey = integrityHmacKey;
        this.seedTestUsers = seedTestUsers;
        this.redisEnabled = redisEnabled;
        this.redisPassword = redisPassword;
    }

    @PostConstruct
    public void validateProductionSecrets() {
        boolean isProd = Arrays.stream(environment.getActiveProfiles())
                .anyMatch(profile -> AppConstants.PROFILE_PROD.equalsIgnoreCase(profile)
                        || AppConstants.PROFILE_PRODUCTION.equalsIgnoreCase(profile));
        if (!isProd) {
            return;
        }

        requireStrongSecret(datasourcePassword, "SPRING_DATASOURCE_PASSWORD");
        requireStrongSecret(jwtSecret, "JWT_SECRET");
        requireStrongSecret(examEncryptionKey, "EXAM_ENCRYPTION_KEY");
        requireStrongSecret(integrityHmacKey, "INTEGRITY_SECRET_KEY");

        if (redisEnabled) {
            requireStrongSecret(redisPassword, "REDIS_PASSWORD");
        }

        if (seedTestUsers) {
            throw new IllegalStateException("FATAL: SEED_TEST_USERS must be false in production profile.");
        }
    }

    private void requireStrongSecret(String value, String envName) {
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalStateException("FATAL: Required secret " + envName + " is missing in production.");
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        if (normalized.contains("change_me")
                || normalized.contains("placeholder")
                || normalized.contains("0123456789abcdef")
                || normalized.contains("fedcba9876543210")) {
            throw new IllegalStateException("FATAL: " + envName + " still uses a sample/placeholder value in production.");
        }
    }
}
