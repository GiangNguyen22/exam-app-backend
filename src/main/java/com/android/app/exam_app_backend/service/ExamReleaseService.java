package com.android.app.exam_app_backend.service;

import com.android.app.exam_app_backend.common.constants.AppConstants;
import com.android.app.exam_app_backend.common.constants.AuditMessages;
import com.android.app.exam_app_backend.entity.Exam;
import com.android.app.exam_app_backend.entity.ExamRelease;
import com.android.app.exam_app_backend.entity.ExamResult;
import com.android.app.exam_app_backend.entity.ExamVersion;
import com.android.app.exam_app_backend.entity.StudentGroup;
import com.android.app.exam_app_backend.entity.StudentGroupMember;
import com.android.app.exam_app_backend.entity.User;
import com.android.app.exam_app_backend.entity.enums.AuditResult;
import com.android.app.exam_app_backend.entity.enums.ExamResultStatus;
import com.android.app.exam_app_backend.entity.enums.ExamStatus;
import com.android.app.exam_app_backend.entity.enums.ReleaseStatus;
import com.android.app.exam_app_backend.exception.ResourceNotFoundException;
import com.android.app.exam_app_backend.payload.ExamReleaseRequest;
import com.android.app.exam_app_backend.payload.ExamReleaseResponse;
import com.android.app.exam_app_backend.repository.ExamQuestionRepository;
import com.android.app.exam_app_backend.repository.ExamReleaseRepository;
import com.android.app.exam_app_backend.repository.ExamRepository;
import com.android.app.exam_app_backend.repository.ExamResultRepository;
import com.android.app.exam_app_backend.repository.ExamVersionRepository;
import com.android.app.exam_app_backend.repository.StudentGroupMemberRepository;
import com.android.app.exam_app_backend.repository.StudentGroupRepository;
import com.android.app.exam_app_backend.repository.UserRepository;
import com.android.app.exam_app_backend.security.PermissionConstants;
import com.android.app.exam_app_backend.security.annotation.RequireAnyPermission;
import com.android.app.exam_app_backend.security.annotation.RequirePermission;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class ExamReleaseService {

    private static final int MIN_REVOKE_REASON_LENGTH = 5;

    private final ExamRepository examRepository;
    private final ExamVersionRepository examVersionRepository;
    private final ExamReleaseRepository examReleaseRepository;
    private final ExamQuestionRepository examQuestionRepository;
    private final ExamResultRepository examResultRepository;
    private final StudentGroupRepository studentGroupRepository;
    private final StudentGroupMemberRepository studentGroupMemberRepository;
    private final UserRepository userRepository;
    private final ExamIntegrityService examIntegrityService;
    private final AuditLogService auditLogService;

    public ExamReleaseService(ExamRepository examRepository,
                              ExamVersionRepository examVersionRepository,
                              ExamReleaseRepository examReleaseRepository,
                              ExamQuestionRepository examQuestionRepository,
                              ExamResultRepository examResultRepository,
                              StudentGroupRepository studentGroupRepository,
                              StudentGroupMemberRepository studentGroupMemberRepository,
                              UserRepository userRepository,
                              ExamIntegrityService examIntegrityService,
                              AuditLogService auditLogService) {
        this.examRepository = examRepository;
        this.examVersionRepository = examVersionRepository;
        this.examReleaseRepository = examReleaseRepository;
        this.examQuestionRepository = examQuestionRepository;
        this.examResultRepository = examResultRepository;
        this.studentGroupRepository = studentGroupRepository;
        this.studentGroupMemberRepository = studentGroupMemberRepository;
        this.userRepository = userRepository;
        this.examIntegrityService = examIntegrityService;
        this.auditLogService = auditLogService;
    }

    @Transactional
    @RequirePermission(PermissionConstants.EXAM_RELEASE)
    public List<ExamReleaseResponse> releaseExam(Long examId,
                                                 ExamReleaseRequest request,
                                                 Authentication authentication) {
        Exam exam = findExamOrThrow(examId);
        User actor = findUserOrThrow(authentication.getName());
        verifyExamOwnership(exam, actor, PermissionConstants.EXAM_RELEASE);

        ExamVersion currentVersion = exam.getCurrentVersion();
        if (currentVersion == null) {
            throw new IllegalStateException("Đề thi chưa có phiên bản để phát hành.");
        }
        if (currentVersion.getStatus() == ExamStatus.REVOKED) {
            throw new IllegalStateException("Phiên bản đề thi đã bị thu hồi, không thể phát hành lại.");
        }
        if (currentVersion.getStatus() != ExamStatus.APPROVED
                && currentVersion.getStatus() != ExamStatus.SCHEDULED
                && currentVersion.getStatus() != ExamStatus.RELEASED) {
            throw new IllegalStateException("Chỉ có thể phát hành đề thi đã được phê duyệt (APPROVED). Trạng thái hiện tại: " + currentVersion.getStatus());
        }
        if (examQuestionRepository.findByExamIdOrderByOrderIndexAsc(examId).isEmpty()) {
            throw new IllegalStateException("Không thể phát hành đề thi chưa có câu hỏi.");
        }

        // Bắt buộc kiểm tra chữ ký toàn vẹn HMAC-SHA256 trước khi phát hành
        examIntegrityService.verifyExamVersion(exam, currentVersion, actor);

        List<Long> targetGroupIds = resolveTargetGroupIds(exam, request);
        List<StudentGroup> targetGroups = loadAndValidateGroups(targetGroupIds);

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime startTime = resolveStartTime(exam, request, now);
        LocalDateTime endTime = resolveEndTime(exam, request, startTime);
        if (!endTime.isAfter(startTime)) {
            throw new IllegalArgumentException("Thời gian kết thúc phát hành phải sau thời gian bắt đầu.");
        }

        ReleaseStatus initialStatus = startTime.isAfter(now) ? ReleaseStatus.SCHEDULED : ReleaseStatus.RELEASED;
        List<ExamRelease> createdReleases = new ArrayList<>();

        for (StudentGroup group : targetGroups) {
            boolean hasActiveRelease = examReleaseRepository
                    .findByExamVersionIdAndStudentGroupIdAndStatusIn(
                            currentVersion.getId(),
                            group.getId(),
                            List.of(ReleaseStatus.SCHEDULED, ReleaseStatus.RELEASED)
                    )
                    .stream()
                    .anyMatch(existing -> !now.isAfter(existing.getEndTime()));

            if (hasActiveRelease) {
                throw new IllegalStateException("Nhóm '" + group.getName() + "' đã có đợt phát hành đang hoạt động cho phiên bản v" + currentVersion.getVersionNo());
            }

            ExamRelease release = ExamRelease.builder()
                    .examVersion(currentVersion)
                    .studentGroup(group)
                    .startTime(startTime)
                    .endTime(endTime)
                    .status(initialStatus)
                    .releasedBy(actor)
                    .releasedAt(now)
                    .build();
            createdReleases.add(examReleaseRepository.save(release));

            if (exam.getGroups() != null) {
                exam.getGroups().add(group);
            }
        }

        if (initialStatus == ReleaseStatus.RELEASED) {
            currentVersion.setStatus(ExamStatus.RELEASED);
        } else if (currentVersion.getStatus() == ExamStatus.APPROVED) {
            currentVersion.setStatus(ExamStatus.SCHEDULED);
        }
        examVersionRepository.save(currentVersion);
        examRepository.save(exam);

        for (ExamRelease release : createdReleases) {
            auditLogService.log(
                    actor,
                    AuditLogService.ACTION_RELEASE_EXAM,
                    AppConstants.RESOURCE_EXAM_RELEASE,
                    release.getId(),
                    AuditResult.allow,
                    AuditMessages.examAction("Phát hành", exam.getTitle(), currentVersion.getVersionNo())
                            + " cho nhóm " + AuditMessages.quote(release.getStudentGroup().getName())
                            + " (" + AuditMessages.timeWindow(startTime, endTime) + ")",
                    null,
                    AuditMessages.meta("examId", exam.getId(), "examTitle", exam.getTitle(),
                            "versionNo", currentVersion.getVersionNo(),
                            "groupId", release.getStudentGroup().getId(),
                            "groupName", release.getStudentGroup().getName(),
                            "startTime", String.valueOf(startTime), "endTime", String.valueOf(endTime))
            );
        }

        return createdReleases.stream()
                .map(r -> toResponse(r, null))
                .collect(Collectors.toList());
    }

    @Transactional
    @RequirePermission(PermissionConstants.EXAM_REVOKE)
    public ExamReleaseResponse revokeRelease(Long releaseId,
                                             String reason,
                                             Authentication authentication) {
        ExamRelease release = examReleaseRepository.findByIdWithDetails(releaseId)
                .orElseThrow(() -> new ResourceNotFoundException("Exam release not found: " + releaseId));
        Exam exam = release.getExamVersion().getExam();
        User actor = findUserOrThrow(authentication.getName());
        verifyExamOwnership(exam, actor, PermissionConstants.EXAM_REVOKE);

        String validatedReason = validateRevokeReason(reason);
        if (release.getStatus() == ReleaseStatus.REVOKED) {
            throw new IllegalStateException("Đợt phát hành này đã bị thu hồi trước đó.");
        }

        LocalDateTime now = LocalDateTime.now();
        release.setStatus(ReleaseStatus.REVOKED);
        release.setRevokedBy(actor);
        release.setRevokedAt(now);
        release.setRevokeReason(validatedReason);
        examReleaseRepository.save(release);

        int cancelledCount = cancelActiveAttemptsForRevokedGroup(exam.getId(), release.getStudentGroup().getId(), now);

        ExamVersion version = release.getExamVersion();
        boolean anyOtherActive = examReleaseRepository.findByExamVersionId(version.getId()).stream()
                .anyMatch(r -> !r.getId().equals(release.getId()) && r.getStatus().isActive());
        if (!anyOtherActive) {
            version.setStatus(ExamStatus.REVOKED);
            version.setNotes("Thu hồi: " + validatedReason);
            examVersionRepository.save(version);
        }

        auditLogService.log(
                actor,
                AuditLogService.ACTION_REVOKE_EXAM,
                AppConstants.RESOURCE_EXAM_RELEASE,
                release.getId(),
                AuditResult.allow,
                "Thu hồi đợt phát hành đề thi " + AuditMessages.quote(exam.getTitle())
                        + " của nhóm " + AuditMessages.quote(release.getStudentGroup().getName())
                        + ", hủy " + cancelledCount + " lượt làm bài đang diễn ra",
                validatedReason,
                AuditMessages.meta("releaseId", release.getId(), "examId", exam.getId(),
                        "examTitle", exam.getTitle(), "groupId", release.getStudentGroup().getId(),
                        "groupName", release.getStudentGroup().getName(), "cancelledAttempts", cancelledCount)
        );

        return toResponse(release, cancelledCount);
    }

    @Transactional
    @RequirePermission(PermissionConstants.EXAM_REVOKE)
    public List<ExamReleaseResponse> revokeExamReleases(Long examId,
                                                          String reason,
                                                          Authentication authentication) {
        Exam exam = findExamOrThrow(examId);
        User actor = findUserOrThrow(authentication.getName());
        verifyExamOwnership(exam, actor, PermissionConstants.EXAM_REVOKE);

        String validatedReason = validateRevokeReason(reason);
        ExamVersion currentVersion = exam.getCurrentVersion();
        if (currentVersion != null && currentVersion.getStatus() == ExamStatus.REVOKED) {
            throw new IllegalStateException("Đề thi này đã bị thu hồi trước đó.");
        }

        LocalDateTime now = LocalDateTime.now();
        List<ExamRelease> activeReleases = examReleaseRepository.findByExamIdWithDetails(examId).stream()
                .filter(r -> r.getStatus().isActive())
                .collect(Collectors.toList());

        if (activeReleases.isEmpty() && (currentVersion == null || currentVersion.getStatus() != ExamStatus.APPROVED)) {
            throw new IllegalStateException("Không có đợt phát hành đang hoạt động để thu hồi.");
        }

        for (ExamRelease release : activeReleases) {
            release.setStatus(ReleaseStatus.REVOKED);
            release.setRevokedBy(actor);
            release.setRevokedAt(now);
            release.setRevokeReason(validatedReason);
            examReleaseRepository.save(release);
        }

        List<ExamResult> doingAttempts = examResultRepository.findByExamIdAndStatus(examId, ExamResultStatus.DOING);
        for (ExamResult attempt : doingAttempts) {
            attempt.setStatus(ExamResultStatus.CANCELLED);
            attempt.setSubmittedAt(now);
        }
        if (!doingAttempts.isEmpty()) {
            examResultRepository.saveAll(doingAttempts);
        }

        if (currentVersion != null) {
            currentVersion.setStatus(ExamStatus.REVOKED);
            currentVersion.setNotes("Thu hồi khẩn cấp: " + validatedReason);
            examVersionRepository.save(currentVersion);
        }

        auditLogService.log(
                actor,
                AuditLogService.ACTION_REVOKE_EXAM,
                AppConstants.RESOURCE_EXAM,
                exam.getId(),
                AuditResult.allow,
                "Thu hồi khẩn cấp đề thi " + AuditMessages.quote(exam.getTitle()) + ": "
                        + activeReleases.size() + " đợt phát hành bị thu hồi, hủy "
                        + doingAttempts.size() + " lượt làm bài đang diễn ra",
                validatedReason,
                AuditMessages.meta("examId", exam.getId(), "examTitle", exam.getTitle(),
                        "revokedReleases", activeReleases.size(), "cancelledAttempts", doingAttempts.size())
        );

        int cancelledCount = doingAttempts.size();
        return activeReleases.stream()
                .map(r -> toResponse(r, cancelledCount))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    @RequireAnyPermission({
            PermissionConstants.EXAM_RELEASE,
            PermissionConstants.EXAM_REVOKE,
            PermissionConstants.EXAM_CREATE,
            PermissionConstants.EXAM_REVIEW
    })
    public List<ExamReleaseResponse> getReleasesByExam(Long examId, Authentication authentication) {
        Exam exam = findExamOrThrow(examId);
        User user = findUserOrThrow(authentication.getName());
        boolean canReviewAll = hasRole(authentication, "ROLE_ADMIN")
                || authentication.getAuthorities().stream().anyMatch(a -> PermissionConstants.EXAM_REVIEW.equals(a.getAuthority()));
        if (!canReviewAll) {
            verifyExamOwnership(exam, user, PermissionConstants.EXAM_RELEASE);
        }
        return examReleaseRepository.findByExamIdWithDetails(examId).stream()
                .map(r -> toResponse(r, null))
                .collect(Collectors.toList());
    }

    @Scheduled(fixedDelayString = "${app.exam.release-sync-delay-ms:30000}")
    @Transactional
    public void syncScheduledAndExpiredReleases() {
        LocalDateTime now = LocalDateTime.now();
        List<ExamRelease> activeReleases = examReleaseRepository.findByStatusIn(
                List.of(ReleaseStatus.SCHEDULED, ReleaseStatus.RELEASED));

        for (ExamRelease release : activeReleases) {
            if (now.isAfter(release.getEndTime())) {
                release.setStatus(ReleaseStatus.CLOSED);
                examReleaseRepository.save(release);
            } else if (release.getStatus() == ReleaseStatus.SCHEDULED && !now.isBefore(release.getStartTime())) {
                release.setStatus(ReleaseStatus.RELEASED);
                examReleaseRepository.save(release);
                ExamVersion version = release.getExamVersion();
                if (version != null && (version.getStatus() == ExamStatus.SCHEDULED || version.getStatus() == ExamStatus.APPROVED)) {
                    version.setStatus(ExamStatus.RELEASED);
                    examVersionRepository.save(version);
                }
            }
        }
    }

    private int cancelActiveAttemptsForRevokedGroup(Long examId, Long revokedGroupId, LocalDateTime now) {
        List<Long> groupMemberIds = studentGroupMemberRepository.findByGroupId(revokedGroupId).stream()
                .map(StudentGroupMember::getUser)
                .filter(u -> u != null && u.getId() != null)
                .map(User::getId)
                .distinct()
                .collect(Collectors.toList());
        if (groupMemberIds.isEmpty()) {
            return 0;
        }

        List<ExamResult> doingAttempts = examResultRepository
                .findByExamIdAndStatusAndStudentIdIn(examId, ExamResultStatus.DOING, groupMemberIds);
        if (doingAttempts.isEmpty()) {
            return 0;
        }

        List<ExamRelease> allReleasesForExam = examReleaseRepository.findByExamIdWithDetails(examId);
        Map<Long, Set<Long>> studentGroupIdsCache = new HashMap<>();
        List<ExamResult> toCancel = new ArrayList<>();

        for (ExamResult attempt : doingAttempts) {
            Long studentId = attempt.getStudent().getId();
            Set<Long> studentGroupIds = studentGroupIdsCache.computeIfAbsent(studentId,
                    id -> studentGroupMemberRepository.findByUserId(id).stream()
                            .map(m -> m.getGroup().getId())
                            .collect(Collectors.toSet()));

            boolean stillHasOtherActiveRelease = allReleasesForExam.stream()
                    .anyMatch(r -> r.getStatus().isActive()
                            && r.isWithinWindow(now)
                            && studentGroupIds.contains(r.getStudentGroup().getId()));

            if (!stillHasOtherActiveRelease) {
                attempt.setStatus(ExamResultStatus.CANCELLED);
                attempt.setSubmittedAt(now);
                toCancel.add(attempt);
            }
        }

        if (!toCancel.isEmpty()) {
            examResultRepository.saveAll(toCancel);
        }
        return toCancel.size();
    }

    private List<Long> resolveTargetGroupIds(Exam exam, ExamReleaseRequest request) {
        List<Long> requested = request != null ? request.resolveGroupIds() : List.of();
        if (!requested.isEmpty()) {
            return requested;
        }
        if (exam.getGroups() != null && !exam.getGroups().isEmpty()) {
            return exam.getGroups().stream().map(StudentGroup::getId).collect(Collectors.toList());
        }
        throw new IllegalArgumentException("Cần chỉ định ít nhất một lớp/nhóm thí sinh để phát hành đề thi.");
    }

    private List<StudentGroup> loadAndValidateGroups(List<Long> groupIds) {
        List<StudentGroup> groups = studentGroupRepository.findAllById(groupIds);
        Set<Long> foundIds = groups.stream().map(StudentGroup::getId).collect(Collectors.toSet());
        for (Long id : groupIds) {
            if (!foundIds.contains(id)) {
                throw new ResourceNotFoundException("StudentGroup not found: " + id);
            }
        }
        return groups;
    }

    private LocalDateTime resolveStartTime(Exam exam, ExamReleaseRequest request, LocalDateTime now) {
        if (request != null && request.getStartTime() != null) {
            return request.getStartTime();
        }
        return exam.getStartTime() != null ? exam.getStartTime() : now;
    }

    private LocalDateTime resolveEndTime(Exam exam, ExamReleaseRequest request, LocalDateTime startTime) {
        if (request != null && request.getEndTime() != null) {
            return request.getEndTime();
        }
        if (exam.getEndTime() != null && exam.getEndTime().isAfter(startTime)) {
            return exam.getEndTime();
        }
        int duration = exam.getDurationMinutes() != null && exam.getDurationMinutes() > 0
                ? exam.getDurationMinutes() : 60;
        return startTime.plusMinutes(duration);
    }

    private String validateRevokeReason(String reason) {
        if (reason == null || reason.trim().length() < MIN_REVOKE_REASON_LENGTH) {
            throw new IllegalArgumentException("Lý do thu hồi (reason) là bắt buộc và phải có tối thiểu " + MIN_REVOKE_REASON_LENGTH + " ký tự.");
        }
        return reason.trim();
    }

    private void verifyExamOwnership(Exam exam, User user, String action) {
        if (user == null) {
            throw new AccessDeniedException(AppConstants.ERR_UNAUTHORIZED);
        }
        boolean isAdmin = user.getUserRoles() != null && user.getUserRoles().stream()
                .anyMatch(ur -> ur.getRole() != null
                        && ("ADMIN".equalsIgnoreCase(ur.getRole().getName()) || "ROLE_ADMIN".equalsIgnoreCase(ur.getRole().getName())));
        if (isAdmin) {
            return;
        }
        boolean isOwner = exam.getCreatedBy() != null && exam.getCreatedBy().getId().equals(user.getId());
        if (!isOwner) {
            auditLogService.logSecurityAlert(
                    user.getId(),
                    AuditLogService.ACTION_UNAUTHORIZED_ACCESS,
                    AppConstants.RESOURCE_EXAM,
                    exam.getId(),
                    AuditResult.deny,
                    AuditMessages.examDenied(user.getUsername(), "thực hiện thao tác " + action + " trên", exam.getTitle()),
                    "Unauthorized " + action + " attempt on exam " + exam.getId(),
                    AuditMessages.meta("examId", exam.getId(), "examTitle", exam.getTitle(), "attemptedAction", action)
            );
            throw new AccessDeniedException(AppConstants.ERR_FORBIDDEN_OWNERSHIP);
        }
    }

    private boolean hasRole(Authentication authentication, String roleAuthority) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(a -> roleAuthority.equals(a.getAuthority()));
    }

    private Exam findExamOrThrow(Long examId) {
        return examRepository.findById(examId)
                .orElseThrow(() -> new ResourceNotFoundException("Exam not found: " + examId));
    }

    private User findUserOrThrow(String username) {
        return userRepository.findByUsername(username)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + username));
    }

    private ExamReleaseResponse toResponse(ExamRelease release, Integer cancelledAttemptsCount) {
        ExamVersion version = release.getExamVersion();
        Exam exam = version.getExam();
        StudentGroup group = release.getStudentGroup();
        User releasedBy = release.getReleasedBy();
        User revokedBy = release.getRevokedBy();

        return ExamReleaseResponse.builder()
                .id(release.getId())
                .examId(exam.getId())
                .examCode(exam.getCode())
                .examTitle(exam.getTitle())
                .examVersionId(version.getId())
                .versionNo(version.getVersionNo())
                .groupId(group.getId())
                .groupName(group.getName())
                .startTime(release.getStartTime())
                .endTime(release.getEndTime())
                .status(release.getStatus().name())
                .releasedByUsername(releasedBy != null ? releasedBy.getUsername() : null)
                .releasedByFullName(releasedBy != null ? releasedBy.getFullName() : null)
                .releasedAt(release.getReleasedAt())
                .revokedByUsername(revokedBy != null ? revokedBy.getUsername() : null)
                .revokedAt(release.getRevokedAt())
                .revokeReason(release.getRevokeReason())
                .cancelledAttemptsCount(cancelledAttemptsCount)
                .build();
    }
}
