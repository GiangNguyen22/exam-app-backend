package com.android.app.exam_app_backend.payload;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class ExamRevokeRequest {
    private String reason;
    private String comment;

    public String resolveReason() {
        if (reason != null && !reason.isBlank()) {
            return reason;
        }
        return comment;
    }
}
