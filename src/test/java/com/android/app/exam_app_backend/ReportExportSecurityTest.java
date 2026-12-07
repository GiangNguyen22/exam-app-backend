package com.android.app.exam_app_backend;

import com.android.app.exam_app_backend.entity.Role;
import com.android.app.exam_app_backend.entity.User;
import com.android.app.exam_app_backend.entity.UserRole;
import com.android.app.exam_app_backend.repository.RoleRepository;
import com.android.app.exam_app_backend.repository.UserRepository;
import com.android.app.exam_app_backend.repository.UserRoleRepository;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ReportExportSecurityTest {

    @Autowired
    private MockMvc mockMvc;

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
    @DisplayName("Owner Teacher can export own exam report as valid XLSX and PDF")
    void ownerTeacherCanExportExamReportExcelAndPdf() throws Exception {
        String teacher1Token = loginAndExtractToken("teacher1", "teacher123");
        Long examId = createExamAndGetId(teacher1Token, "Export Report Exam");

        MvcResult xlsxResult = mockMvc.perform(get("/api/results/exams/" + examId + "/report/export/excel")
                        .header("Authorization", "Bearer " + teacher1Token))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn();

        byte[] xlsxBytes = xlsxResult.getResponse().getContentAsByteArray();
        assertTrue(xlsxBytes.length > 100);
        assertEquals((byte) 'P', xlsxBytes[0]);
        assertEquals((byte) 'K', xlsxBytes[1]);
        assertTrue(xlsxResult.getResponse().getHeader("Content-Disposition").contains("attachment"));

        MvcResult pdfResult = mockMvc.perform(get("/api/results/exams/" + examId + "/report/export/pdf")
                        .header("Authorization", "Bearer " + teacher1Token))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn();

        byte[] pdfBytes = pdfResult.getResponse().getContentAsByteArray();
        assertTrue(pdfBytes.length > 100);
        assertEquals("%PDF-", new String(pdfBytes, 0, 5));
        assertTrue(pdfResult.getResponse().getHeader("Content-Disposition").contains("attachment"));
    }

    @Test
    @DisplayName("Non-owner Teacher is blocked by Anti-IDOR on exam report export (403)")
    void nonOwnerTeacherCannotExportOtherExamReport() throws Exception {
        String teacher1Token = loginAndExtractToken("teacher1", "teacher123");
        String teacher2Token = loginAndExtractToken("teacher2", "teacher123");
        Long examId = createExamAndGetId(teacher1Token, "Teacher 1 Protected Report");

        mockMvc.perform(get("/api/results/exams/" + examId + "/report/export/excel")
                        .header("Authorization", "Bearer " + teacher2Token))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/results/exams/" + examId + "/report/export/pdf")
                        .header("Authorization", "Bearer " + teacher2Token))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Student is denied exam report export (403)")
    void studentCannotExportExamReport() throws Exception {
        String teacher1Token = loginAndExtractToken("teacher1", "teacher123");
        String studentToken = loginAndExtractToken("student1", "student123");
        Long examId = createExamAndGetId(teacher1Token, "Student Forbidden Export");

        mockMvc.perform(get("/api/results/exams/" + examId + "/report/export/excel")
                        .header("Authorization", "Bearer " + studentToken))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Admin can export audit logs to XLSX and PDF; Teacher is denied (403)")
    void adminCanExportAuditLogsAndTeacherIsDenied() throws Exception {
        String adminToken = loginAndExtractToken("admin", "admin123");
        String teacher1Token = loginAndExtractToken("teacher1", "teacher123");

        mockMvc.perform(get("/api/audit-logs/export/excel")
                        .header("Authorization", "Bearer " + teacher1Token))
                .andExpect(status().isForbidden());

        MvcResult xlsxResult = mockMvc.perform(get("/api/audit-logs/export/excel")
                        .header("Authorization", "Bearer " + adminToken)
                        .param("resourceType", "exam"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn();

        byte[] xlsxBytes = xlsxResult.getResponse().getContentAsByteArray();
        assertTrue(xlsxBytes.length > 100);
        assertEquals((byte) 'P', xlsxBytes[0]);
        assertEquals((byte) 'K', xlsxBytes[1]);

        MvcResult pdfResult = mockMvc.perform(get("/api/audit-logs/export/pdf")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andReturn();

        byte[] pdfBytes = pdfResult.getResponse().getContentAsByteArray();
        assertTrue(pdfBytes.length > 100);
        assertEquals("%PDF-", new String(pdfBytes, 0, 5));
    }

    private Long createExamAndGetId(String teacherToken, String title) throws Exception {
        MvcResult examResult = mockMvc.perform(post("/api/exams")
                        .header("Authorization", "Bearer " + teacherToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"" + title + "\",\"durationMinutes\":60,\"scorePerQuestion\":1}"))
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
                        .header("X-Device-Id", "report-export-test-device-001")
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
