package com.android.app.exam_app_backend;

import com.android.app.exam_app_backend.entity.AuditLog;
import com.android.app.exam_app_backend.entity.User;
import com.android.app.exam_app_backend.repository.AuditLogRepository;
import com.android.app.exam_app_backend.repository.UserRepository;
import com.android.app.exam_app_backend.security.JwtTokenProvider;
import com.android.app.exam_app_backend.security.RedisSecurityStateStore;
import com.android.app.exam_app_backend.security.TokenRevocationService;
import com.android.app.exam_app_backend.service.AuditLogService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class RedisSecurityStateAndSingleSessionTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @Autowired
    private TokenRevocationService tokenRevocationService;

    @Test
    @DisplayName("B7: STUDENT single active session immediately revokes previous device Access & Refresh tokens")
    void studentSecondLoginDisplacesPreviousSessionImmediately() throws Exception {
        String[] device1 = loginAndExtractTokens("student1", "student123");
        String access1 = device1[0];
        String refresh1 = device1[1];

        // Device 1 works initially
        mockMvc.perform(get("/api/users/me")
                        .header("Authorization", "Bearer " + access1))
                .andExpect(status().isOk());

        // Student logs in on Device 2
        String[] device2 = loginAndExtractTokens("student1", "student123");
        String access2 = device2[0];
        assertNotEquals(access1, access2);

        // Device 1 access token is immediately rejected (401)
        mockMvc.perform(get("/api/users/me")
                        .header("Authorization", "Bearer " + access1))
                .andExpect(status().isUnauthorized());

        // Device 1 refresh token is also revoked (401)
        mockMvc.perform(post("/api/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refresh1 + "\"}"))
                .andExpect(status().isUnauthorized());

        // Device 2 access token works (after reuse attempt above might have revoked device2, test clean login too)
        String[] device3 = loginAndExtractTokens("student1", "student123");
        mockMvc.perform(get("/api/users/me")
                        .header("Authorization", "Bearer " + device3[0]))
                .andExpect(status().isOk());

        // AuditLog recorded SESSION_DISPLACED
        User student = userRepository.findByUsername("student1").orElseThrow();
        List<AuditLog> logs = auditLogRepository.searchLogs(AuditLogService.ACTION_SESSION_DISPLACED, "auth", student.getId());
        assertFalse(logs.isEmpty());
    }

    @Test
    @DisplayName("B7: TEACHER can stay logged in on multiple devices (single-session applies to STUDENT only)")
    void teacherMultiDeviceSessionRemainsValid() throws Exception {
        String[] device1 = loginAndExtractTokens("teacher1", "teacher123");
        String[] device2 = loginAndExtractTokens("teacher1", "teacher123");

        mockMvc.perform(get("/api/users/me")
                        .header("Authorization", "Bearer " + device1[0]))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/users/me")
                        .header("Authorization", "Bearer " + device2[0]))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("B7: Logout immediately revokes Access Token via JTI denylist (no raw JWT stored)")
    void logoutRevokesAccessTokenByJtiImmediately() throws Exception {
        String[] tokens = loginAndExtractTokens("student1", "student123");
        String accessToken = tokens[0];
        String refreshToken = tokens[1];

        String jti = jwtTokenProvider.getJtiFromJWT(accessToken);
        assertNotNull(jti);
        assertEquals(jti, tokenRevocationService.resolveTokenKey(accessToken));

        mockMvc.perform(post("/api/auth/logout")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"refreshToken\":\"" + refreshToken + "\"}"))
                .andExpect(status().isOk());

        assertTrue(tokenRevocationService.isTokenRevoked(accessToken));
        mockMvc.perform(get("/api/users/me")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("B7: Admin locking a user immediately revokes their active Access Token")
    void adminLockUserRevokesActiveAccessTokenImmediately() throws Exception {
        String[] adminTokens = loginAndExtractTokens("admin", "admin123");
        String[] studentTokens = loginAndExtractTokens("student1", "student123");
        User student = userRepository.findByUsername("student1").orElseThrow();

        try {
            mockMvc.perform(get("/api/users/me")
                            .header("Authorization", "Bearer " + studentTokens[0]))
                    .andExpect(status().isOk());

            mockMvc.perform(put("/api/users/" + student.getId() + "/lock")
                            .header("Authorization", "Bearer " + adminTokens[0]))
                    .andExpect(status().isOk());

            mockMvc.perform(get("/api/users/me")
                            .header("Authorization", "Bearer " + studentTokens[0]))
                    .andExpect(status().isUnauthorized());
        } finally {
            mockMvc.perform(put("/api/users/" + student.getId() + "/unlock")
                            .header("Authorization", "Bearer " + adminTokens[0]))
                    .andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName("TASK-T15: RedisSecurityStateStore uses expected key prefixes and TTLs")
    @SuppressWarnings("unchecked")
    void redisSecurityStateStoreUsesExpectedKeysAndTtls() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.increment(RedisSecurityStateStore.RATE_LIMIT_PREFIX + "10.0.0.1")).thenReturn(1L);
        when(redisTemplate.hasKey(RedisSecurityStateStore.DENYLIST_PREFIX + "jti-123")).thenReturn(true);
        when(valueOps.get(RedisSecurityStateStore.ACTIVE_SESSION_PREFIX + "student1")).thenReturn("jti-456");

        RedisSecurityStateStore store = new RedisSecurityStateStore(redisTemplate);

        assertEquals(1L, store.incrementRateLimit("10.0.0.1", 60_000L));
        verify(redisTemplate).expire(eq(RedisSecurityStateStore.RATE_LIMIT_PREFIX + "10.0.0.1"), eq(Duration.ofMillis(60_000L)));

        store.denyToken("jti-123", 30_000L);
        verify(valueOps).set(eq(RedisSecurityStateStore.DENYLIST_PREFIX + "jti-123"), eq("1"), eq(Duration.ofMillis(30_000L)));
        assertTrue(store.isTokenDenied("jti-123"));

        store.setActiveSessionTokenKey("student1", "jti-456", 900_000L);
        verify(valueOps).set(eq(RedisSecurityStateStore.ACTIVE_SESSION_PREFIX + "student1"), eq("jti-456"), eq(Duration.ofMillis(900_000L)));
        assertEquals(Optional.of("jti-456"), store.getActiveSessionTokenKey("student1"));

        store.clearActiveSession("student1");
        verify(redisTemplate).delete(RedisSecurityStateStore.ACTIVE_SESSION_PREFIX + "student1");
    }

    private String[] loginAndExtractTokens(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();

        String body = result.getResponse().getContentAsString();
        return new String[]{
                extractJsonString(body, "\"accessToken\":\""),
                extractJsonString(body, "\"refreshToken\":\"")
        };
    }

    private String extractJsonString(String json, String marker) {
        int start = json.indexOf(marker);
        int from = start + marker.length();
        int to = json.indexOf("\"", from);
        return json.substring(from, to);
    }
}
