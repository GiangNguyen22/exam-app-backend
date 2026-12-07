package com.android.app.exam_app_backend.controller;

import com.android.app.exam_app_backend.common.dto.ApiResponse;
import com.android.app.exam_app_backend.payload.AuditLogResponse;
import com.android.app.exam_app_backend.security.PermissionConstants;
import com.android.app.exam_app_backend.security.annotation.RequirePermission;
import com.android.app.exam_app_backend.service.AuditLogService;
import com.android.app.exam_app_backend.service.ReportExportService;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.List;

@RestController
@RequestMapping("/api/audit-logs")
public class AuditLogController {

    private static final MediaType MEDIA_TYPE_XLSX =
            MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final AuditLogService auditLogService;
    private final ReportExportService reportExportService;

    public AuditLogController(AuditLogService auditLogService, ReportExportService reportExportService) {
        this.auditLogService = auditLogService;
        this.reportExportService = reportExportService;
    }

    @RequirePermission(PermissionConstants.AUDIT_VIEW)
    @GetMapping
    public ResponseEntity<ApiResponse<List<AuditLogResponse>>> getAuditLogs(
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) Long resourceId) {
        return ResponseEntity.ok(ApiResponse.<List<AuditLogResponse>>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Audit logs retrieved")
                .data(auditLogService.getAuditLogs(action, resourceType, resourceId))
                .build());
    }

    @RequirePermission(PermissionConstants.AUDIT_VIEW)
    @GetMapping("/export/excel")
    public ResponseEntity<byte[]> exportAuditLogsExcel(
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) Long resourceId) {
        byte[] bytes = reportExportService.exportAuditLogsExcel(action, resourceType, resourceId);
        return buildAttachmentResponse(bytes, "audit-logs.xlsx", MEDIA_TYPE_XLSX);
    }

    @RequirePermission(PermissionConstants.AUDIT_VIEW)
    @GetMapping("/export/pdf")
    public ResponseEntity<byte[]> exportAuditLogsPdf(
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String resourceType,
            @RequestParam(required = false) Long resourceId) {
        byte[] bytes = reportExportService.exportAuditLogsPdf(action, resourceType, resourceId);
        return buildAttachmentResponse(bytes, "audit-logs.pdf", MediaType.APPLICATION_PDF);
    }

    private ResponseEntity<byte[]> buildAttachmentResponse(byte[] bytes, String filename, MediaType mediaType) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(mediaType);
        headers.setContentDisposition(ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build());
        headers.add("X-Content-Type-Options", "nosniff");
        return ResponseEntity.ok().headers(headers).body(bytes);
    }
}
