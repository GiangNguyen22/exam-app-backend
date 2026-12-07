package com.android.app.exam_app_backend.service;

import com.android.app.exam_app_backend.common.constants.AppConstants;
import com.android.app.exam_app_backend.common.constants.AuditMessages;
import com.android.app.exam_app_backend.entity.Exam;
import com.android.app.exam_app_backend.entity.ExamRelease;
import com.android.app.exam_app_backend.entity.ExamResult;
import com.android.app.exam_app_backend.entity.ProctoringEvent;
import com.android.app.exam_app_backend.entity.User;
import com.android.app.exam_app_backend.entity.enums.AuditResult;
import com.android.app.exam_app_backend.entity.enums.ExamResultStatus;
import com.android.app.exam_app_backend.entity.enums.ReleaseStatus;
import com.android.app.exam_app_backend.entity.enums.SecurityEventType;
import com.android.app.exam_app_backend.exception.ResourceNotFoundException;
import com.android.app.exam_app_backend.payload.ProctorAlertResponse;
import com.android.app.exam_app_backend.payload.ProctoringEventRequest;
import com.android.app.exam_app_backend.payload.ProctoringEventResponse;
import com.android.app.exam_app_backend.payload.ProctoringSummaryResponse;
import com.android.app.exam_app_backend.repository.ExamReleaseRepository;
import com.android.app.exam_app_backend.repository.ExamRepository;
import com.android.app.exam_app_backend.repository.ExamResultRepository;
import com.android.app.exam_app_backend.repository.ProctoringEventRepository;
import com.android.app.exam_app_backend.repository.UserRepository;
import com.android.app.exam_app_backend.security.PermissionConstants;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Service
public class ProctoringEventService {

    public static final String TOPIC_MONITOR_FORMAT = "/topic/exam/%d/monitor";
    public static final String QUEUE_STUDENT_ALERTS_FORMAT = "/queue/student/%d/alerts";

    private static final int RISK_SCORE_DEVICE_MISMATCH = 60;
    private static final int RISK_SCORE_SCREENSHOT = 45;
    private static final int RISK_SCORE_SPLIT_SCREEN = 35;
    private static final int RISK_SCORE_KIOSK_EXITED = 30;
    private static final int RISK_SCORE_APP_BACKGROUND = 20;
    private static final int RISK_SCORE_CONNECTION_LOST = 10;
    private static final int RISK_SCORE_MAX = 100;
    private static final int MAX_CACHED_ALERTS_PER_STUDENT = 20;

    private final ProctoringEventRepository repository;
    private final ExamRepository examRepository;
    private final UserRepository userRepository;
    private final AuditLogService auditLogService;
    private final ExamReleaseRepository examReleaseRepository;
    private final ExamResultRepository examResultRepository;
    private final ObjectProvider<SimpMessagingTemplate> messagingTemplateProvider;

    private final Map<String, Deque<ProctorAlertResponse>> recentAlertsByExamStudent = new ConcurrentHashMap<>();

    private static final List<String> ALERT_EVENT_TYPES = List.of(
            SecurityEventType.APP_BACKGROUND.name(),
            "FOCUS_LOST",
            SecurityEventType.SCREENSHOT_ATTEMPT.name(),
            "SCREENSHOT",
            SecurityEventType.SPLIT_SCREEN_DETECTED.name(),
            "SPLIT_SCREEN",
            SecurityEventType.CONNECTION_LOST.name(),
            SecurityEventType.DEVICE_MISMATCH_DETECTED.name(),
            SecurityEventType.KIOSK_EXITED.name()
    );
    private static final long ALERT_WINDOW_SECONDS = 120;

    @Autowired
    public ProctoringEventService(ProctoringEventRepository repository,
                                  ExamRepository examRepository,
                                  UserRepository userRepository,
                                  AuditLogService auditLogService,
                                  ExamReleaseRepository examReleaseRepository,
                                  ExamResultRepository examResultRepository,
                                  ObjectProvider<SimpMessagingTemplate> messagingTemplateProvider) {
        this.repository = repository;
        this.examRepository = examRepository;
        this.userRepository = userRepository;
        this.auditLogService = auditLogService;
        this.examReleaseRepository = examReleaseRepository;
        this.examResultRepository = examResultRepository;
        this.messagingTemplateProvider = messagingTemplateProvider;
    }

