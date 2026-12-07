package com.android.app.exam_app_backend.common.constants;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Mẫu câu tiếng Việt cho mô tả nhật ký audit ({@code audit_logs.description}) và helper tạo {@code meta}.
 * Chỉ nhận dữ liệu thuần (String/Integer/Long) để không phụ thuộc entity.
 * Không đưa token, mật khẩu hay nội dung câu hỏi/đáp án vào đây.
 */
public final class AuditMessages {

    private static final String UNKNOWN = "?";
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private AuditMessages() {
    }

    public static String quote(String value) {
        return "\"" + (value == null || value.isBlank() ? UNKNOWN : value.trim()) + "\"";
    }

    /** Ví dụ: Phê duyệt đề thi "Giữa kỳ Java" (v2). */
    public static String examAction(String verb, String examTitle, Integer versionNo) {
        String version = versionNo == null ? "" : " (v" + versionNo + ")";
        return verb + " đề thi " + quote(examTitle) + version;
    }

    /** Ví dụ: Từ chối: teacher2 không có quyền xem lịch sử phê duyệt đề thi "Giữa kỳ Java". */
    public static String examDenied(String username, String attempted, String examTitle) {
        return "Từ chối: " + displayName(username) + " không có quyền " + attempted + " đề thi " + quote(examTitle);
    }

    /** Ví dụ: 08:00 07/12/2026 -> 10:00 07/12/2026. */
    public static String timeWindow(LocalDateTime start, LocalDateTime end) {
        return (start == null ? UNKNOWN : start.format(TIME_FORMAT)) + " → " + (end == null ? UNKNOWN : end.format(TIME_FORMAT));
    }

    public static String displayName(String username) {
        return username == null || username.isBlank() ? "người dùng ẩn danh" : username;
    }

    /** Tạo map meta theo cặp key/value; bỏ qua giá trị null. */
    public static Map<String, Object> meta(Object... keyValues) {
        Map<String, Object> meta = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            if (keyValues[i + 1] != null) {
                meta.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
            }
        }
        return meta;
    }
}
