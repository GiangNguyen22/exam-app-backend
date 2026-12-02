package com.android.app.exam_app_backend.payload;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class ExamReleaseRequest {
    private Long groupId;
    private List<Long> groupIds;
    private LocalDateTime startTime;
    private LocalDateTime endTime;

    public List<Long> resolveGroupIds() {
        List<Long> resolved = new ArrayList<>();
        if (groupIds != null) {
            for (Long id : groupIds) {
                if (id != null && !resolved.contains(id)) {
                    resolved.add(id);
                }
            }
        }
        if (groupId != null && !resolved.contains(groupId)) {
            resolved.add(groupId);
        }
        return resolved;
    }
}