    @Transactional
    public ProctoringEventResponse create(Long examId, Long studentId, ProctoringEventRequest request) {
        return create(examId, studentId, request, null);
    }

    @Transactional
    public ProctoringEventResponse create(Long examId, Long studentId, ProctoringEventRequest request, String deviceId) {
        if (request == null || request.getEventType() == null || request.getEventType().trim().isEmpty()) {
            throw new IllegalArgumentException("eventType is required");
        }
        SecurityEventType normalizedType = SecurityEventType.fromString(request.getEventType());
        if (normalizedType == null) {
            throw new IllegalArgumentException("Invalid eventType: " + request.getEventType());
        }
        String eventType = normalizedType.name();

        Exam exam = examRepository.findById(examId)
                .orElseThrow(() -> new ResourceNotFoundException("Exam not found: " + examId));
        User student = userRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found: " + studentId));

        String normalizedDeviceId = deviceId == null ? null : deviceId.trim();
        ExamResult activeAttempt = examResultRepository.findByStudentIdAndExamIdOrderByAttemptNumberAsc(studentId, examId)
                .stream()
                .filter(r -> r.getStatus() == ExamResultStatus.DOING)
                .findFirst()
                .orElse(null);
        if (activeAttempt != null && activeAttempt.getBoundDeviceId() != null && !activeAttempt.getBoundDeviceId().isBlank()) {
            if (normalizedDeviceId == null || !activeAttempt.getBoundDeviceId().equals(normalizedDeviceId)) {
                auditLogService.logSecurityAlert(
                        studentId,
                        AuditLogService.ACTION_DEVICE_MISMATCH,
                        AppConstants.RESOURCE_EXAM,
                        examId,
                        AuditResult.deny,
                        "Từ chối sự kiện giám sát từ thiết bị lạ: " + AuditMessages.displayName(student.getUsername())
                                + " trong đề thi " + AuditMessages.quote(exam.getTitle()),
                        "Proctoring event rejected due to device mismatch on exam " + examId,
                        AuditMessages.meta("examId", examId, "examTitle", exam.getTitle(), "studentId", studentId)
                );
                throw new AccessDeniedException(AppConstants.ERR_DEVICE_MISMATCH);
            }
        }

        ProctoringEvent event = new ProctoringEvent();
        event.setExam(exam);
        event.setStudent(student);
        event.setEventType(eventType);
        event.setDetails(request.getDetails());
        event = repository.saveAndFlush(event);

        List<ProctoringEvent> studentEvents = repository.findByExamIdAndStudentIdOrderByCreatedAtDesc(examId, studentId);
        int riskScore = calculateCheatRiskScore(studentEvents);
        String riskLevel = resolveRiskLevel(riskScore);

        ProctoringEventResponse response = toResponse(event, riskScore, riskLevel);
        broadcastMonitorEvent(exam, response);
        return response;
    }

