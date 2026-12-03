package com.android.app.exam_app_backend;

import com.android.app.exam_app_backend.entity.AuditLog;
import com.android.app.exam_app_backend.entity.Role;
import com.android.app.exam_app_backend.entity.User;
import com.android.app.exam_app_backend.entity.UserRole;
import com.android.app.exam_app_backend.entity.enums.AuditResult;
import com.android.app.exam_app_backend.repository.AuditLogRepository;
import com.android.app.exam_app_backend.repository.RoleRepository;
import com.android.app.exam_app_backend.repository.UserRepository;
import com.android.app.exam_app_backend.repository.UserRoleRepository;
import com.android.app.exam_app_backend.service.AuditLogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ProctoringEventSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private UserRoleRepository userRoleRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void setUpSecondTeacher() {
        if (userRepository.findByUsername("teacher2").isEmpty()) {
            User teacher2 = new User();
            teacher2.setUsername("teacher2");
            teacher2.setPasswordHash(passwordEncoder.encode("teacher123"));
            teacher2.setFullName("Teacher Two");
            teacher2.setEmail("teacher2@example.com");
            teacher2 = userRepository.save(teacher2);

            Role teacherRole = roleRepository.findByName("TEACHER")
                    .or(() -> roleRepository.findByName("ROLE_TEACHER"))
                    .orElse(null);
            if (teacherRole != null) {
                UserRole userRole = new UserRole();
                userRole.setUser(teacher2);
                userRole.setRole(teacherRole);
                userRoleRepository.save(userRole);
            }
        }
    }

    @Test
    @DisplayName("TASK-S7: Proctoring event with standardized SecurityEventType succeeds and is stored correctly")
    void standardizedProctoringEventsArePersisted() throws Exception {
        String teacherToken = loginAndExtractToken("teacher1", "teacher123");
        String studentToken = loginAndExtractToken("student1", "student123");

        Long examId = createExamAndGetId(teacherToken);

        // 1. Send standardized APP_BACKGROUND
        mockMvc.perform(post("/api/exams/" + examId + "/proctoring-events")
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventType\":\"APP_BACKGROUND\",\"details\":\"App went to background\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.eventType").value("APP_BACKGROUND"))
                .andExpect(jsonPath("$.data.createdAt").exists());

        // 2. Send legacy FOCUS_LOST (should normalize to APP_BACKGROUND)
        mockMvc.perform(post("/api/exams/" + examId + "/proctoring-events")
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventType\":\"FOCUS_LOST\",\"details\":\"Focus lost legacy event\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.eventType").value("APP_BACKGROUND"));

        // 3. Send SCREENSHOT_ATTEMPT
        mockMvc.perform(post("/api/exams/" + examId + "/proctoring-events")
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventType\":\"SCREENSHOT_ATTEMPT\",\"details\":\"Screenshot detected API 34\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.eventType").value("SCREENSHOT_ATTEMPT"));

        // 4. Verify summary returns correct alert label
        mockMvc.perform(get("/api/exams/" + examId + "/proctoring-events/summary")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.students[0].hasAlert").value(true));
    }

    @Test
    @DisplayName("Phase 5 Security: STUDENT receives 403 Forbidden and AuditLog deny on proctoring GET endpoints")
    void studentCannotReadProctoringEventsOrSummary() throws Exception {
        String teacherToken = loginAndExtractToken("teacher1", "teacher123");
        String studentToken = loginAndExtractToken("student1", "student123");
        Long examId = createExamAndGetId(teacherToken);

        int denyBefore = countDenyLogsForUser("student1");

        mockMvc.perform(get("/api/exams/" + examId + "/proctoring-events")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value(403));

        mockMvc.perform(get("/api/exams/" + examId + "/proctoring-events/summary")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.code").value(403));

        int denyAfter = countDenyLogsForUser("student1");
        assertTrue(denyAfter >= denyBefore + 2,
                "Expected at least 2 new AuditLog deny entries for student1, got " + (denyAfter - denyBefore));
    }

    @Test
    @DisplayName("Phase 5 Security: Non-owner teacher receives 403 + AuditLog deny; owner, admin, and approver succeed")
    void proctoringGetEndpointsEnforceExamOwnershipAndPrivilegedRoles() throws Exception {
        String teacher1Token = loginAndExtractToken("teacher1", "teacher123");
        String teacher2Token = loginAndExtractToken("teacher2", "teacher123");
        String adminToken = loginAndExtractToken("admin", "admin123");
        String approverToken = loginAndExtractToken("approver1", "approver123");
        Long examId = createExamAndGetId(teacher1Token);

        int denyBefore = countUnauthorizedExamLogsForUser("teacher2", examId);

        mockMvc.perform(get("/api/exams/" + examId + "/proctoring-events")
                        .header("Authorization", "Bearer " + teacher2Token))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/exams/" + examId + "/proctoring-events/summary")
                        .header("Authorization", "Bearer " + teacher2Token))
                .andExpect(status().isForbidden());

        int denyAfter = countUnauthorizedExamLogsForUser("teacher2", examId);
        assertTrue(denyAfter >= denyBefore + 2,
                "Expected AuditLog deny entries when teacher2 accessed teacher1's exam proctoring data");

        // Owner, Admin, Approver succeed
        for (String token : List.of(teacher1Token, adminToken, approverToken)) {
            mockMvc.perform(get("/api/exams/" + examId + "/proctoring-events")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true));

            mockMvc.perform(get("/api/exams/" + examId + "/proctoring-events/summary")
                            .header("Authorization", "Bearer " + token))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true));
        }
    }

    @Test
    @DisplayName("Phase 5 Security: Null, blank, or invalid eventType returns 400 Bad Request instead of 500")
    void invalidOrNullEventTypeReturnsBadRequest() throws Exception {
        String teacherToken = loginAndExtractToken("teacher1", "teacher123");
        String studentToken = loginAndExtractToken("student1", "student123");
        Long examId = createExamAndGetId(teacherToken);

        for (String payload : List.of(
                "{\"eventType\":null,\"details\":\"Null event type\"}",
                "{\"details\":\"Missing event type\"}",
                "{\"eventType\":\"   \",\"details\":\"Blank event type\"}",
                "{\"eventType\":\"UNKNOWN_EVENT_XYZ\",\"details\":\"Unknown event type\"}"
        )) {
            mockMvc.perform(post("/api/exams/" + examId + "/proctoring-events")
                            .header("Authorization", "Bearer " + studentToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.code").value(400));
        }
    }

    private int countDenyLogsForUser(String username) {
        List<AuditLog> logs = auditLogRepository.findAllWithUserOrderByCreatedAtDesc();
        return (int) logs.stream()
                .filter(log -> log.getResult() == AuditResult.deny
                        && log.getUser() != null
                        && username.equals(log.getUser().getUsername()))
                .count();
    }

    private int countUnauthorizedExamLogsForUser(String username, Long examId) {
        List<AuditLog> logs = auditLogRepository.searchLogs(AuditLogService.ACTION_UNAUTHORIZED_ACCESS, "exam", examId);
        return (int) logs.stream()
                .filter(log -> log.getResult() == AuditResult.deny
                        && log.getUser() != null
                        && username.equals(log.getUser().getUsername()))
                .count();
    }

    private Long createExamAndGetId(String teacherToken) throws Exception {
        MvcResult examResult = mockMvc.perform(post("/api/exams")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Proctoring Test Exam\",\"durationMinutes\":60,\"scorePerQuestion\":1}"))
                .andExpect(status().isOk())
                .andReturn();

        String response = examResult.getResponse().getContentAsString();
        String marker = "\"id\":";
        int start = response.indexOf(marker);
        int from = start + marker.length();
        int to = response.indexOf(",", from);
        if (to < 0) {
            to = response.indexOf("}", from);
        }
        return Long.parseLong(response.substring(from, to).trim());
    }

    private String loginAndExtractToken(String username, String password) throws Exception {
        String body = "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}";
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();

        String response = result.getResponse().getContentAsString();
        String marker = "\"accessToken\":\"";
        int start = response.indexOf(marker);
        int from = start + marker.length();
        int to = response.indexOf("\"", from);
        return response.substring(from, to);
    }
}
