package com.android.app.exam_app_backend.controller;

import com.android.app.exam_app_backend.common.constants.AppConstants;
import com.android.app.exam_app_backend.common.dto.ApiResponse;
import com.android.app.exam_app_backend.entity.User;
import com.android.app.exam_app_backend.exception.ResourceNotFoundException;
import com.android.app.exam_app_backend.payload.ProctorAlertRequest;
import com.android.app.exam_app_backend.payload.ProctorAlertResponse;
import com.android.app.exam_app_backend.payload.ProctoringEventRequest;
import com.android.app.exam_app_backend.payload.ProctoringEventResponse;
import com.android.app.exam_app_backend.payload.ProctoringSummaryResponse;
import com.android.app.exam_app_backend.repository.UserRepository;
import com.android.app.exam_app_backend.security.PermissionConstants;
import com.android.app.exam_app_backend.security.annotation.RequireAnyPermission;
import com.android.app.exam_app_backend.service.ProctoringEventService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import javax.validation.Valid;
import java.util.List;

@RestController
@RequestMapping("/api/exams/{examId}/proctoring-events")
public class ProctoringEventController {

    private final ProctoringEventService service;
    private final UserRepository userRepository;

    public ProctoringEventController(ProctoringEventService service, UserRepository userRepository) {
        this.service = service;
        this.userRepository = userRepository;
    }

    @PostMapping
    public ResponseEntity<ApiResponse<ProctoringEventResponse>> createEvent(
            @PathVariable Long examId,
            @RequestBody ProctoringEventRequest request,
            @RequestHeader(value = AppConstants.HEADER_DEVICE_ID, required = false) String deviceId,
            Authentication authentication) {
        User user = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + authentication.getName()));
        return ResponseEntity.ok(ApiResponse.<ProctoringEventResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Event created")
                .data(service.create(examId, user.getId(), request, deviceId))
                .build());
    }

    @RequireAnyPermission({
            PermissionConstants.EXAM_VIEW_RESULTS,
            PermissionConstants.EXAM_CREATE,
            PermissionConstants.EXAM_REVIEW,
            PermissionConstants.EXAM_APPROVE
    })
    @GetMapping
    public ResponseEntity<ApiResponse<List<ProctoringEventResponse>>> getEvents(
            @PathVariable Long examId,
            Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<List<ProctoringEventResponse>>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Events retrieved")
                .data(service.getEvents(examId, authentication))
                .build());
    }

    @RequireAnyPermission({
            PermissionConstants.EXAM_VIEW_RESULTS,
            PermissionConstants.EXAM_CREATE,
            PermissionConstants.EXAM_REVIEW,
            PermissionConstants.EXAM_APPROVE
    })
    @GetMapping("/summary")
    public ResponseEntity<ApiResponse<ProctoringSummaryResponse>> getSummary(
            @PathVariable Long examId,
            Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<ProctoringSummaryResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("Summary retrieved")
                .data(service.getSummary(examId, authentication))
                .build());
    }

    @RequireAnyPermission({
            PermissionConstants.EXAM_VIEW_RESULTS,
            PermissionConstants.EXAM_CREATE,
            PermissionConstants.EXAM_REVIEW,
            PermissionConstants.EXAM_APPROVE
    })
    @PostMapping("/students/{studentId}/alert")
    public ResponseEntity<ApiResponse<ProctorAlertResponse>> sendAlertToStudent(
            @PathVariable Long examId,
            @PathVariable Long studentId,
            @Valid @RequestBody ProctorAlertRequest request,
            Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<ProctorAlertResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message(AppConstants.MSG_PROCTOR_ALERT_SENT)
                .data(service.sendAlertToStudent(examId, studentId, request.getMessage(), request.getSeverity(), authentication))
                .build());
    }

    @GetMapping("/my-alerts")
    public ResponseEntity<ApiResponse<List<ProctorAlertResponse>>> getMyAlerts(
            @PathVariable Long examId,
            Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<List<ProctorAlertResponse>>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message(AppConstants.MSG_PROCTOR_ALERTS_RETRIEVED)
                .data(service.getMyAlerts(examId, authentication))
                .build());
    }
}
