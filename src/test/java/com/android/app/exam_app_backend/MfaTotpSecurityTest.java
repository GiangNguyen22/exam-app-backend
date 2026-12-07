package com.android.app.exam_app_backend;

import com.android.app.exam_app_backend.entity.Subject;
import com.android.app.exam_app_backend.entity.User;
import com.android.app.exam_app_backend.repository.SubjectRepository;
import com.android.app.exam_app_backend.repository.UserRepository;
import com.android.app.exam_app_backend.service.TotpService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class MfaTotpSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private SubjectRepository subjectRepository;

    @Autowired
    private TotpService totpService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void resetApproverMfa() {
        userRepository.findByUsername("approver1").ifPresent(user -> {
            user.setMfaEnabled(false);
            user.setMfaSecret(null);
            user.setFailedLoginAttempts(0);
            user.setLockedUntil(null);
            userRepository.save(user);
        });
    }

    @Test
    @DisplayName("B6: MFA setup is restricted to ADMIN and APPROVER; STUDENT and TEACHER receive 403")
    void mfaSetupRestrictedToAdminAndApprover() throws Exception {
        String studentToken = loginAndExtractField("student1", "student123", "\"accessToken\":\"");
        String teacherToken = loginAndExtractField("teacher1", "teacher123", "\"accessToken\":\"");

        mockMvc.perform(post("/api/auth/mfa/setup")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/auth/mfa/setup")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("B6: Approver TOTP 2FA setup (encrypted secret), login challenge, anti-replay, and OTP-protected approval")
    void approverFullMfaLifecycleAndApprovalEnforcement() throws Exception {
        String approverToken = loginAndExtractField("approver1", "approver123", "\"accessToken\":\"");

        // 1. Setup MFA -> returns Base32 secret & otpauth URI; DB stores AES-GCM encrypted secret
        MvcResult setupRes = mockMvc.perform(post("/api/auth/mfa/setup")
                        .header("Authorization", "Bearer " + approverToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.secret", notNullValue()))
                .andExpect(jsonPath("$.data.otpAuthUri", notNullValue()))
                .andExpect(jsonPath("$.data.mfaEnabled", is(false)))
                .andReturn();

        String secret = extractJsonString(setupRes.getResponse().getContentAsString(), "\"secret\":\"");
        assertNotNull(secret);
        assertTrue(secret.length() >= 16);

        User approver = userRepository.findByUsername("approver1").orElseThrow();
        String rawDbSecret = jdbcTemplate.queryForObject(
                "SELECT mfa_secret FROM users WHERE id = ?", String.class, approver.getId());
        assertNotNull(rawDbSecret);
        assertTrue(rawDbSecret.startsWith("ENC:"), "MFA secret must be AES-256-GCM encrypted at rest");
        assertFalse(rawDbSecret.contains(secret));

        // 2. Wrong OTP fails confirm (401)
        mockMvc.perform(post("/api/auth/mfa/confirm")
                        .header("Authorization", "Bearer " + approverToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"000000\"}"))
                .andExpect(status().isUnauthorized());

        // 3. Valid TOTP confirms & enables MFA (use step - 1 so current step stays free for login test)
        long currentStep = System.currentTimeMillis() / 1000L / 30L;
        String confirmCode = totpService.generateCodeForStep(secret, currentStep - 1);
        mockMvc.perform(post("/api/auth/mfa/confirm")
                        .header("Authorization", "Bearer " + approverToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + confirmCode + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.mfaEnabled", is(true)));

        // 4. Subsequent login returns mfaRequired=true, mfaChallengeToken, and NO accessToken
        MvcResult loginChallengeRes = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"approver1\",\"password\":\"approver123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.mfaRequired", is(true)))
                .andExpect(jsonPath("$.data.mfaChallengeToken", notNullValue()))
                .andExpect(jsonPath("$.data.accessToken", nullValue()))
                .andReturn();

        String challengeToken = extractJsonString(loginChallengeRes.getResponse().getContentAsString(), "\"mfaChallengeToken\":\"");

        // Challenge token cannot be used as Bearer Access Token -> 401
        mockMvc.perform(get("/api/users/me")
                        .header("Authorization", "Bearer " + challengeToken))
                .andExpect(status().isUnauthorized());

        // 5. Verify login with valid OTP (currentStep) -> issues real accessToken + refreshToken
        String loginOtp = totpService.generateCodeForStep(secret, currentStep);
        MvcResult verifiedRes = mockMvc.perform(post("/api/auth/mfa/verify-login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mfaChallengeToken\":\"" + challengeToken + "\",\"code\":\"" + loginOtp + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken", notNullValue()))
                .andExpect(jsonPath("$.data.refreshToken", notNullValue()))
                .andReturn();

        String mfaAccessToken = extractJsonString(verifiedRes.getResponse().getContentAsString(), "\"accessToken\":\"");

        // Replaying the exact same OTP in the same time-step must fail (anti-replay) -> 401
        mockMvc.perform(post("/api/auth/mfa/verify-login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mfaChallengeToken\":\"" + challengeToken + "\",\"code\":\"" + loginOtp + "\"}"))
                .andExpect(status().isUnauthorized());

        // 6. Approving an exam requires valid OTP when Approver has MFA enabled
        String teacherToken = loginAndExtractField("teacher1", "teacher123", "\"accessToken\":\"");
        Long examId = createSubmittedExam(teacherToken);

        // Missing OTP -> 401 Unauthorized
        mockMvc.perform(post("/api/approvals/exams/" + examId + "/approve")
                        .header("Authorization", "Bearer " + mfaAccessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"Missing OTP approval\"}"))
                .andExpect(status().isUnauthorized());

        // Valid OTP (currentStep + 1) -> 200 OK
        String approvalOtp = totpService.generateCodeForStep(secret, currentStep + 1);
        mockMvc.perform(post("/api/approvals/exams/" + examId + "/approve")
                        .header("Authorization", "Bearer " + mfaAccessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"Approved with TOTP 2FA\",\"otpCode\":\"" + approvalOtp + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.decision", is("APPROVED")));
    }

    private Long createSubmittedExam(String teacherToken) throws Exception {
        Subject subject = subjectRepository.findAll().stream().findFirst().orElseGet(() -> {
            Subject s = new Subject();
            s.setName("MFA Test Subject");
            s.setDescription("Subject for MFA approval test");
            return subjectRepository.save(s);
        });

        MvcResult examRes = mockMvc.perform(post("/api/exams")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"MFA Approval Exam\",\"durationMinutes\":30,\"scorePerQuestion\":2}"))
                .andExpect(status().isOk())
                .andReturn();
        Long examId = extractFieldId(examRes.getResponse().getContentAsString(), "\"id\":");

        String questionPayload = "{\n" +
                "  \"subjectId\": " + subject.getId() + ",\n" +
                "  \"content\": \"MFA test question?\",\n" +
                "  \"type\": \"SINGLE\",\n" +
                "  \"difficulty\": \"EASY\",\n" +
                "  \"orderIndex\": 1,\n" +
                "  \"score\": 2.0,\n" +
                "  \"answers\": [\n" +
                "    {\"content\": \"A\", \"correct\": true},\n" +
                "    {\"content\": \"B\", \"correct\": false}\n" +
                "  ]\n" +
                "}";
        mockMvc.perform(post("/api/exams/" + examId + "/questions")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(questionPayload))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/exams/" + examId + "/submit-review")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk());
        return examId;
    }

    private String loginAndExtractField(String username, String password, String marker) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return extractJsonString(result.getResponse().getContentAsString(), marker);
    }

    private String extractJsonString(String json, String marker) {
        int start = json.indexOf(marker);
        int from = start + marker.length();
        int to = json.indexOf("\"", from);
        return json.substring(from, to);
    }

    private Long extractFieldId(String response, String marker) {
        int start = response.indexOf(marker);
        int from = start + marker.length();
        int to = response.indexOf(",", from);
        if (to < 0) {
            to = response.indexOf("}", from);
        }
        return Long.parseLong(response.substring(from, to).trim());
    }
}
