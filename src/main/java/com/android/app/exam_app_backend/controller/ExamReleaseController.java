package com.android.app.exam_app_backend.controller;

import com.android.app.exam_app_backend.common.constants.AppConstants;
import com.android.app.exam_app_backend.common.dto.ApiResponse;
import com.android.app.exam_app_backend.payload.ExamReleaseRequest;
import com.android.app.exam_app_backend.payload.ExamReleaseResponse;
import com.android.app.exam_app_backend.payload.ExamRevokeRequest;
import com.android.app.exam_app_backend.service.ExamReleaseService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/releases")
public class ExamReleaseController {

    private final ExamReleaseService examReleaseService;

    public ExamReleaseController(ExamReleaseService examReleaseService) {
        this.examReleaseService = examReleaseService;
    }

    @PostMapping("/exams/{examId}")
    public ResponseEntity<ApiResponse<List<ExamReleaseResponse>>> releaseExam(
            @PathVariable Long examId,
            @RequestBody(required = false) ExamReleaseRequest request,
            Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<List<ExamReleaseResponse>>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message(AppConstants.MSG_EXAM_RELEASED)
                .data(examReleaseService.releaseExam(examId, request, authentication))
                .build());
    }

    @GetMapping("/exams/{examId}")
    public ResponseEntity<ApiResponse<List<ExamReleaseResponse>>> getReleasesByExam(
            @PathVariable Long examId,
            Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<List<ExamReleaseResponse>>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message(AppConstants.MSG_EXAM_RELEASES_RETRIEVED)
                .data(examReleaseService.getReleasesByExam(examId, authentication))
                .build());
    }

    @PostMapping("/{releaseId}/revoke")
    public ResponseEntity<ApiResponse<ExamReleaseResponse>> revokeRelease(
            @PathVariable Long releaseId,
            @RequestBody(required = false) ExamRevokeRequest request,
            Authentication authentication) {
        String reason = request != null ? request.resolveReason() : null;
        return ResponseEntity.ok(ApiResponse.<ExamReleaseResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message(AppConstants.MSG_EXAM_REVOKED)
                .data(examReleaseService.revokeRelease(releaseId, reason, authentication))
                .build());
    }

    @PostMapping("/exams/{examId}/revoke")
    public ResponseEntity<ApiResponse<List<ExamReleaseResponse>>> revokeExamReleases(
            @PathVariable Long examId,
            @RequestBody(required = false) ExamRevokeRequest request,
            Authentication authentication) {
        String reason = request != null ? request.resolveReason() : null;
        return ResponseEntity.ok(ApiResponse.<List<ExamReleaseResponse>>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message(AppConstants.MSG_EXAM_REVOKED)
                .data(examReleaseService.revokeExamReleases(examId, reason, authentication))
                .build());
    }
}
