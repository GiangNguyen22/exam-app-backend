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
public class ExamReleaseResponse {
    private Long id;
    private Long examId;
    private String examCode;
    private String examTitle;
    private Long examVersionId;
    private Integer versionNo;
    private Long groupId;
    private String groupName;
    private LocalDateTime startTime;
    private LocalDateTime endTime;
    private String status;
    private String releasedByUsername;
    private String releasedByFullName;
    private LocalDateTime releasedAt;
    private String revokedByUsername;
    private LocalDateTime revokedAt;
    private String revokeReason;
    private Integer cancelledAttemptsCount;
}
