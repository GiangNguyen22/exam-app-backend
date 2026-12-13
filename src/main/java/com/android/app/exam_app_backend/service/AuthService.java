package com.android.app.exam_app_backend.service;

import com.android.app.exam_app_backend.common.constants.AppConstants;
import com.android.app.exam_app_backend.common.constants.AuditMessages;
import com.android.app.exam_app_backend.entity.User;
import com.android.app.exam_app_backend.entity.enums.AuditResult;
import com.android.app.exam_app_backend.exception.ResourceNotFoundException;
import com.android.app.exam_app_backend.payload.LoginRequest;
import com.android.app.exam_app_backend.payload.LoginResponse;
import com.android.app.exam_app_backend.payload.MfaSetupResponse;
import com.android.app.exam_app_backend.payload.RefreshTokenRequest;
import com.android.app.exam_app_backend.payload.TokenRefreshResponse;
import com.android.app.exam_app_backend.repository.UserRepository;
import com.android.app.exam_app_backend.security.JwtTokenProvider;
import com.android.app.exam_app_backend.security.TokenRevocationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final int MAX_FAILED_ATTEMPTS = 5;
    private static final int LOCK_DURATION_MINUTES = 15;

    private final AuthenticationManager authenticationManager;
    private final UserRepository userRepository;
    private final JwtTokenProvider tokenProvider;
    private final RefreshTokenService refreshTokenService;
    private final TokenRevocationService tokenRevocationService;
    private final AuditLogService auditLogService;
    private final TotpService totpService;

    @Value("${app.security.single-session.enabled:true}")
    private boolean singleSessionEnabled;

    @Value("${app.security.single-session.roles:STUDENT}")
    private String singleSessionRoles;

    public AuthService(AuthenticationManager authenticationManager,
                       UserRepository userRepository,
                       JwtTokenProvider tokenProvider,
                       RefreshTokenService refreshTokenService,
                       TokenRevocationService tokenRevocationService,
                       AuditLogService auditLogService,
                       TotpService totpService) {
        this.authenticationManager = authenticationManager;
        this.userRepository = userRepository;
        this.tokenProvider = tokenProvider;
        this.refreshTokenService = refreshTokenService;
        this.tokenRevocationService = tokenRevocationService;
        this.auditLogService = auditLogService;
        this.totpService = totpService;
    }

    @Transactional(noRollbackFor = {AuthenticationException.class})
    public LoginResponse login(LoginRequest loginRequest) {
        String username = loginRequest.getUsername();
        Optional<User> userOpt = userRepository.findByUsername(username);

        if (userOpt.isPresent()) {
            User user = userOpt.get();
            if (user.getStatus() == com.android.app.exam_app_backend.entity.enums.UserStatus.LOCKED) {
                log.warn("Login attempt on admin-locked account username={}", username);
                throw new LockedException("Tài khoản của bạn đã bị quản trị viên khóa.");
            }
            if (user.getLockedUntil() != null) {
                if (user.getLockedUntil().isAfter(LocalDateTime.now())) {
                    long minutesLeft = Math.max(1, Duration.between(LocalDateTime.now(), user.getLockedUntil()).toMinutes() + 1);
                    log.warn("Login attempt on locked account username={} lockedUntil={}", username, user.getLockedUntil());
                    throw new LockedException("Tài khoản của bạn đang bị khóa do nhập sai mật khẩu quá 5 lần. Vui lòng thử lại sau " + minutesLeft + " phút.");
                } else {
                    // Lock time has expired, reset
                    user.setFailedLoginAttempts(0);
                    user.setLockedUntil(null);
                    userRepository.save(user);
                }
            }
        }

        Authentication authentication;
        try {
            authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(username, loginRequest.getPassword())
            );
        } catch (AuthenticationException ex) {
            if (ex instanceof LockedException) {
                throw ex;
            }
            if (userOpt.isPresent()) {
                User user = userOpt.get();
                int currentAttempts = (user.getFailedLoginAttempts() != null ? user.getFailedLoginAttempts() : 0) + 1;
                user.setFailedLoginAttempts(currentAttempts);

                if (currentAttempts >= MAX_FAILED_ATTEMPTS) {
                    user.setLockedUntil(LocalDateTime.now().plusMinutes(LOCK_DURATION_MINUTES));
                    userRepository.save(user);
                    log.warn("Account locked due to brute-force attempts username={}", username);
                    throw new LockedException("Tài khoản của bạn đã bị khóa 15 phút do nhập sai mật khẩu 5 lần liên tiếp.");
                }

                userRepository.save(user);
                int remaining = MAX_FAILED_ATTEMPTS - currentAttempts;
                throw new BadCredentialsException("Tên đăng nhập hoặc mật khẩu không chính xác. Bạn còn " + remaining + " lần thử.");
            }
            throw ex;
        }

        // On successful authentication, reset lockout counters
        User authenticatedUser = userOpt.orElseGet(() -> userRepository.findByUsername(username).orElse(null));
        if (authenticatedUser != null) {
            authenticatedUser.setFailedLoginAttempts(0);
            authenticatedUser.setLockedUntil(null);
            userRepository.save(authenticatedUser);
        }

        List<String> roles = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(authority -> authority.startsWith("ROLE_"))
                .map(authority -> authority.substring("ROLE_".length()))
                .collect(Collectors.toList());

        if (authenticatedUser != null
                && Boolean.TRUE.equals(authenticatedUser.getMfaEnabled())
                && authenticatedUser.getMfaSecret() != null
                && !authenticatedUser.getMfaSecret().isBlank()) {
            String challengeToken = tokenProvider.generateMfaChallengeToken(username);
            log.info("MFA challenge issued for username={}", username);
            return LoginResponse.mfaChallenge(challengeToken, roles);
        }

        return issueTokensForAuthenticatedUser(authenticatedUser, username, roles);
    }

    @Transactional(noRollbackFor = {AuthenticationException.class})
    public LoginResponse verifyMfaLogin(String challengeToken, String otpCode) {
        String username = tokenProvider.validateMfaChallengeAndGetUsername(challengeToken);
        if (username == null) {
            throw new BadCredentialsException("Phiên xác thực MFA không hợp lệ hoặc đã hết hạn. Vui lòng đăng nhập lại.");
        }
        User user = userRepository.findByUsernameWithRolesAndPermissions(username)
                .orElseThrow(() -> new BadCredentialsException("Tài khoản không tồn tại."));

        if (user.getLockedUntil() != null && user.getLockedUntil().isAfter(LocalDateTime.now())) {
            throw new LockedException("Tài khoản đang bị tạm khóa do nhập sai quá nhiều lần.");
        }

        if (!Boolean.TRUE.equals(user.getMfaEnabled()) || user.getMfaSecret() == null) {
            throw new BadCredentialsException("Tài khoản chưa kích hoạt MFA.");
        }

        boolean valid = totpService.verifyCode(username, user.getMfaSecret(), otpCode);
        if (!valid) {
            int attempts = (user.getFailedLoginAttempts() != null ? user.getFailedLoginAttempts() : 0) + 1;
            user.setFailedLoginAttempts(attempts);
            if (attempts >= MAX_FAILED_ATTEMPTS) {
                user.setLockedUntil(LocalDateTime.now().plusMinutes(LOCK_DURATION_MINUTES));
                userRepository.save(user);
                auditLogService.logSecurityAlert(user.getId(), AuditLogService.ACTION_MFA_VERIFY_FAILED,
                        AppConstants.RESOURCE_AUTH, user.getId(), AuditResult.deny,
                        "Tài khoản " + AuditMessages.displayName(user.getUsername()) + " bị khóa " + LOCK_DURATION_MINUTES + " phút do nhập sai mã OTP quá 5 lần",
                        "Account locked after 5 failed MFA attempts", null);
                throw new LockedException("Tài khoản của bạn đã bị khóa 15 phút do nhập sai mã OTP quá 5 lần.");
            }
            userRepository.save(user);
            auditLogService.logSecurityAlert(user.getId(), AuditLogService.ACTION_MFA_VERIFY_FAILED,
                    AppConstants.RESOURCE_AUTH, user.getId(), AuditResult.deny,
                    "Nhập sai mã OTP khi đăng nhập: " + AuditMessages.displayName(user.getUsername()),
                    "Invalid TOTP code during login", null);
            throw new BadCredentialsException("Mã OTP không chính xác hoặc đã được sử dụng.");
        }

        user.setFailedLoginAttempts(0);
        user.setLockedUntil(null);
        userRepository.save(user);

        auditLogService.log(user, AuditLogService.ACTION_MFA_VERIFY_SUCCESS,
                AppConstants.RESOURCE_AUTH, user.getId(), AuditResult.allow,
                AuditMessages.displayName(user.getUsername()) + " xác thực MFA khi đăng nhập thành công", null, null);

        List<String> roles = user.getUserRoles().stream()
                .map(ur -> ur.getRole().getName().replaceFirst("^ROLE_", ""))
                .distinct()
                .collect(Collectors.toList());
        return issueTokensForAuthenticatedUser(user, username, roles);
    }

    @Transactional
    public MfaSetupResponse setupMfa(Authentication authentication) {
        User user = requirePrivilegedMfaUser(authentication);
        String secret = totpService.generateBase32Secret();
        user.setMfaSecret(secret);
        user.setMfaEnabled(false);
        userRepository.save(user);

        auditLogService.log(user, AuditLogService.ACTION_MFA_SETUP,
                AppConstants.RESOURCE_AUTH, user.getId(), AuditResult.allow,
                AuditMessages.displayName(user.getUsername()) + " tạo khóa bí mật MFA mới", null, null);

        return MfaSetupResponse.builder()
                .secret(secret)
                .otpAuthUri(totpService.buildOtpAuthUri(user.getUsername(), secret))
                .mfaEnabled(false)
                .build();
    }

    @Transactional
    public MfaSetupResponse confirmMfa(Authentication authentication, String otpCode) {
        User user = requirePrivilegedMfaUser(authentication);
        if (user.getMfaSecret() == null || user.getMfaSecret().isBlank()) {
            throw new IllegalStateException("Chưa khởi tạo cấu hình MFA. Vui lòng gọi setup trước.");
        }
        if (!totpService.verifyCode(user.getUsername(), user.getMfaSecret(), otpCode)) {
            auditLogService.logSecurityAlert(user.getId(), AuditLogService.ACTION_MFA_VERIFY_FAILED,
                    AppConstants.RESOURCE_AUTH, user.getId(), AuditResult.deny,
                    "Nhập sai mã OTP khi xác nhận bật MFA: " + AuditMessages.displayName(user.getUsername()),
                    "Invalid TOTP code during MFA confirm", null);
            throw new BadCredentialsException("Mã OTP xác nhận không chính xác.");
        }
        user.setMfaEnabled(true);
        userRepository.save(user);
        auditLogService.log(user, AuditLogService.ACTION_MFA_ENABLED,
                AppConstants.RESOURCE_AUTH, user.getId(), AuditResult.allow,
                AuditMessages.displayName(user.getUsername()) + " bật xác thực hai lớp (MFA/TOTP)", null, null);
        return MfaSetupResponse.builder()
                .mfaEnabled(true)
                .build();
    }

    @Transactional
    public MfaSetupResponse disableMfa(Authentication authentication, String otpCode) {
        User user = requirePrivilegedMfaUser(authentication);
        if (!Boolean.TRUE.equals(user.getMfaEnabled()) || user.getMfaSecret() == null) {
            throw new IllegalStateException("Tài khoản hiện chưa bật MFA.");
        }
        if (!totpService.verifyCode(user.getUsername(), user.getMfaSecret(), otpCode)) {
            auditLogService.logSecurityAlert(user.getId(), AuditLogService.ACTION_MFA_VERIFY_FAILED,
                    AppConstants.RESOURCE_AUTH, user.getId(), AuditResult.deny,
                    "Nhập sai mã OTP khi tắt MFA: " + AuditMessages.displayName(user.getUsername()),
                    "Invalid TOTP code during MFA disable", null);
            throw new BadCredentialsException("Mã OTP không chính xác, không thể tắt MFA.");
        }
        user.setMfaEnabled(false);
        user.setMfaSecret(null);
        userRepository.save(user);
        auditLogService.log(user, AuditLogService.ACTION_MFA_DISABLED,
                AppConstants.RESOURCE_AUTH, user.getId(), AuditResult.allow,
                AuditMessages.displayName(user.getUsername()) + " tắt xác thực hai lớp (MFA/TOTP)", null, null);
        return MfaSetupResponse.builder()
                .mfaEnabled(false)
                .build();
    }

    private User requirePrivilegedMfaUser(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new BadCredentialsException(AppConstants.ERR_UNAUTHORIZED);
        }
        boolean eligible = authentication.getAuthorities().stream().anyMatch(a -> {
            String auth = a.getAuthority();
            return "ROLE_ADMIN".equalsIgnoreCase(auth)
                    || "ADMIN".equalsIgnoreCase(auth)
                    || "ROLE_APPROVER".equalsIgnoreCase(auth)
                    || "APPROVER".equalsIgnoreCase(auth);
        });
        if (!eligible) {
            throw new AccessDeniedException("Chức năng MFA TOTP 2FA chỉ áp dụng cho vai trò ADMIN và APPROVER.");
        }
        return userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + authentication.getName()));
    }

    private LoginResponse issueTokensForAuthenticatedUser(User authenticatedUser, String username, List<String> roles) {
        boolean enforceSingleSession = shouldEnforceSingleSession(roles);
        if (enforceSingleSession && authenticatedUser != null) {
            refreshTokenService.revokeAllUserTokens(authenticatedUser.getId());
        }

        String jwt = tokenProvider.generateTokenFromUsername(username);
        String refreshToken = authenticatedUser != null ? refreshTokenService.createRefreshToken(authenticatedUser) : null;

        boolean displaced = tokenRevocationService.registerActiveSession(
                username, jwt, tokenProvider.getJwtExpirationInMs(), enforceSingleSession);
        if (displaced && authenticatedUser != null) {
            auditLogService.log(
                    authenticatedUser,
                    AuditLogService.ACTION_SESSION_DISPLACED,
                    AppConstants.RESOURCE_AUTH,
                    authenticatedUser.getId(),
                    AuditResult.allow,
                    "Phiên đăng nhập cũ của " + AuditMessages.displayName(authenticatedUser.getUsername())
                            + " bị thu hồi do đăng nhập mới (vai trò chỉ cho phép một phiên)",
                    null,
                    null
            );
        }

        log.info("User logged in successfully username={} roles={} singleSession={}", username, roles, enforceSingleSession);
        return new LoginResponse(jwt, refreshToken, roles);
    }

    private boolean shouldEnforceSingleSession(List<String> roles) {
        if (!singleSessionEnabled || roles == null || roles.isEmpty() || singleSessionRoles == null || singleSessionRoles.trim().isEmpty()) {
            return false;
        }
        Set<String> configured = Arrays.stream(singleSessionRoles.split(","))
                .map(r -> r.trim().toUpperCase(Locale.ROOT))
                .filter(r -> !r.isEmpty())
                .collect(Collectors.toSet());
        if (configured.contains("ALL")) {
            return true;
        }
        return roles.stream().anyMatch(role -> configured.contains(role.toUpperCase(Locale.ROOT)));
    }

    public TokenRefreshResponse refresh(RefreshTokenRequest request) {
        return refreshTokenService.rotateRefreshToken(request.getRefreshToken());
    }

    public void logout(String bearerToken, String rawRefreshToken) {
        if (rawRefreshToken != null && !rawRefreshToken.trim().isEmpty()) {
            refreshTokenService.revokeToken(rawRefreshToken.trim());
        }

        if (bearerToken != null && !bearerToken.trim().isEmpty()) {
            String jwt = bearerToken.startsWith("Bearer ") ? bearerToken.substring(7) : bearerToken;
            if (tokenProvider.validateToken(jwt)) {
                Date expiration = tokenProvider.getExpirationDateFromJWT(jwt);
                tokenRevocationService.revokeToken(jwt, expiration);
            }
        }
        log.info("User logged out and tokens invalidated");
    }
}
