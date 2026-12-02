package com.android.app.exam_app_backend;

import com.android.app.exam_app_backend.entity.AuditLog;
import com.android.app.exam_app_backend.entity.ExamRelease;
import com.android.app.exam_app_backend.entity.ExamResult;
import com.android.app.exam_app_backend.entity.StudentGroup;
import com.android.app.exam_app_backend.entity.StudentGroupMember;
import com.android.app.exam_app_backend.entity.Subject;
import com.android.app.exam_app_backend.entity.User;
import com.android.app.exam_app_backend.entity.enums.AuditResult;
import com.android.app.exam_app_backend.entity.enums.ExamResultStatus;
import com.android.app.exam_app_backend.entity.enums.ReleaseStatus;
import com.android.app.exam_app_backend.repository.AuditLogRepository;
import com.android.app.exam_app_backend.repository.ExamReleaseRepository;
import com.android.app.exam_app_backend.repository.ExamResultRepository;
import com.android.app.exam_app_backend.repository.StudentGroupMemberRepository;
import com.android.app.exam_app_backend.repository.StudentGroupRepository;
import com.android.app.exam_app_backend.repository.SubjectRepository;
import com.android.app.exam_app_backend.repository.UserRepository;
import com.android.app.exam_app_backend.service.AuditLogService;
import com.android.app.exam_app_backend.service.ExamService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.LocalDateTime;
import java.util.List;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ExamReleaseSecurityTest {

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
    private ExamReleaseRepository examReleaseRepository;

    @Autowired
    private ExamResultRepository examResultRepository;

    @Autowired
    private ExamService examService;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Long defaultSubjectId;
    private Long student1GroupId;
    private Long otherGroupId;
    private User student1;

    @BeforeEach
    void setUp() {
        Subject subject = subjectRepository.findAll().stream().findFirst().orElseGet(() -> {
            Subject s = new Subject();
            s.setName("Release Security Subject");
            s.setDescription("Subject for release management tests");
            return subjectRepository.save(s);
        });
        defaultSubjectId = subject.getId();

        student1 = userRepository.findByUsername("student1").orElseThrow();

        StudentGroup group1 = new StudentGroup();
        group1.setName("Release Class A " + System.currentTimeMillis());
        group1.setDescription("Class assigned to student1");
        group1 = studentGroupRepository.save(group1);
        student1GroupId = group1.getId();

        StudentGroupMember member = new StudentGroupMember();
        member.setGroup(group1);
        member.setUser(student1);
        studentGroupMemberRepository.save(member);

        StudentGroup group2 = new StudentGroup();
        group2.setName("Release Class B " + System.currentTimeMillis());
        group2.setDescription("Other class without student1");
        group2 = studentGroupRepository.save(group2);
        otherGroupId = group2.getId();
    }

    @Test
    @DisplayName("TASK-T5: Cannot release unapproved (DRAFT or SUBMITTED) exam")
    void cannotReleaseUnapprovedExam() throws Exception {
        String teacherToken = loginAndExtractToken("teacher1", "teacher123");
        Long examId = createDraftExamWithQuestion(teacherToken, "Unapproved Exam");

        String releasePayload = buildReleasePayload(student1GroupId,
                LocalDateTime.now().minusMinutes(5), LocalDateTime.now().plusMinutes(55));

        // 1. DRAFT exam cannot be released -> 409 Conflict
        mockMvc.perform(post("/api/releases/exams/" + examId)
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(releasePayload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("APPROVED")));

        // 2. SUBMITTED exam also cannot be released -> 409 Conflict
        mockMvc.perform(post("/api/exams/" + examId + "/submit-review")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/releases/exams/" + examId)
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(releasePayload))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("TASK-T5: Cannot release exam if DB content fails HMAC integrity verification")
    void cannotReleaseTamperedExam() throws Exception {
        String teacherToken = loginAndExtractToken("teacher1", "teacher123");
        String approverToken = loginAndExtractToken("approver1", "approver123");
        Long examId = createApprovedExam(teacherToken, approverToken, "Tampered Before Release");

        Long questionId = jdbcTemplate.queryForObject(
                "SELECT question_id FROM exam_questions WHERE exam_id = ? LIMIT 1",
                Long.class, examId);
        jdbcTemplate.update("UPDATE questions SET content = ? WHERE id = ?", "Tampered question!", questionId);

        String releasePayload = buildReleasePayload(student1GroupId,
                LocalDateTime.now().minusMinutes(5), LocalDateTime.now().plusMinutes(55));

        mockMvc.perform(post("/api/releases/exams/" + examId)
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(releasePayload))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("HMAC-SHA256")));
    }

    @Test
    @DisplayName("TASK-T5 DoD: Student outside released group or outside time window cannot fetch exam/questions or submit")
    void studentOutsideGroupOrOutsideWindowCannotAccessExam() throws Exception {
        String teacherToken = loginAndExtractToken("teacher1", "teacher123");
        String approverToken = loginAndExtractToken("approver1", "approver123");
        String studentToken = loginAndExtractToken("student1", "student123");

        // Case 1: Exam released ONLY to Class B (student1 is in Class A)
        Long examOtherGroupId = createApprovedExam(teacherToken, approverToken, "Other Group Exam");
        mockMvc.perform(post("/api/releases/exams/" + examOtherGroupId)
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(buildReleasePayload(otherGroupId,
                                LocalDateTime.now().minusMinutes(5), LocalDateTime.now().plusMinutes(55))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].status", is("RELEASED")));

        mockMvc.perform(get("/api/exams/" + examOtherGroupId)
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/exams/" + examOtherGroupId + "/questions")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/exams/" + examOtherGroupId + "/submit")
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"answers\":[]}"))
                .andExpect(status().isForbidden());

        // Case 2: Exam released to student1's Class A, but window starts in the future (SCHEDULED)
        Long futureExamId = createApprovedExam(teacherToken, approverToken, "Future Scheduled Exam");
        mockMvc.perform(post("/api/releases/exams/" + futureExamId)
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(buildReleasePayload(student1GroupId,
                                LocalDateTime.now().plusHours(2), LocalDateTime.now().plusHours(3))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].status", is("SCHEDULED")));

        // Upcoming exam appears in student upcoming list, but questions & submit are blocked before startTime
        mockMvc.perform(get("/api/exams/me/valid")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.id == " + futureExamId + ")]", hasSize(1)));

        mockMvc.perform(get("/api/exams/" + futureExamId + "/questions")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/exams/" + futureExamId + "/submit")
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"answers\":[]}"))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("TASK-T5 DoD: Approved and released exam allows student in window, and emergency revoke cancels active attempt and blocks further access")
    void releaseAndEmergencyRevokeFlow() throws Exception {
        String teacherToken = loginAndExtractToken("teacher1", "teacher123");
        String approverToken = loginAndExtractToken("approver1", "approver123");
        String studentToken = loginAndExtractToken("student1", "student123");

        Long examId = createApprovedExam(teacherToken, approverToken, "Live Exam To Revoke");

        // 1. Teacher releases exam to student1GroupId within current time window
        MvcResult releaseResult = mockMvc.perform(post("/api/exams/" + examId + "/release")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(buildReleasePayload(student1GroupId,
                                LocalDateTime.now().minusMinutes(5), LocalDateTime.now().plusMinutes(55))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].status", is("RELEASED")))
                .andExpect(jsonPath("$.data[0].id", notNullValue()))
                .andReturn();

        Long releaseId = extractId(releaseResult.getResponse().getContentAsString());

        // 2. Student fetches exam questions -> 200 OK, strips correctness, creates DOING attempt
        mockMvc.perform(get("/api/exams/" + examId + "/questions")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].content", is("What is 5 + 5?")))
                .andExpect(jsonPath("$.data[0].answers[0].correct").doesNotExist());

        List<ExamResult> activeAttempts = examResultRepository.findByStudentIdAndExamIdOrderByAttemptNumberAsc(student1.getId(), examId);
        assertEquals(1, activeAttempts.size());
        assertEquals(ExamResultStatus.DOING, activeAttempts.get(0).getStatus());

        // 3. Revoke without valid reason (< 5 chars) -> 400 Bad Request
        mockMvc.perform(post("/api/releases/" + releaseId + "/revoke")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"No\"}"))
                .andExpect(status().isBadRequest());

        // 4. Student cannot revoke exam (403 Forbidden)
        mockMvc.perform(post("/api/releases/" + releaseId + "/revoke")
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Malicious revoke attempt\"}"))
                .andExpect(status().isForbidden());

        // 5. Teacher executes emergency revoke mid-exam -> 200 OK & cancels DOING attempt
        mockMvc.perform(post("/api/releases/" + releaseId + "/revoke")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Phát hiện lộ đề thi trong ca thi\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status", is("REVOKED")))
                .andExpect(jsonPath("$.data.cancelledAttemptsCount", is(1)));

        // Verify DB states
        ExamRelease reloadedRelease = examReleaseRepository.findById(releaseId).orElseThrow();
        assertEquals(ReleaseStatus.REVOKED, reloadedRelease.getStatus());

        List<ExamResult> cancelledAttempts = examResultRepository.findByStudentIdAndExamIdOrderByAttemptNumberAsc(student1.getId(), examId);
        assertEquals(1, cancelledAttempts.size());
        assertEquals(ExamResultStatus.CANCELLED, cancelledAttempts.get(0).getStatus());

        // 6. Student is immediately blocked from fetching questions or submitting after revoke (409 Conflict)
        mockMvc.perform(get("/api/exams/" + examId + "/questions")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("thu hồi")));

        mockMvc.perform(post("/api/exams/" + examId + "/submit")
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"answers\":[]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("thu hồi")));

        // 7. Audit logs contain RELEASE_EXAM and REVOKE_EXAM
        List<AuditLog> releaseLogs = auditLogRepository.searchLogs(AuditLogService.ACTION_RELEASE_EXAM, "exam_release", releaseId);
        assertFalse(releaseLogs.isEmpty());
        assertEquals(AuditResult.allow, releaseLogs.get(0).getResult());

        List<AuditLog> revokeLogs = auditLogRepository.searchLogs(AuditLogService.ACTION_REVOKE_EXAM, "exam_release", releaseId);
        assertFalse(revokeLogs.isEmpty());
        assertEquals(AuditResult.allow, revokeLogs.get(0).getResult());
    }

    @Test
    @DisplayName("TASK-T5: Student can submit and get graded on an active released exam")
    void studentCanCompleteActiveReleasedExam() throws Exception {
        String teacherToken = loginAndExtractToken("teacher1", "teacher123");
        String approverToken = loginAndExtractToken("approver1", "approver123");
        String studentToken = loginAndExtractToken("student1", "student123");

        Long examId = createApprovedExam(teacherToken, approverToken, "Valid Released Exam");

        mockMvc.perform(post("/api/releases/exams/" + examId)
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(buildReleasePayload(student1GroupId,
                                LocalDateTime.now().minusMinutes(5), LocalDateTime.now().plusMinutes(55))))
                .andExpect(status().isOk());

        MvcResult qResult = mockMvc.perform(get("/api/exams/" + examId + "/questions")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk())
                .andReturn();

        Long questionId = extractFieldId(qResult.getResponse().getContentAsString(), "\"questionId\":");
        assertTrue(questionId > 0);

        mockMvc.perform(post("/api/exams/" + examId + "/submit")
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"answers\":[{\"questionId\":" + questionId + ",\"selectedAnswerIds\":[]}]}"))
                .andExpect(status().isOk());

        List<ExamResult> results = examResultRepository.findByStudentIdAndExamIdOrderByAttemptNumberAsc(student1.getId(), examId);
        assertEquals(1, results.size());
        assertEquals(ExamResultStatus.SUBMITTED, results.get(0).getStatus());
    }

    @Test
    @DisplayName("Auto-submit prioritizes active ExamRelease endTime over legacy exam.endTime")
    void autoSubmitPrioritizesReleaseWindowOverLegacyExamEndTime() throws Exception {
        String teacherToken = loginAndExtractToken("teacher1", "teacher123");
        String approverToken = loginAndExtractToken("approver1", "approver123");
        String studentToken = loginAndExtractToken("student1", "student123");

        Long examId = createApprovedExam(teacherToken, approverToken, "Legacy EndTime Exam");

        // Simulate legacy exam.endTime already in the past, while ExamRelease window is active in the future
        jdbcTemplate.update("UPDATE exams SET end_time = ? WHERE id = ?",
                LocalDateTime.now().minusHours(2), examId);

        MvcResult releaseResult = mockMvc.perform(post("/api/releases/exams/" + examId)
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(buildReleasePayload(student1GroupId,
                                LocalDateTime.now().minusMinutes(5), LocalDateTime.now().plusHours(1))))
                .andExpect(status().isOk())
                .andReturn();
        Long releaseId = extractId(releaseResult.getResponse().getContentAsString());

        // Student starts attempt (DOING)
        mockMvc.perform(get("/api/exams/" + examId + "/questions")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk());

        // Background auto-submit runs -> attempt MUST remain DOING because ExamRelease is still open
        examService.autoSubmitExpiredExams();

        List<ExamResult> activeAttempts = examResultRepository.findByStudentIdAndExamIdOrderByAttemptNumberAsc(student1.getId(), examId);
        assertEquals(1, activeAttempts.size());
        assertEquals(ExamResultStatus.DOING, activeAttempts.get(0).getStatus());

        // Once ExamRelease window itself expires, autoSubmitExpiredExams MUST finalize DOING -> SUBMITTED
        ExamRelease release = examReleaseRepository.findById(releaseId).orElseThrow();
        release.setEndTime(LocalDateTime.now().minusMinutes(1));
        examReleaseRepository.save(release);

        examService.autoSubmitExpiredExams();

        List<ExamResult> submittedAttempts = examResultRepository.findByStudentIdAndExamIdOrderByAttemptNumberAsc(student1.getId(), examId);
        assertEquals(1, submittedAttempts.size());
        assertEquals(ExamResultStatus.SUBMITTED, submittedAttempts.get(0).getStatus());
    }

    @Test
    @DisplayName("Revoking APPROVED exam before any release marks version REVOKED, logs audit and returns empty list")
    void revokeApprovedExamWithoutReleasesMarksVersionRevoked() throws Exception {
        String teacherToken = loginAndExtractToken("teacher1", "teacher123");
        String approverToken = loginAndExtractToken("approver1", "approver123");

        Long examId = createApprovedExam(teacherToken, approverToken, "Approved But Unreleased Exam");

        mockMvc.perform(post("/api/releases/exams/" + examId + "/revoke")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Thu hồi đề duyệt nhầm trước khi phát hành\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)));

        mockMvc.perform(get("/api/exams/" + examId + "/versions")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].status", is("REVOKED")));

        List<AuditLog> revokeLogs = auditLogRepository.searchLogs(AuditLogService.ACTION_REVOKE_EXAM, "exam", examId);
        assertFalse(revokeLogs.isEmpty());
        assertEquals(AuditResult.allow, revokeLogs.get(0).getResult());

        // Cannot release after version is REVOKED
        mockMvc.perform(post("/api/releases/exams/" + examId)
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(buildReleasePayload(student1GroupId,
                                LocalDateTime.now().minusMinutes(5), LocalDateTime.now().plusMinutes(55))))
                .andExpect(status().isConflict());
    }

    private Long createDraftExamWithQuestion(String teacherToken, String title) throws Exception {
        MvcResult examResult = mockMvc.perform(post("/api/exams")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"" + title + "\",\"durationMinutes\":45,\"scorePerQuestion\":2}"))
                .andExpect(status().isOk())
                .andReturn();

        Long examId = extractId(examResult.getResponse().getContentAsString());

        String questionPayload = "{\n" +
                "  \"subjectId\": " + defaultSubjectId + ",\n" +
                "  \"content\": \"What is 5 + 5?\",\n" +
                "  \"type\": \"SINGLE\",\n" +
                "  \"difficulty\": \"EASY\",\n" +
                "  \"orderIndex\": 1,\n" +
                "  \"score\": 2.0,\n" +
                "  \"answers\": [\n" +
                "    {\"content\": \"9\", \"correct\": false},\n" +
                "    {\"content\": \"10\", \"correct\": true}\n" +
                "  ]\n" +
                "}";

        mockMvc.perform(post("/api/exams/" + examId + "/questions")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(questionPayload))
                .andExpect(status().isOk());

        return examId;
    }

    private Long createApprovedExam(String teacherToken, String approverToken, String title) throws Exception {
        Long examId = createDraftExamWithQuestion(teacherToken, title);

        mockMvc.perform(post("/api/exams/" + examId + "/submit-review")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/approvals/exams/" + examId + "/approve")
                        .header("Authorization", "Bearer " + approverToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"Approved for release testing\"}"))
                .andExpect(status().isOk());

        return examId;
    }

    private String buildReleasePayload(Long groupId, LocalDateTime startTime, LocalDateTime endTime) {
        return "{\"groupIds\":[" + groupId + "],"
                + "\"startTime\":\"" + startTime.withNano(0) + "\","
                + "\"endTime\":\"" + endTime.withNano(0) + "\"}";
    }

    private Long extractId(String response) {
        return extractFieldId(response, "\"id\":");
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
