package com.android.app.exam_app_backend;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class BusinessPermissionIntegrationTests {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private com.android.app.exam_app_backend.repository.StudentGroupRepository studentGroupRepository;

    @Autowired
    private com.android.app.exam_app_backend.repository.StudentGroupMemberRepository studentGroupMemberRepository;

    @Autowired
    private com.android.app.exam_app_backend.repository.UserRepository userRepository;

    private Long testGroupId;

    @org.junit.jupiter.api.BeforeEach
    void setUpTestGroup() {
        if (testGroupId == null) {
            com.android.app.exam_app_backend.entity.StudentGroup group = new com.android.app.exam_app_backend.entity.StudentGroup();
            group.setName("Test Group " + System.currentTimeMillis());
            group = studentGroupRepository.save(group);
            testGroupId = group.getId();

            com.android.app.exam_app_backend.entity.User student = userRepository.findByUsername("student1").orElse(null);
            if (student != null) {
                com.android.app.exam_app_backend.entity.StudentGroupMember member = new com.android.app.exam_app_backend.entity.StudentGroupMember();
                member.setGroup(group);
                member.setUser(student);
                studentGroupMemberRepository.save(member);
            }
        }
    }

    @Test
    void teacherCanCreateQuestion() throws Exception {
        String teacherToken = loginAndExtractToken("teacher1", "teacher123");

        mockMvc.perform(post("/api/questions")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subjectId\":1,\"topicId\":1,\"content\":\"What is Java?\",\"type\":\"SINGLE\",\"difficulty\":\"EASY\",\"answers\":[{\"content\":\"A language\",\"correct\":true},{\"content\":\"A database\",\"correct\":false}]}"))
                .andExpect(status().isOk());
    }

    @Test
    void studentCannotCreateQuestion() throws Exception {
        String studentToken = loginAndExtractToken("student1", "student123");

        mockMvc.perform(post("/api/questions")
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"subjectId\":1,\"topicId\":1,\"content\":\"Blocked\",\"type\":\"SINGLE\",\"difficulty\":\"EASY\",\"answers\":[{\"content\":\"Allowed\",\"correct\":true},{\"content\":\"Denied\",\"correct\":false}]}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void teacherCanListQuestionBank() throws Exception {
        String teacherToken = loginAndExtractToken("teacher1", "teacher123");

        mockMvc.perform(get("/api/questions")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk());
    }

    @Test
    void studentCannotListQuestionBank() throws Exception {
        String studentToken = loginAndExtractToken("student1", "student123");

        mockMvc.perform(get("/api/questions")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void studentCanSubmitExam() throws Exception {
        String teacherToken = loginAndExtractToken("teacher1", "teacher123");
        String studentToken = loginAndExtractToken("student1", "student123");
        Long examId = createExamAndGetId(teacherToken);

        mockMvc.perform(post("/api/exams/" + examId + "/submit")
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"done\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void studentCanCheckStatusOfAssignedExam() throws Exception {
        String teacherToken = loginAndExtractToken("teacher1", "teacher123");
        String studentToken = loginAndExtractToken("student1", "student123");
        Long examId = createExamAndGetId(teacherToken);

        MvcResult result = mockMvc.perform(get("/api/exams")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk())
                .andReturn();

        String response = result.getResponse().getContentAsString();
        assert response.contains("\"id\":" + examId);
        assert response.contains("\"status\":\"NOT_STARTED\"") : response;
    }

    @Test
    void teacherCanListScheduledExams() throws Exception {
        String teacherToken = loginAndExtractToken("teacher1", "teacher123");
        Long examId = createScheduledExamAndGetId(teacherToken);

        MvcResult result = mockMvc.perform(get("/api/exams/scheduled")
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk())
                .andReturn();

        String response = result.getResponse().getContentAsString();
        assert response.contains("\"id\":" + examId);
        assert response.contains("\"title\":\"Midterm\"") : response;
    }

    @Test
    void studentCannotGenerateExam() throws Exception {
        String studentToken = loginAndExtractToken("student1", "student123");

        mockMvc.perform(post("/api/exams/generate")
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Auto\", \"durationMinutes\":30, \"scorePerQuestion\":1}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void studentCannotSubmitSameExamTwiceWhenMaxAttemptsIsOne() throws Exception {
        String teacherToken = loginAndExtractToken("teacher1", "teacher123");
        String studentToken = loginAndExtractToken("student1", "student123");
        Long examId = createExamAndGetId(teacherToken);

        mockMvc.perform(post("/api/exams/" + examId + "/submit")
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"first attempt\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/exams/" + examId + "/submit")
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"second attempt\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void teacherCanViewResults() throws Exception {
        String adminToken = loginAndExtractToken("admin", "admin123");
        String teacherToken = loginAndExtractToken("teacher1", "teacher123");
        String studentToken = loginAndExtractToken("student1", "student123");
        Long examId = createExamAndGetId(adminToken);

        mockMvc.perform(post("/api/exams/" + examId + "/submit")
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"done\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/results/" + examId)
                        .header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk());
    }

    @Test
    void studentCanViewOwnResult() throws Exception {
        String adminToken = loginAndExtractToken("admin", "admin123");
        String studentToken = loginAndExtractToken("student1", "student123");
        Long examId = createExamAndGetId(adminToken);

        mockMvc.perform(post("/api/exams/" + examId + "/submit")
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"done\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/results/" + examId)
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk());
    }

    @Test
    void studentCanViewOwnResultsByStudentId() throws Exception {
        String adminToken = loginAndExtractToken("admin", "admin123");
        String studentToken = loginAndExtractToken("student1", "student123");
        Long examId = createExamAndGetId(adminToken);

        mockMvc.perform(post("/api/exams/" + examId + "/submit")
                        .header("Authorization", "Bearer " + studentToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"done\"}"))
                .andExpect(status().isOk());

        Long studentId = getCurrentUserId(studentToken);
        MvcResult result = mockMvc.perform(get("/api/results/students/" + studentId)
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isOk())
                .andReturn();

        String response = result.getResponse().getContentAsString();
        assert response.contains("\"examId\":" + examId) : response;
        assert response.contains("\"status\":\"SUBMITTED\"") : response;
    }

    @Test
    void studentCannotViewExamReport() throws Exception {
        String adminToken = loginAndExtractToken("admin", "admin123");
        String studentToken = loginAndExtractToken("student1", "student123");
        Long examId = createExamAndGetId(adminToken);

        mockMvc.perform(get("/api/results/exams/" + examId + "/report")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void studentCannotImportQuestions() throws Exception {
        String studentToken = loginAndExtractToken("student1", "student123");
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "questions.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                new byte[]{1});

        mockMvc.perform(multipart("/api/questions/import")
                        .file(file)
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isForbidden());
    }

    private Long createScheduledExamAndGetId(String teacherToken) throws Exception {
        String startTime = "2029-01-15T09:00:00";
        String endTime = "2029-01-15T10:00:00";
        String content = testGroupId != null
                ? "{\"title\":\"Midterm\",\"durationMinutes\":60,\"scorePerQuestion\":1,\"startTime\":\"" + startTime + "\",\"endTime\":\"" + endTime + "\",\"groupIds\":[" + testGroupId + "]}"
                : "{\"title\":\"Midterm\",\"durationMinutes\":60,\"scorePerQuestion\":1,\"startTime\":\"" + startTime + "\",\"endTime\":\"" + endTime + "\"}";

        MvcResult examResult = mockMvc.perform(post("/api/exams")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(content))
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

    private Long createExamAndGetId(String ownerToken) throws Exception {
        String content = testGroupId != null
                ? "{\"title\":\"Midterm\",\"durationMinutes\":60,\"scorePerQuestion\":1,\"groupIds\":[" + testGroupId + "]}"
                : "{\"title\":\"Midterm\",\"durationMinutes\":60,\"scorePerQuestion\":1}";
        MvcResult examResult = mockMvc.perform(post("/api/exams")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(content))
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
        Long examId = Long.parseLong(response.substring(from, to).trim());

        String questionPayload = "{\"subjectId\":1,\"topicId\":1,\"content\":\"Sample question for exam " + examId + "\",\"type\":\"SINGLE\",\"difficulty\":\"EASY\",\"orderIndex\":1,\"score\":1,\"answers\":[{\"content\":\"Correct\",\"correct\":true},{\"content\":\"Wrong\",\"correct\":false}]}";
        mockMvc.perform(post("/api/exams/" + examId + "/questions")
                        .header("Authorization", "Bearer " + ownerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(questionPayload))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/exams/" + examId + "/submit-review")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk());

        String approverToken = loginAndExtractToken("approver1", "approver123");
        mockMvc.perform(post("/api/approvals/exams/" + examId + "/approve")
                        .header("Authorization", "Bearer " + approverToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"Approved for integration test\"}"))
                .andExpect(status().isOk());

        if (testGroupId != null) {
            String startTime = java.time.LocalDateTime.now().minusMinutes(5).withNano(0).toString();
            String endTime = java.time.LocalDateTime.now().plusMinutes(55).withNano(0).toString();
            String releasePayload = "{\"groupIds\":[" + testGroupId + "],\"startTime\":\"" + startTime + "\",\"endTime\":\"" + endTime + "\"}";
            mockMvc.perform(post("/api/releases/exams/" + examId)
                            .header("Authorization", "Bearer " + ownerToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(releasePayload))
                    .andExpect(status().isOk());
        }

        return examId;
    }

    private Long getCurrentUserId(String token) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/users/me")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();

        String response = result.getResponse().getContentAsString();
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
