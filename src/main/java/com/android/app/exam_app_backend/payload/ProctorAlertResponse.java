package com.android.app.exam_app_backend.payload;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ProctorAlertResponse {
    private Long examId;
    private Long studentId;
    private String studentName;
    private String senderUsername;
    private String message;
    private String severity;
    private LocalDateTime sentAt;
}
