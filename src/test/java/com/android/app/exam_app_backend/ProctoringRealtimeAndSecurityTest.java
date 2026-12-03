package com.android.app.exam_app_backend;

import com.android.app.exam_app_backend.entity.AuditLog;
import com.android.app.exam_app_backend.entity.User;
import com.android.app.exam_app_backend.entity.enums.AuditResult;
import com.android.app.exam_app_backend.payload.ProctorAlertResponse;
import com.android.app.exam_app_backend.payload.ProctoringEventResponse;
import com.android.app.exam_app_backend.repository.AuditLogRepository;
import com.android.app.exam_app_backend.repository.RoleRepository;
import com.android.app.exam_app_backend.repository.UserRepository;
import com.android.app.exam_app_backend.repository.UserRoleRepository;
import com.android.app.exam_app_backend.service.AuditLogService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import java.lang.reflect.Type;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class ProctoringRealtimeAndSecurityTest {

    @LocalServerPort
    private int port;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private UserRoleRepository userRoleRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeEach
    void ensureSecondTeacher() {
        if (userRepository.findByUsername("teacher2").isEmpty()) {
            User teacher2 = new User();
            teacher2.setUsername("teacher2");
            teacher2.setPasswordHash(passwordEncoder.encode("teacher123"));
            teacher2.setFullName("Teacher Two");
            teacher2.setEmail("teacher2@example.com");
            final User savedTeacher2 = userRepository.save(teacher2);

            roleRepository.findByName("TEACHER")
                    .or(() -> roleRepository.findByName("ROLE_TEACHER"))
                    .ifPresent(role -> {
                        com.android.app.exam_app_backend.entity.UserRole ur = new com.android.app.exam_app_backend.entity.UserRole();
                        ur.setUser(savedTeacher2);
                        ur.setRole(role);
                        userRoleRepository.save(ur);
                    });
        }
    }

    @Test
    @DisplayName("TASK-T10: WebSocket STOMP streams risk score (85 CRITICAL) and delivers teacher alert to student")
    void realtimeProctoringBroadcastsRiskScoreAndStudentAlerts() throws Exception {
        String teacherToken = loginAndExtractToken("teacher1", "teacher123");
        String studentToken = loginAndExtractToken("student1", "student123");
        User student = userRepository.findByUsername("student1").orElseThrow();
        Long examId = createExamAndGetId(teacherToken);

        WebSocketStompClient stompClient = createStompClient();
        String wsUrl = "ws://localhost:" + port + "/ws-proctoring";

        // 1. Unauthenticated WebSocket handshake must fail
        assertThrows(Exception.class, () ->
                stompClient.connect(wsUrl, new WebSocketHttpHeaders(), new StompSessionHandlerAdapter() {})
                        .get(3, TimeUnit.SECONDS));

        // 2. Teacher connects & subscribes to /topic/exam/{examId}/monitor
        BlockingQueue<ProctoringEventResponse> monitorQueue = new LinkedBlockingQueue<>();
        StompSession teacherSession = connectWithJwt(stompClient, wsUrl, teacherToken);
        teacherSession.subscribe("/topic/exam/" + examId + "/monitor", new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return ProctoringEventResponse.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                monitorQueue.offer((ProctoringEventResponse) payload);
            }
        });

        // 3. Student connects & subscribes to /queue/student/{studentId}/alerts
        BlockingQueue<ProctorAlertResponse> alertQueue = new LinkedBlockingQueue<>();
        StompSession studentSession = connectWithJwt(stompClient, wsUrl, studentToken);
        studentSession.subscribe("/queue/student/" + student.getId() + "/alerts", new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return ProctorAlertResponse.class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                alertQueue.offer((ProctorAlertResponse) payload);
            }
        });

        Thread.sleep(200);

        // 4. Student triggers APP_BACKGROUND (20) + APP_BACKGROUND (20) + SCREENSHOT_ATTEMPT (45) = 85
        postProctoringEvent(examId, studentToken, "APP_BACKGROUND", "Leave 1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cheatRiskScore").value(20));

        postProctoringEvent(examId, studentToken, "APP_BACKGROUND", "Leave 2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cheatRiskScore").value(40));

        postProctoringEvent(examId, studentToken, "SCREENSHOT_ATTEMPT", "Captured attempt")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cheatRiskScore").value(85))
                .andExpect(jsonPath("$.data.riskLevel").value("CRITICAL"));

        ProctoringEventResponse evt1 = monitorQueue.poll(3, TimeUnit.SECONDS);
        ProctoringEventResponse evt2 = monitorQueue.poll(3, TimeUnit.SECONDS);
        ProctoringEventResponse evt3 = monitorQueue.poll(3, TimeUnit.SECONDS);
        assertNotNull(evt1);
        assertNotNull(evt2);
        assertNotNull(evt3);
        assertEquals(85, evt3.getCheatRiskScore());
        assertEquals("CRITICAL", evt3.getRiskLevel());

        // 5. Summary reflects aggregated risk score & violation count
        mockMvc.perform(get("/api/exams/" + examId + "/proctoring-events/summary")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.students[0].cheatRiskScore").value(85))
                .andExpect(jsonPath("$.data.students[0].violationCount").value(3))
                .andExpect(jsonPath("$.data.students[0].riskLevel").value("CRITICAL"))
                .andExpect(jsonPath("$.data.students[0].hasAlert").value(true));

        // 6. Teacher sends alert -> Student receives realtime frame + REST /my-alerts + AuditLog
        mockMvc.perform(post("/api/exams/" + examId + "/proctoring-events/students/" + student.getId() + "/alert")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"message\":\"Vui lòng không thoát ứng dụng khi đang làm bài!\",\"severity\":\"CRITICAL\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.studentId").value(student.getId()));

        ProctorAlertResponse receivedAlert = alertQueue.poll(3, TimeUnit.SECONDS);
        assertNotNull(receivedAlert);
        assertEquals("CRITICAL", receivedAlert.getSeverity());
        assertTrue(receivedAlert.getMessage().contains("Vui lòng không thoát ứng dụng"));

        mockMvc.perform(get("/api/exams/" + examId + "/proctoring-events/my-alerts")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].message").value("Vui lòng không thoát ứng dụng khi đang làm bài!"));

        List<AuditLog> alertLogs = auditLogRepository.searchLogs(AuditLogService.ACTION_PROCTOR_ALERT_SENT, "exam", examId);
        assertTrue(alertLogs.stream().anyMatch(log -> log.getResult() == AuditResult.allow));

        teacherSession.disconnect();
        studentSession.disconnect();
    }

    @Test
    @DisplayName("TASK-T10 Security: Student and non-owner teacher cannot send proctor alerts (403 Forbidden)")
    void unauthorizedAlertSendReturnsForbidden() throws Exception {
        String teacher1Token = loginAndExtractToken("teacher1", "teacher123");
        String teacher2Token = loginAndExtractToken("teacher2", "teacher123");
        String studentToken = loginAndExtractToken("student1", "student123");
        User student = userRepository.findByUsername("student1").orElseThrow();
        Long examId = createExamAndGetId(teacher1Token);

        String alertBody = "{\"message\":\"Fake alert attempt\",\"severity\":\"WARNING\"}";

        mockMvc.perform(post("/api/exams/" + examId + "/proctoring-events/students/" + student.getId() + "/alert")
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(alertBody))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/exams/" + examId + "/proctoring-events/students/" + student.getId() + "/alert")
                        .header("Authorization", "Bearer " + teacher2Token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(alertBody))
                .andExpect(status().isForbidden());
    }

    private WebSocketStompClient createStompClient() {
        MappingJackson2MessageConverter converter = new MappingJackson2MessageConverter();
        converter.setObjectMapper(objectMapper);
        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(converter);
        return client;
    }

    private StompSession connectWithJwt(WebSocketStompClient client, String wsUrl, String jwt) throws Exception {
        WebSocketHttpHeaders httpHeaders = new WebSocketHttpHeaders();
        httpHeaders.add("Authorization", "Bearer " + jwt);
        StompHeaders stompHeaders = new StompHeaders();
        stompHeaders.add("Authorization", "Bearer " + jwt);
        return client.connect(wsUrl, httpHeaders, stompHeaders, new StompSessionHandlerAdapter() {})
                .get(5, TimeUnit.SECONDS);
    }

    private org.springframework.test.web.servlet.ResultActions postProctoringEvent(
            Long examId, String token, String eventType, String details) throws Exception {
        return mockMvc.perform(post("/api/exams/" + examId + "/proctoring-events")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"eventType\":\"" + eventType + "\",\"details\":\"" + details + "\"}"));
    }

    private Long createExamAndGetId(String teacherToken) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/exams")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"WebSocket Monitor Exam\",\"durationMinutes\":45,\"scorePerQuestion\":1}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        return root.path("data").path("id").asLong();
    }

    private String loginAndExtractToken(String username, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        return root.path("data").path("accessToken").asText();
    }
}
