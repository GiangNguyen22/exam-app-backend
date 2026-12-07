package com.android.app.exam_app_backend;

import com.android.app.exam_app_backend.common.constants.AppConstants;
import com.android.app.exam_app_backend.entity.AuditLog;
import com.android.app.exam_app_backend.entity.ExamResult;
import com.android.app.exam_app_backend.entity.ProctoringEvent;
import com.android.app.exam_app_backend.entity.StudentGroup;
import com.android.app.exam_app_backend.entity.StudentGroupMember;
import com.android.app.exam_app_backend.entity.Subject;
import com.android.app.exam_app_backend.entity.User;
import com.android.app.exam_app_backend.entity.enums.AuditResult;
import com.android.app.exam_app_backend.entity.enums.SecurityEventType;
import com.android.app.exam_app_backend.repository.AuditLogRepository;
import com.android.app.exam_app_backend.repository.ExamResultRepository;
import com.android.app.exam_app_backend.repository.ProctoringEventRepository;
import com.android.app.exam_app_backend.repository.StudentGroupMemberRepository;
import com.android.app.exam_app_backend.repository.StudentGroupRepository;
import com.android.app.exam_app_backend.repository.SubjectRepository;
import com.android.app.exam_app_backend.repository.UserRepository;
import com.android.app.exam_app_backend.service.AuditLogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ExamDeviceBindingSecurityTest {

    private static final String DEVICE_A = "device-A-11111111-aaaa-bbbb";
    private static final String DEVICE_B = "device-B-22222222-cccc-dddd";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private SubjectRepository subjectRepository;

    @Autowired
    private StudentGroupRepository studentGroupRepository;

    @Autowired
    private StudentGroupMemberRepository studentGroupMemberRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ExamResultRepository examResultRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private ProctoringEventRepository proctoringEventRepository;

    private Long defaultSubjectId;
    private Long student1GroupId;
    private User student1;

    @BeforeEach
    void setUp() {
        Subject subject = subjectRepository.findAll().stream().findFirst().orElseGet(() -> {
            Subject s = new Subject();
            s.setName("Device Binding Subject");
            s.setDescription("Subject for device binding tests");
            return subjectRepository.save(s);
        });
        defaultSubjectId = subject.getId();
        student1 = userRepository.findByUsername("student1").orElseThrow();

        StudentGroup group = new StudentGroup();
        group.setName("Device Binding Class " + System.currentTimeMillis());
        group.setDescription("Group for device binding tests");
        group = studentGroupRepository.save(group);
        student1GroupId = group.getId();

        StudentGroupMember member = new StudentGroupMember();
        member.setGroup(group);
        member.setUser(student1);
        studentGroupMemberRepository.save(member);
    }

    @Test
    @DisplayName("A3: Active exam attempt binds to Device A and rejects Device B or missing/short X-Device-Id with 403 + AuditLog + Proctoring alert")
    void examAttemptBindsToSingleDeviceAndBlocksOtherDevice() throws Exception {
        String teacherToken = loginAndExtractToken("teacher1", "teacher123");
        String approverToken = loginAndExtractToken("approver1", "approver123");
        String studentToken = loginAndExtractToken("student1", "student123");

        Long examId = createApprovedAndReleasedExam(teacherToken, approverToken, "Device Bound Exam");

        // 1. Short invalid X-Device-Id rejected with 403
        mockMvc.perform(get("/api/exams/" + examId + "/questions")
                        .header("Authorization", "Bearer " + studentToken)
                        .header(AppConstants.HEADER_DEVICE_ID, "short-id"))
                .andExpect(status().isForbidden());

        // 2. Device A starts exam -> 200 OK & binds attempt to DEVICE_A
        mockMvc.perform(get("/api/exams/" + examId + "/questions")
                        .header("Authorization", "Bearer " + studentToken)
                        .header(AppConstants.HEADER_DEVICE_ID, DEVICE_A))
                .andExpect(status().isOk());

        List<ExamResult> attempts = examResultRepository.findByStudentIdAndExamIdOrderByAttemptNumberAsc(student1.getId(), examId);
        assertEquals(1, attempts.size());
        assertEquals(DEVICE_A, attempts.get(0).getBoundDeviceId());

        // 3. Device B tries to fetch questions -> 403 Forbidden
        mockMvc.perform(get("/api/exams/" + examId + "/questions")
                        .header("Authorization", "Bearer " + studentToken)
                        .header(AppConstants.HEADER_DEVICE_ID, DEVICE_B))
                .andExpect(status().isForbidden());

        // 4. Device B tries to submit -> 403 Forbidden
        mockMvc.perform(post("/api/exams/" + examId + "/submit")
                        .header("Authorization", "Bearer " + studentToken)
                        .header(AppConstants.HEADER_DEVICE_ID, DEVICE_B)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"answers\":[]}"))
                .andExpect(status().isForbidden());

        // 5. Device B tries to post proctoring event -> 403 Forbidden
        mockMvc.perform(post("/api/exams/" + examId + "/proctoring-events")
                        .header("Authorization", "Bearer " + studentToken)
                        .header(AppConstants.HEADER_DEVICE_ID, DEVICE_B)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventType\":\"APP_BACKGROUND\",\"details\":\"test\"}"))
                .andExpect(status().isForbidden());

        // 6. Missing X-Device-Id once bound -> 403 Forbidden
        mockMvc.perform(get("/api/exams/" + examId + "/questions")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isForbidden());

        // Verify AuditLog and ProctoringEvent recorded DEVICE_MISMATCH_DETECTED
        List<AuditLog> mismatchLogs = auditLogRepository.searchLogs(AuditLogService.ACTION_DEVICE_MISMATCH, AppConstants.RESOURCE_EXAM, examId);
        assertFalse(mismatchLogs.isEmpty());
        assertEquals(AuditResult.deny, mismatchLogs.get(0).getResult());

        List<ProctoringEvent> events = proctoringEventRepository.findByExamIdAndStudentIdOrderByCreatedAtDesc(examId, student1.getId());
        assertTrue(events.stream().anyMatch(e -> SecurityEventType.DEVICE_MISMATCH_DETECTED.name().equals(e.getEventType())));

        // 7. Original Device A can still post KIOSK_EXITED event and submit exam -> 200 OK
        mockMvc.perform(post("/api/exams/" + examId + "/proctoring-events")
                        .header("Authorization", "Bearer " + studentToken)
                        .header(AppConstants.HEADER_DEVICE_ID, DEVICE_A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventType\":\"KIOSK_EXITED\",\"details\":\"Exited lock task\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/exams/" + examId + "/submit")
                        .header("Authorization", "Bearer " + studentToken)
                        .header(AppConstants.HEADER_DEVICE_ID, DEVICE_A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"answers\":[]}"))
                .andExpect(status().isOk());
    }

    private Long createApprovedAndReleasedExam(String teacherToken, String approverToken, String title) throws Exception {
        MvcResult examResult = mockMvc.perform(post("/api/exams")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"" + title + "\",\"durationMinutes\":45,\"scorePerQuestion\":2}"))
                .andExpect(status().isOk())
                .andReturn();
        Long examId = extractFieldId(examResult.getResponse().getContentAsString(), "\"id\":");

        String questionPayload = "{\n" +
                "  \"subjectId\": " + defaultSubjectId + ",\n" +
                "  \"content\": \"2 + 2 = ?\",\n" +
                "  \"type\": \"SINGLE\",\n" +
                "  \"difficulty\": \"EASY\",\n" +
                "  \"orderIndex\": 1,\n" +
                "  \"score\": 2.0,\n" +
                "  \"answers\": [\n" +
                "    {\"content\": \"3\", \"correct\": false},\n" +
                "    {\"content\": \"4\", \"correct\": true}\n" +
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

        mockMvc.perform(post("/api/approvals/exams/" + examId + "/approve")
                        .header("Authorization", "Bearer " + approverToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"Approved for device binding test\"}"))
                .andExpect(status().isOk());

        String releasePayload = "{\"groupIds\":[" + student1GroupId + "],"
                + "\"startTime\":\"" + LocalDateTime.now().minusMinutes(5).withNano(0) + "\","
                + "\"endTime\":\"" + LocalDateTime.now().plusMinutes(55).withNano(0) + "\"}";
        mockMvc.perform(post("/api/releases/exams/" + examId)
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(releasePayload))
                .andExpect(status().isOk());

        return examId;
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
