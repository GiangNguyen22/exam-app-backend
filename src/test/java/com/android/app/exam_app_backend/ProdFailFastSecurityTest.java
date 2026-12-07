package com.android.app.exam_app_backend;

import com.android.app.exam_app_backend.security.ProdSecurityEnvironmentValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProdFailFastSecurityTest {

    @Test
    @DisplayName("B5: Production profile fails fast when required secrets or Redis password are missing or placeholders")
    void productionProfileFailsFastOnMissingOrSampleSecrets() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");

        ProdSecurityEnvironmentValidator missingDbPass = new ProdSecurityEnvironmentValidator(
                prodEnv,
                "",
                "real-prod-jwt-secret-key-at-least-32-chars",
                "a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6e7f8a9b0c1d2e3f4a5b6c7d8e9f0a1b2",
                "f1e2d3c4b5a69788796a5b4c3d2e1f00112233445566778899aabbccddeeff00",
                false,
                true,
                "StrongRedisPass#2026!"
        );
        IllegalStateException dbEx = assertThrows(IllegalStateException.class, missingDbPass::validateProductionSecrets);
        assertTrue(dbEx.getMessage().contains("SPRING_DATASOURCE_PASSWORD"));

        ProdSecurityEnvironmentValidator sampleEncryptionKey = new ProdSecurityEnvironmentValidator(
                prodEnv,
                "StrongDbPass#2026!",
                "real-prod-jwt-secret-key-at-least-32-chars",
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                "f1e2d3c4b5a69788796a5b4c3d2e1f00112233445566778899aabbccddeeff00",
                false,
                true,
                "StrongRedisPass#2026!"
        );
        IllegalStateException sampleEx = assertThrows(IllegalStateException.class, sampleEncryptionKey::validateProductionSecrets);
        assertTrue(sampleEx.getMessage().contains("EXAM_ENCRYPTION_KEY"));

        ProdSecurityEnvironmentValidator seedUsersInProd = new ProdSecurityEnvironmentValidator(
                prodEnv,
                "StrongDbPass#2026!",
                "real-prod-jwt-secret-key-at-least-32-chars",
                "a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6e7f8a9b0c1d2e3f4a5b6c7d8e9f0a1b2",
                "f1e2d3c4b5a69788796a5b4c3d2e1f00112233445566778899aabbccddeeff00",
                true,
                true,
                "StrongRedisPass#2026!"
        );
        assertThrows(IllegalStateException.class, seedUsersInProd::validateProductionSecrets);

        ProdSecurityEnvironmentValidator missingRedisPass = new ProdSecurityEnvironmentValidator(
                prodEnv,
                "StrongDbPass#2026!",
                "real-prod-jwt-secret-key-at-least-32-chars",
                "a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6e7f8a9b0c1d2e3f4a5b6c7d8e9f0a1b2",
                "f1e2d3c4b5a69788796a5b4c3d2e1f00112233445566778899aabbccddeeff00",
                false,
                true,
                "<CHANGE_ME_STRONG_REDIS_PASSWORD>"
        );
        IllegalStateException redisEx = assertThrows(IllegalStateException.class, missingRedisPass::validateProductionSecrets);
        assertTrue(redisEx.getMessage().contains("REDIS_PASSWORD"));

        ProdSecurityEnvironmentValidator validProd = new ProdSecurityEnvironmentValidator(
                prodEnv,
                "StrongDbPass#2026!",
                "real-prod-jwt-secret-key-at-least-32-chars",
                "a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6e7f8a9b0c1d2e3f4a5b6c7d8e9f0a1b2",
                "f1e2d3c4b5a69788796a5b4c3d2e1f00112233445566778899aabbccddeeff00",
                false,
                true,
                "StrongRedisPass#2026!"
        );
        assertDoesNotThrow(validProd::validateProductionSecrets);
    }
}
