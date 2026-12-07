package com.android.app.exam_app_backend;

import com.android.app.exam_app_backend.common.constants.AuditMessages;
import com.android.app.exam_app_backend.entity.User;
import com.android.app.exam_app_backend.entity.enums.AuditResult;
import com.android.app.exam_app_backend.payload.AuditLogResponse;
import com.android.app.exam_app_backend.repository.UserRepository;
import com.android.app.exam_app_backend.service.AuditLogService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
class AuditLogServiceTest {

    @Autowired
    private AuditLogService auditLogService;

    @Autowired
    private UserRepository userRepository;

    @Test
    @DisplayName("TASK-T17: description và meta được lưu và trả về trong AuditLogResponse")
    void descriptionAndMetaArePersistedAndReturned() {
        User admin = userRepository.findByUsername("admin").orElseThrow();
        String action = "TEST_DESC_" + System.nanoTime();

        auditLogService.log(admin, action, "exam", 42L, AuditResult.allow,
                AuditMessages.examAction("Phê duyệt", "Giữa kỳ Java", 2),
                null,
                AuditMessages.meta("examId", 42L, "examTitle", "Giữa kỳ Java", "versionNo", 2));

        List<AuditLogResponse> logs = auditLogService.getAuditLogs(action, "exam", 42L);
        assertEquals(1, logs.size());
        AuditLogResponse response = logs.get(0);
        assertEquals("Phê duyệt đề thi \"Giữa kỳ Java\" (v2)", response.getDescription());
        assertEquals("allow", response.getResult());
        assertNotNull(response.getMeta());
        assertEquals(42L, response.getMeta().get("examId").asLong());
        assertEquals("Giữa kỳ Java", response.getMeta().get("examTitle").asText());
        assertEquals(2, response.getMeta().get("versionNo").asInt());
    }

    @Test
    @DisplayName("TASK-T17: description và các giá trị chuỗi trong meta bị che secret/token")
    void descriptionAndMetaAreSanitized() {
        User admin = userRepository.findByUsername("admin").orElseThrow();
        String action = "TEST_MASK_" + System.nanoTime();

        auditLogService.log(admin, action, "auth", 7L, AuditResult.deny,
                "Dùng Bearer eyJhbGciOiJIUzI1NiJ9.secretpayload và password=MySecretPassword123",
                null,
                AuditMessages.meta("note", "token=abc123secret"));

        AuditLogResponse response = auditLogService.getAuditLogs(action, "auth", 7L).get(0);
        assertFalse(response.getDescription().contains("secretpayload"));
        assertFalse(response.getDescription().contains("MySecretPassword123"));
        assertTrue(response.getDescription().contains("[REDACTED]"));
        assertNotNull(response.getMeta());
        assertFalse(response.getMeta().get("note").asText().contains("abc123secret"));
    }

    @Test
    @DisplayName("TASK-T17: overload cũ vẫn hoạt động, description/meta để null (tương thích ngược)")
    void legacyOverloadKeepsDescriptionAndMetaNull() {
        User admin = userRepository.findByUsername("admin").orElseThrow();
        String action = "TEST_LEGACY_" + System.nanoTime();

        auditLogService.log(admin, action, "exam", 9L, AuditResult.allow, "legacy reason");

        AuditLogResponse response = auditLogService.getAuditLogs(action, "exam", 9L).get(0);
        assertEquals("legacy reason", response.getReason());
        assertNull(response.getDescription());
        assertNull(response.getMeta());
    }

    @Test
    @DisplayName("TASK-T17: logSecurityAlert có description vẫn lưu log deny")
    void securityAlertWithDescriptionIsPersisted() {
        User admin = userRepository.findByUsername("admin").orElseThrow();
        String action = "TEST_ALERT_" + System.nanoTime();

        auditLogService.logSecurityAlert(admin.getId(), action, "exam", 11L, AuditResult.deny,
                AuditMessages.examDenied("teacher2", "xem lịch sử phê duyệt của", "Đề A"),
                "technical reason",
                AuditMessages.meta("examId", 11L));

        AuditLogResponse response = auditLogService.getAuditLogs(action, "exam", 11L).get(0);
        assertEquals("deny", response.getResult());
        assertEquals("Từ chối: teacher2 không có quyền xem lịch sử phê duyệt của đề thi \"Đề A\"", response.getDescription());
        assertEquals("technical reason", response.getReason());
    }
}
