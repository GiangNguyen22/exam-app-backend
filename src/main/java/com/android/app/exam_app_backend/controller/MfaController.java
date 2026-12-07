package com.android.app.exam_app_backend.controller;

import com.android.app.exam_app_backend.common.dto.ApiResponse;
import com.android.app.exam_app_backend.payload.LoginResponse;
import com.android.app.exam_app_backend.payload.MfaCodeRequest;
import com.android.app.exam_app_backend.payload.MfaLoginVerifyRequest;
import com.android.app.exam_app_backend.payload.MfaSetupResponse;
import com.android.app.exam_app_backend.service.AuthService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.validation.Valid;

@RestController
@RequestMapping("/api/auth/mfa")
public class MfaController {

    private final AuthService authService;

    public MfaController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/setup")
    public ResponseEntity<ApiResponse<MfaSetupResponse>> setupMfa(Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<MfaSetupResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("MFA setup initialized")
                .data(authService.setupMfa(authentication))
                .build());
    }

    @PostMapping("/confirm")
    public ResponseEntity<ApiResponse<MfaSetupResponse>> confirmMfa(
            @Valid @RequestBody MfaCodeRequest request,
            Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<MfaSetupResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("MFA enabled successfully")
                .data(authService.confirmMfa(authentication, request.getCode()))
                .build());
    }

    @PostMapping("/disable")
    public ResponseEntity<ApiResponse<MfaSetupResponse>> disableMfa(
            @Valid @RequestBody MfaCodeRequest request,
            Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<MfaSetupResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("MFA disabled successfully")
                .data(authService.disableMfa(authentication, request.getCode()))
                .build());
    }

    @PostMapping("/verify-login")
    public ResponseEntity<ApiResponse<LoginResponse>> verifyMfaLogin(
            @Valid @RequestBody MfaLoginVerifyRequest request) {
        return ResponseEntity.ok(ApiResponse.<LoginResponse>builder()
                .success(true)
                .code(HttpStatus.OK.value())
                .message("MFA login verified")
                .data(authService.verifyMfaLogin(request.getMfaChallengeToken(), request.getCode()))
                .build());
    }
}
