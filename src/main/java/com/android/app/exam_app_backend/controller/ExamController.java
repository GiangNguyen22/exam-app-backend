package com.android.app.exam_app_backend.controller;

import com.android.app.exam_app_backend.common.constants.AppConstants;
import com.android.app.exam_app_backend.common.dto.ApiResponse;
import com.android.app.exam_app_backend.payload.ExamApprovalRequest;
import com.android.app.exam_app_backend.payload.ExamApprovalResponse;
import com.android.app.exam_app_backend.payload.ExamCreateRequest;
import com.android.app.exam_app_backend.payload.ExamGenerateRequest;
import com.android.app.exam_app_backend.payload.ExamIntegrityVerifyResponse;
import com.android.app.exam_app_backend.payload.ExamQuestionCreateRequest;
import com.android.app.exam_app_backend.payload.ExamQuestionResponse;
import com.android.app.exam_app_backend.payload.ExamReleaseRequest;
import com.android.app.exam_app_backend.payload.ExamReleaseResponse;
import com.android.app.exam_app_backend.payload.ExamResponse;
import com.android.app.exam_app_backend.payload.ExamRevokeRequest;
import com.android.app.exam_app_backend.payload.ExamSubmitRequest;
import com.android.app.exam_app_backend.payload.ExamUpdateRequest;
import com.android.app.exam_app_backend.payload.ExamVersionResponse;
import com.android.app.exam_app_backend.service.ExamApprovalService;
import com.android.app.exam_app_backend.service.ExamIntegrityService;
import com.android.app.exam_app_backend.service.ExamReleaseService;
import com.android.app.exam_app_backend.service.ExamService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import javax.validation.Valid;
import java.util.List;

@RestController
@RequestMapping("/api/exams")
public class ExamController {

    private final ExamService examService;
    private final ExamApprovalService examApprovalService;
    private final ExamIntegrityService examIntegrityService;
    private final ExamReleaseService examReleaseService;

    public ExamController(ExamService examService,
                          ExamApprovalService examApprovalService,
                          ExamIntegrityService examIntegrityService,
                          ExamReleaseService examReleaseService) {
        this.examService = examService;
        this.examApprovalService = examApprovalService;
        this.examIntegrityService = examIntegrityService;
        this.examReleaseService = examReleaseService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<ExamResponse>>> getExams(Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<List<ExamResponse>>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Exams retrieved")
                .data(examService.getExams(authentication))
                .build());
    }

