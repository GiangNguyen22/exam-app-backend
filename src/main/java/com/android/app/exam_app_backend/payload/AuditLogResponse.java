package com.android.app.exam_app_backend.payload;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;

@Getter
@Builder
public class AuditLogResponse {
    private Long id;
    private Long userId;
    private String username;
    private String action;
    private String resourceType;
    private Long resourceId;
    private String result;
    private String reason;
    private String description;
    private JsonNode meta;
    private LocalDateTime createdAt;
}