    @Transactional(readOnly = true)
    public List<ProctoringEventResponse> getEvents(Long examId, Authentication authentication) {
        verifyProctoringReadAccess(examId, authentication);
        return repository.findByExamIdOrderByCreatedAtDesc(examId).stream()
                .map(evt -> toResponse(evt, null, null))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<ProctoringEventResponse> getStudentEvents(Long examId, Long studentId, Authentication authentication) {
        verifyProctoringReadAccess(examId, authentication);
        List<ProctoringEvent> events = repository.findByExamIdAndStudentIdOrderByCreatedAtDesc(examId, studentId);
        int riskScore = calculateCheatRiskScore(events);
        String riskLevel = resolveRiskLevel(riskScore);
        return events.stream()
                .map(evt -> toResponse(evt, riskScore, riskLevel))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public ProctoringSummaryResponse getSummary(Long examId, Authentication authentication) {
        verifyProctoringReadAccess(examId, authentication);
        List<ProctoringEvent> allExamEvents = repository.findByExamIdOrderByCreatedAtDesc(examId);
        Map<Long, List<ProctoringEvent>> eventsByStudent = allExamEvents.stream()
                .collect(Collectors.groupingBy(e -> e.getStudent().getId()));
        List<ProctoringEvent> latestEvents = repository.findLatestPerStudentByExamId(examId);
        LocalDateTime alertThreshold = LocalDateTime.now().minusSeconds(ALERT_WINDOW_SECONDS);

        List<ProctoringSummaryResponse.StudentProctoringStatus> statuses = latestEvents.stream()
                .map(event -> {
                    User student = event.getStudent();
                    List<ProctoringEvent> studentEvents = eventsByStudent.getOrDefault(student.getId(), List.of(event));
                    int riskScore = calculateCheatRiskScore(studentEvents);
                    long violationCount = countViolations(studentEvents);
                    boolean hasAlert = (ALERT_EVENT_TYPES.contains(event.getEventType())
                            && event.getCreatedAt().isAfter(alertThreshold)) || riskScore >= 40;
                    String alertLabel = hasAlert ? getAlertLabel(event.getEventType()) : null;
                    return ProctoringSummaryResponse.StudentProctoringStatus.builder()
                            .studentId(student.getId())
                            .studentName(student.getFullName())
                            .username(student.getUsername())
                            .latestEventType(event.getEventType())
                            .latestDetails(event.getDetails())
                            .latestEventAt(event.getCreatedAt().toString())
                            .hasAlert(hasAlert)
                            .alertLabel(alertLabel)
                            .cheatRiskScore(riskScore)
                            .violationCount(violationCount)
                            .riskLevel(resolveRiskLevel(riskScore))
                            .build();
                })
                .sorted(Comparator
                        .comparing(ProctoringSummaryResponse.StudentProctoringStatus::getCheatRiskScore, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .reversed()
                        .thenComparing(ProctoringSummaryResponse.StudentProctoringStatus::getHasAlert, Comparator.reverseOrder()))
                .collect(Collectors.toList());

        return ProctoringSummaryResponse.builder().students(statuses).build();
    }

    @Transactional
    public ProctorAlertResponse sendAlertToStudent(Long examId,
                                                   Long studentId,
                                                   String message,
                                                   String severity,
                                                   Authentication authentication) {
        verifyProctoringReadAccess(examId, authentication);
        if (message == null || message.trim().isEmpty()) {
            throw new IllegalArgumentException("Nội dung cảnh báo không được để trống.");
        }
        User actor = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + authentication.getName()));
        User student = userRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student not found: " + studentId));

        String resolvedSeverity = (severity == null || severity.trim().isEmpty())
                ? "WARNING"
                : severity.trim().toUpperCase();

        ProctorAlertResponse alert = ProctorAlertResponse.builder()
                .examId(examId)
                .studentId(student.getId())
                .studentName(student.getFullName())
                .senderUsername(actor.getUsername())
                .message(message.trim())
                .severity(resolvedSeverity)
                .sentAt(LocalDateTime.now())
                .build();

        cacheStudentAlert(examId, student.getId(), alert);

        SimpMessagingTemplate template = messagingTemplateProvider != null ? messagingTemplateProvider.getIfAvailable() : null;
        if (template != null) {
            template.convertAndSend(String.format(QUEUE_STUDENT_ALERTS_FORMAT, student.getId()), alert);
        }

        auditLogService.log(
                actor,
                AuditLogService.ACTION_PROCTOR_ALERT_SENT,
                AppConstants.RESOURCE_EXAM,
                examId,
                AuditResult.allow,
                "Gửi cảnh báo giám thị (mức " + resolvedSeverity + ") tới sinh viên "
                        + AuditMessages.quote(student.getFullName() != null ? student.getFullName() : student.getUsername()),
                null,
                AuditMessages.meta("examId", examId, "studentId", student.getId(), "severity", resolvedSeverity)
        );
        return alert;
    }

    @Transactional(readOnly = true)
    public List<ProctorAlertResponse> getMyAlerts(Long examId, Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new AccessDeniedException(AppConstants.ERR_UNAUTHORIZED);
        }
        User student = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + authentication.getName()));
        Deque<ProctorAlertResponse> deque = recentAlertsByExamStudent.get(buildAlertKey(examId, student.getId()));
        if (deque == null || deque.isEmpty()) {
            return Collections.emptyList();
        }
        synchronized (deque) {
            return new ArrayList<>(deque);
        }
    }

    @Transactional(readOnly = true)
    public void verifyMonitorSubscriptionAccess(Long targetId, Authentication authentication) {
        if (examRepository.existsById(targetId)) {
            verifyProctoringReadAccess(targetId, authentication);
            return;
        }
        ExamRelease release = examReleaseRepository.findByIdWithDetails(targetId)
                .orElseThrow(() -> new AccessDeniedException("Không tìm thấy phiên giám sát: " + targetId));
        verifyProctoringReadAccess(release.getExamVersion().getExam().getId(), authentication);
    }

    @Transactional(readOnly = true)
    public void verifyStudentAlertSubscriptionAccess(Long targetStudentId, Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new AccessDeniedException(AppConstants.ERR_UNAUTHORIZED);
        }
        User actor = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + authentication.getName()));
        boolean isAdmin = authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equalsIgnoreCase(a.getAuthority()) || "ADMIN".equalsIgnoreCase(a.getAuthority()));
        if (!isAdmin && !actor.getId().equals(targetStudentId)) {
            auditLogService.logSecurityAlert(
                    actor.getId(),
                    AuditLogService.ACTION_UNAUTHORIZED_ACCESS,
                    AppConstants.RESOURCE_USER,
                    targetStudentId,
                    AuditResult.deny,
                    "Từ chối: " + AuditMessages.displayName(actor.getUsername())
                            + " đăng ký kênh cảnh báo của thí sinh khác (ID " + targetStudentId + ")",
                    "Unauthorized WebSocket subscription to student alerts target=" + targetStudentId,
                    AuditMessages.meta("targetStudentId", targetStudentId)
            );
            throw new AccessDeniedException("Không được phép đăng ký kênh cảnh báo của thí sinh khác.");
        }
    }

    public static int calculateCheatRiskScore(List<ProctoringEvent> events) {
        if (events == null || events.isEmpty()) {
            return 0;
        }
        int totalScore = 0;
        for (ProctoringEvent event : events) {
            SecurityEventType type = SecurityEventType.fromString(event.getEventType());
            if (type == null) {
                continue;
            }
            switch (type) {
                case DEVICE_MISMATCH_DETECTED:
                    totalScore += RISK_SCORE_DEVICE_MISMATCH;
                    break;
                case SCREENSHOT_ATTEMPT:
                    totalScore += RISK_SCORE_SCREENSHOT;
                    break;
                case SPLIT_SCREEN_DETECTED:
                    totalScore += RISK_SCORE_SPLIT_SCREEN;
                    break;
                case KIOSK_EXITED:
                    totalScore += RISK_SCORE_KIOSK_EXITED;
                    break;
                case APP_BACKGROUND:
                    totalScore += RISK_SCORE_APP_BACKGROUND;
                    break;
                case CONNECTION_LOST:
                    totalScore += RISK_SCORE_CONNECTION_LOST;
                    break;
                case APP_FOREGROUND:
                case CONNECTION_RESTORED:
                default:
                    break;
            }
        }
        return Math.min(RISK_SCORE_MAX, totalScore);
    }

    public static String resolveRiskLevel(int score) {
        if (score >= 75) {
            return "CRITICAL";
        }
        if (score >= 40) {
            return "HIGH";
        }
        if (score >= 20) {
            return "MEDIUM";
        }
        return "LOW";
    }

    private long countViolations(List<ProctoringEvent> events) {
        return events.stream()
                .filter(e -> ALERT_EVENT_TYPES.contains(e.getEventType()))
                .count();
    }

    private void broadcastMonitorEvent(Exam exam, ProctoringEventResponse response) {
        SimpMessagingTemplate template = messagingTemplateProvider != null ? messagingTemplateProvider.getIfAvailable() : null;
        if (template == null) {
            return;
        }
        Set<Long> releaseIds = new LinkedHashSet<>();
        if (exam.getCurrentVersion() != null) {
            List<ExamRelease> releases = examReleaseRepository.findByExamVersionId(exam.getCurrentVersion().getId());
            for (ExamRelease release : releases) {
                if (release.getStatus() == ReleaseStatus.RELEASED || release.getStatus() == ReleaseStatus.SCHEDULED) {
                    releaseIds.add(release.getId());
                }
            }
        }
        template.convertAndSend(String.format(TOPIC_MONITOR_FORMAT, exam.getId()), response);
        for (Long releaseId : releaseIds) {
            if (!releaseId.equals(exam.getId())) {
                template.convertAndSend(String.format(TOPIC_MONITOR_FORMAT, releaseId), response);
            }
        }
    }

    private void cacheStudentAlert(Long examId, Long studentId, ProctorAlertResponse alert) {
        String key = buildAlertKey(examId, studentId);
        Deque<ProctorAlertResponse> deque = recentAlertsByExamStudent.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (deque) {
            deque.addFirst(alert);
            while (deque.size() > MAX_CACHED_ALERTS_PER_STUDENT) {
                deque.removeLast();
            }
        }
    }

    private static String buildAlertKey(Long examId, Long studentId) {
        return examId + ":" + studentId;
    }

    private void verifyProctoringReadAccess(Long examId, Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            throw new AccessDeniedException("Authentication required");
        }
        Exam exam = examRepository.findById(examId)
                .orElseThrow(() -> new ResourceNotFoundException("Exam not found: " + examId));
        User actor = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + authentication.getName()));

        boolean hasPrivilegedAccess = authentication.getAuthorities().stream().anyMatch(a -> {
            String auth = a.getAuthority();
            return "ROLE_ADMIN".equalsIgnoreCase(auth)
                    || "ADMIN".equalsIgnoreCase(auth)
                    || "ROLE_APPROVER".equalsIgnoreCase(auth)
                    || "APPROVER".equalsIgnoreCase(auth)
                    || PermissionConstants.EXAM_REVIEW.equals(auth)
                    || PermissionConstants.EXAM_APPROVE.equals(auth)
                    || PermissionConstants.EXAM_REJECT.equals(auth);
        });
        boolean isOwner = exam.getCreatedBy() != null && exam.getCreatedBy().getId().equals(actor.getId());

        if (!hasPrivilegedAccess && !isOwner) {
            auditLogService.logSecurityAlert(
                    actor.getId(),
                    AuditLogService.ACTION_UNAUTHORIZED_ACCESS,
                    "exam",
                    examId,
                    AuditResult.deny,
                    AuditMessages.examDenied(actor.getUsername(), "xem dữ liệu giám sát của", exam.getTitle()),
                    "Unauthorized access to proctoring events for exam " + examId,
                    AuditMessages.meta("examId", examId, "examTitle", exam.getTitle())
            );
            throw new AccessDeniedException("Bạn không có quyền xem dữ liệu giám sát của đề thi này.");
        }
    }

    private String getAlertLabel(String eventType) {
        SecurityEventType type = SecurityEventType.fromString(eventType);
        if (type != null) {
            switch (type) {
                case APP_BACKGROUND: return "Rời khỏi ứng dụng";
                case APP_FOREGROUND: return "Quay lại ứng dụng";
                case SCREENSHOT_ATTEMPT: return "Chụp màn hình";
                case SPLIT_SCREEN_DETECTED: return "Chia đôi màn hình";
                case CONNECTION_LOST: return "Mất kết nối";
                case CONNECTION_RESTORED: return "Khôi phục kết nối";
                case DEVICE_MISMATCH_DETECTED: return "Truy cập từ thiết bị khác";
                case KIOSK_EXITED: return "Thoát chế độ khóa màn hình thi";
            }
        }
        return eventType;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordDeviceMismatchAlert(Long examId, Long studentId, String details) {
        Exam exam = examRepository.findById(examId).orElse(null);
        User student = userRepository.findById(studentId).orElse(null);
        if (exam == null || student == null) {
            return;
        }
        ProctoringEvent event = new ProctoringEvent();
        event.setExam(exam);
        event.setStudent(student);
        event.setEventType(SecurityEventType.DEVICE_MISMATCH_DETECTED.name());
        event.setDetails(details);
        event = repository.saveAndFlush(event);

        List<ProctoringEvent> studentEvents = repository.findByExamIdAndStudentIdOrderByCreatedAtDesc(examId, studentId);
        int riskScore = calculateCheatRiskScore(studentEvents);
        String riskLevel = resolveRiskLevel(riskScore);
        broadcastMonitorEvent(exam, toResponse(event, riskScore, riskLevel));
    }

    private ProctoringEventResponse toResponse(ProctoringEvent event, Integer cheatRiskScore, String riskLevel) {
        User student = event.getStudent();
        return ProctoringEventResponse.builder()
                .id(event.getId())
                .examId(event.getExam().getId())
                .studentId(student.getId())
                .studentName(student.getFullName())
                .username(student.getUsername())
                .eventType(event.getEventType())
                .details(event.getDetails())
                .createdAt(event.getCreatedAt())
                .cheatRiskScore(cheatRiskScore)
                .riskLevel(riskLevel)
                .build();
    }
}