    @GetMapping("/scheduled")
    public ResponseEntity<ApiResponse<List<ExamResponse>>> getScheduledExams(Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<List<ExamResponse>>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Scheduled exams retrieved")
                .data(examService.getScheduledExams(authentication))
                .build());
    }

    @GetMapping("/me/valid")
    public ResponseEntity<ApiResponse<List<ExamResponse>>> getMyValidAndUpcomingExams(Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<List<ExamResponse>>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Student valid and upcoming exams retrieved")
                .data(examService.getMyValidAndUpcomingExams(authentication))
                .build());
    }

    @GetMapping("/{examId}")
    public ResponseEntity<ApiResponse<ExamResponse>> getExam(@PathVariable Long examId,
                                                           Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<ExamResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Exam retrieved")
                .data(examService.getExamForStudent(examId, authentication))
                .build());
    }

    @GetMapping("/{examId}/questions")
    public ResponseEntity<ApiResponse<List<ExamQuestionResponse>>> getExamQuestions(
            @PathVariable Long examId,
            @RequestHeader(value = AppConstants.HEADER_DEVICE_ID, required = false) String deviceId,
            Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<List<ExamQuestionResponse>>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Exam questions retrieved")
                .data(examService.getExamQuestions(examId, authentication, deviceId))
                .build());
    }

    @PostMapping("/{examId}/questions")
    public ResponseEntity<ApiResponse<ExamQuestionResponse>> createQuestionForExam(@PathVariable Long examId,
                                                                                   @Valid @RequestBody ExamQuestionCreateRequest request,
                                                                                   Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<ExamQuestionResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Exam question created")
                .data(examService.createQuestionForExam(examId, request, authentication))
                .build());
    }

    @PutMapping("/{examId}/questions/{questionId}")
    public ResponseEntity<ApiResponse<ExamQuestionResponse>> updateQuestionForExam(@PathVariable Long examId,
                                                                                   @PathVariable Long questionId,
                                                                                   @Valid @RequestBody ExamQuestionCreateRequest request,
                                                                                   Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<ExamQuestionResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Exam question updated")
                .data(examService.updateQuestionForExam(examId, questionId, request, authentication))
                .build());
    }

    @PostMapping
    public ResponseEntity<ApiResponse<ExamResponse>> createExam(@Valid @RequestBody ExamCreateRequest request,
                                                                Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<ExamResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Exam created")
                .data(examService.createExam(request, authentication))
                .build());
    }

    @PutMapping("/{examId}")
    public ResponseEntity<ApiResponse<ExamResponse>> updateExam(@PathVariable Long examId,
                                                                @Valid @RequestBody ExamUpdateRequest request,
                                                                Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<ExamResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Exam updated")
                .data(examService.updateExam(examId, request, authentication))
                .build());
    }

    @DeleteMapping("/{examId}")
    public ResponseEntity<ApiResponse<String>> deleteExam(@PathVariable Long examId,
                                                          Authentication authentication) {
        try {
            examService.deleteExam(examId, authentication);
            return ResponseEntity.ok(ApiResponse.<String>builder()
                    .success(true)
                    .code(HttpStatus.OK.value())
                    .message("Exam deleted")
                    .data("Exam deleted: " + examId)
                    .build());
        } catch (DataIntegrityViolationException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(ApiResponse.<String>builder()
                            .success(false)
                            .code(HttpStatus.CONFLICT.value())
                            .message("Không thể xóa đề thi vì đã có thí sinh tham gia.")
                            .build());
        }
    }

    @PostMapping("/generate")
    public ResponseEntity<ApiResponse<ExamResponse>> generateExam(@Valid @RequestBody ExamGenerateRequest request,
                                                                  Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<ExamResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Exam generated")
                .data(examService.generateExam(request, authentication))
                .build());
    }

    @PostMapping("/{examId}/submit")
    public ResponseEntity<ApiResponse<String>> submitExam(
            @PathVariable Long examId,
            @RequestBody ExamSubmitRequest request,
            @RequestHeader(value = AppConstants.HEADER_DEVICE_ID, required = false) String deviceId,
            Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<String>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Exam submitted")
                .data(examService.submitExam(examId, request, authentication, deviceId))
                .build());
    }

    @PostMapping("/{examId}/submit-review")
    public ResponseEntity<ApiResponse<ExamResponse>> submitExamForReview(@PathVariable Long examId,
                                                                         Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<ExamResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Exam submitted for review")
                .data(examService.submitExamForReview(examId, authentication))
                .build());
    }

    @PostMapping("/{examId}/request-changes")
    public ResponseEntity<ApiResponse<ExamResponse>> requestChangesForExam(@PathVariable Long examId,
                                                                           @RequestBody(required = false) ExamApprovalRequest request,
                                                                           Authentication authentication) {
        String comments = request != null ? request.resolveComment() : null;
        return ResponseEntity.ok(ApiResponse.<ExamResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Exam changes requested")
                .data(examService.requestChangesForExam(examId, comments, authentication))
                .build());
    }

    @PostMapping("/{examId}/start-review")
    public ResponseEntity<ApiResponse<ExamApprovalResponse>> startReview(@PathVariable Long examId,
                                                                         @RequestBody(required = false) ExamApprovalRequest request,
                                                                         Authentication authentication) {
        String comment = request != null ? request.resolveComment() : null;
        return ResponseEntity.ok(ApiResponse.<ExamApprovalResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Exam review started")
                .data(examApprovalService.startReview(examId, comment, authentication))
                .build());
    }

    @PostMapping("/{examId}/approve")
    public ResponseEntity<ApiResponse<ExamApprovalResponse>> approveExam(@PathVariable Long examId,
                                                                         @RequestBody(required = false) ExamApprovalRequest request,
                                                                         Authentication authentication) {
        String comment = request != null ? request.resolveComment() : null;
        String otpCode = request != null ? request.getOtpCode() : null;
        return ResponseEntity.ok(ApiResponse.<ExamApprovalResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Exam approved")
                .data(examApprovalService.approveExam(examId, comment, otpCode, authentication))
                .build());
    }

    @PostMapping("/{examId}/reject")
    public ResponseEntity<ApiResponse<ExamApprovalResponse>> rejectExam(@PathVariable Long examId,
                                                                        @RequestBody(required = false) ExamApprovalRequest request,
                                                                        Authentication authentication) {
        String comment = request != null ? request.resolveComment() : null;
        return ResponseEntity.ok(ApiResponse.<ExamApprovalResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Exam rejected")
                .data(examApprovalService.rejectExam(examId, comment, authentication))
                .build());
    }

    @GetMapping("/{examId}/integrity")
    public ResponseEntity<ApiResponse<ExamIntegrityVerifyResponse>> verifyExamIntegrityGet(@PathVariable Long examId,
                                                                                         Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<ExamIntegrityVerifyResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Exam integrity verified")
                .data(examIntegrityService.verifyExamIntegrity(examId, authentication))
                .build());
    }

    @PostMapping("/{examId}/verify-integrity")
    public ResponseEntity<ApiResponse<ExamIntegrityVerifyResponse>> verifyExamIntegrityPost(@PathVariable Long examId,
                                                                                          Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<ExamIntegrityVerifyResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Exam integrity verified")
                .data(examIntegrityService.verifyExamIntegrity(examId, authentication))
                .build());
    }

    @GetMapping("/{examId}/versions")
    public ResponseEntity<ApiResponse<List<ExamVersionResponse>>> getExamVersions(@PathVariable Long examId,
                                                                                  Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<List<ExamVersionResponse>>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Exam versions retrieved")
                .data(examService.getExamVersions(examId, authentication))
                .build());
    }

    @PostMapping("/{examId}/release")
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

    @GetMapping("/{examId}/releases")
    public ResponseEntity<ApiResponse<List<ExamReleaseResponse>>> getExamReleases(
            @PathVariable Long examId,
            Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<List<ExamReleaseResponse>>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message(AppConstants.MSG_EXAM_RELEASES_RETRIEVED)
                .data(examReleaseService.getReleasesByExam(examId, authentication))
                .build());
    }

    @PostMapping("/{examId}/revoke")
    public ResponseEntity<ApiResponse<List<ExamReleaseResponse>>> revokeExam(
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
