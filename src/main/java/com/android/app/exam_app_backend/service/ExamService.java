package com.android.app.exam_app_backend.service;

import com.android.app.exam_app_backend.common.constants.AppConstants;
import com.android.app.exam_app_backend.common.constants.AuditMessages;
import com.android.app.exam_app_backend.entity.Answer;
import com.android.app.exam_app_backend.entity.Exam;
import com.android.app.exam_app_backend.entity.ExamQuestion;
import com.android.app.exam_app_backend.entity.ExamRelease;
import com.android.app.exam_app_backend.entity.ExamResult;
import com.android.app.exam_app_backend.entity.ExamVersion;
import com.android.app.exam_app_backend.entity.Question;
import com.android.app.exam_app_backend.entity.StudentResponse;
import com.android.app.exam_app_backend.entity.Subject;
import com.android.app.exam_app_backend.entity.Topic;
import com.android.app.exam_app_backend.entity.User;
import com.android.app.exam_app_backend.entity.enums.AuditResult;
import com.android.app.exam_app_backend.entity.enums.Difficulty;
import com.android.app.exam_app_backend.entity.enums.ExamResultStatus;
import com.android.app.exam_app_backend.entity.enums.ExamStatus;
import com.android.app.exam_app_backend.entity.enums.ReleaseStatus;
import com.android.app.exam_app_backend.exception.ResourceNotFoundException;
import com.android.app.exam_app_backend.payload.ExamCreateRequest;
import com.android.app.exam_app_backend.payload.ExamGenerateRequest;
import com.android.app.exam_app_backend.payload.ExamQuestionCreateRequest;
import com.android.app.exam_app_backend.payload.ExamQuestionResponse;
import com.android.app.exam_app_backend.payload.ExamResponse;
import com.android.app.exam_app_backend.payload.ExamSubmitRequest;
import com.android.app.exam_app_backend.payload.ExamUpdateRequest;
import com.android.app.exam_app_backend.payload.ExamVersionResponse;
import com.android.app.exam_app_backend.repository.AnswerRepository;
import com.android.app.exam_app_backend.repository.ExamQuestionRepository;
import com.android.app.exam_app_backend.repository.ExamReleaseRepository;
import com.android.app.exam_app_backend.repository.ExamRepository;
import com.android.app.exam_app_backend.repository.ExamResultRepository;
import com.android.app.exam_app_backend.repository.ExamVersionRepository;
import com.android.app.exam_app_backend.repository.QuestionRepository;
import com.android.app.exam_app_backend.repository.StudentResponseRepository;
import com.android.app.exam_app_backend.repository.SubjectRepository;
import com.android.app.exam_app_backend.repository.TopicRepository;
import com.android.app.exam_app_backend.repository.UserRepository;
import com.android.app.exam_app_backend.entity.StudentGroup;
import com.android.app.exam_app_backend.repository.StudentGroupMemberRepository;
import com.android.app.exam_app_backend.repository.StudentGroupRepository;
import com.android.app.exam_app_backend.security.PermissionConstants;
import com.android.app.exam_app_backend.security.annotation.RequireAnyPermission;
import com.android.app.exam_app_backend.security.annotation.RequirePermission;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class ExamService {

    private final ExamRepository examRepository;
    private final ExamQuestionRepository examQuestionRepository;
    private final ExamResultRepository examResultRepository;
    private final QuestionRepository questionRepository;
    private final AnswerRepository answerRepository;
    private final SubjectRepository subjectRepository;
    private final TopicRepository topicRepository;
    private final UserRepository userRepository;
    private final StudentResponseRepository studentResponseRepository;
    private final AuditLogService auditLogService;
    private final StudentGroupMemberRepository studentGroupMemberRepository;
    private final StudentGroupRepository studentGroupRepository;
    private final ExamVersionRepository examVersionRepository;
    private final ExamReleaseRepository examReleaseRepository;
    private final ExamIntegrityService examIntegrityService;
    private final ExamApprovalService examApprovalService;
    private final ObjectProvider<ProctoringEventService> proctoringEventServiceProvider;

    @Value("${app.security.device-binding.require-header:true}")
    private boolean requireDeviceIdHeader;

    public ExamService(ExamRepository examRepository,
                       ExamQuestionRepository examQuestionRepository,
                       ExamResultRepository examResultRepository,
                       QuestionRepository questionRepository,
                       AnswerRepository answerRepository,
                       SubjectRepository subjectRepository,
                       TopicRepository topicRepository,
                       UserRepository userRepository,
                       StudentResponseRepository studentResponseRepository,
                       AuditLogService auditLogService,
                       StudentGroupMemberRepository studentGroupMemberRepository,
                       StudentGroupRepository studentGroupRepository,
                       ExamVersionRepository examVersionRepository,
                       ExamReleaseRepository examReleaseRepository,
                       ExamIntegrityService examIntegrityService,
                       ExamApprovalService examApprovalService,
                       ObjectProvider<ProctoringEventService> proctoringEventServiceProvider) {
        this.examRepository = examRepository;
        this.examQuestionRepository = examQuestionRepository;
        this.examResultRepository = examResultRepository;
        this.questionRepository = questionRepository;
        this.answerRepository = answerRepository;
        this.subjectRepository = subjectRepository;
        this.topicRepository = topicRepository;
        this.userRepository = userRepository;
        this.studentResponseRepository = studentResponseRepository;
        this.auditLogService = auditLogService;
        this.studentGroupMemberRepository = studentGroupMemberRepository;
        this.studentGroupRepository = studentGroupRepository;
        this.examVersionRepository = examVersionRepository;
        this.examReleaseRepository = examReleaseRepository;
        this.examIntegrityService = examIntegrityService;
        this.examApprovalService = examApprovalService;
        this.proctoringEventServiceProvider = proctoringEventServiceProvider;
    }

    @Transactional(readOnly = true)
    public ExamResponse getExamForStudent(Long examId, Authentication authentication) {
        Exam exam = examRepository.findById(examId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Exam not found: " + examId));

        if (authentication == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, AppConstants.ERR_UNAUTHORIZED);
        }

        boolean studentView = isStudent(authentication);
        if (studentView) {
            User student = userRepository.findByUsername(authentication.getName()).orElse(null);
            if (student == null) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Student not found");
            }

            List<Long> userGroupIds = getUserGroupIds(authentication.getName());
            LocalDateTime now = LocalDateTime.now();
            if (isExamRevokedForStudent(exam, userGroupIds)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Đề thi đã bị thu hồi khẩn cấp.");
            }
            ExamRelease activeRelease = findMatchingReleaseForStudent(exam, userGroupIds, now, false)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN,
                            "Đề thi chưa được phát hành cho lớp của bạn hoặc chưa đến khung giờ làm bài."));
            if (!isAttemptAvailableForStudent(exam, student)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Bạn đã hết lượt làm bài cho đề thi này.");
            }
            return toStudentResponse(exam, activeRelease, student);
        }

        User currentUser = userRepository.findByUsername(authentication.getName()).orElse(null);
        verifyExamOwnership(exam, currentUser, PermissionConstants.QUESTION_VIEW);
        return toResponse(exam, authentication);
    }

    @Transactional(readOnly = true)
    public List<ExamResponse> getExams(Authentication authentication) {
        boolean studentView = isStudent(authentication);
        LocalDateTime now = LocalDateTime.now();

        if (studentView) {
            User student = userRepository.findByUsername(authentication.getName()).orElse(null);
            if (student == null) {
                return List.of();
            }
            List<Long> userGroupIds = getUserGroupIds(student);
            if (userGroupIds.isEmpty()) {
                return List.of();
            }
            return resolveStudentReleases(userGroupIds, now, true, student).stream()
                    .map(release -> toStudentResponse(release.getExamVersion().getExam(), release, student))
                    .collect(Collectors.toList());
        }

        return examRepository.findAll().stream()
                .map(exam -> toResponse(exam, authentication))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<ExamResponse> getScheduledExams(Authentication authentication) {
        boolean studentView = isStudent(authentication);
        LocalDateTime now = LocalDateTime.now();

        if (studentView) {
            User student = userRepository.findByUsername(authentication.getName()).orElse(null);
            if (student == null) {
                return List.of();
            }
            List<Long> userGroupIds = getUserGroupIds(student);
            if (userGroupIds.isEmpty()) {
                return List.of();
            }

            return resolveStudentReleases(userGroupIds, now, true, student).stream()
                    .sorted(Comparator.comparing(ExamRelease::getStartTime, Comparator.nullsLast(LocalDateTime::compareTo)))
                    .map(release -> toStudentResponse(release.getExamVersion().getExam(), release, student))
                    .collect(Collectors.toList());
        }

        return examRepository.findAll().stream()
                .filter(exam -> exam.getStartTime() != null || exam.getEndTime() != null)
                .sorted((left, right) -> {
                    LocalDateTime leftTime = left.getStartTime() != null ? left.getStartTime() : LocalDateTime.MAX;
                    LocalDateTime rightTime = right.getStartTime() != null ? right.getStartTime() : LocalDateTime.MAX;
                    return leftTime.compareTo(rightTime);
                })
                .map(exam -> toResponse(exam, authentication))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<ExamResponse> getMyValidAndUpcomingExams(Authentication authentication) {
        if (authentication == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, AppConstants.ERR_UNAUTHORIZED);
        }

        if (!isStudent(authentication)) {
            return List.of();
        }

        User student = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN, "Student not found"));

        List<Long> userGroupIds = getUserGroupIds(student);
        if (userGroupIds.isEmpty()) {
            return List.of();
        }

        LocalDateTime now = LocalDateTime.now();
        return resolveStudentReleases(userGroupIds, now, true, student).stream()
                .sorted(Comparator.comparing(ExamRelease::getStartTime, Comparator.nullsLast(LocalDateTime::compareTo)))
                .map(release -> toStudentResponse(release.getExamVersion().getExam(), release, student))
                .collect(Collectors.toList());
    }

    private List<ExamRelease> resolveStudentReleases(List<Long> userGroupIds,
                                                     LocalDateTime now,
                                                     boolean includeUpcoming,
                                                     User student) {
        if (userGroupIds == null || userGroupIds.isEmpty()) {
            return List.of();
        }
        Map<Long, ExamRelease> deduplicatedByExam = new LinkedHashMap<>();
        for (ExamRelease release : examReleaseRepository.findByStudentGroupIdsWithDetails(userGroupIds)) {
            if (!isReleaseAccessibleAtMoment(release, now, includeUpcoming)) {
                continue;
            }
            Exam exam = release.getExamVersion().getExam();
            if (!isAttemptAvailableForStudent(exam, student)) {
                continue;
            }
            deduplicatedByExam.putIfAbsent(exam.getId(), release);
        }
        return new ArrayList<>(deduplicatedByExam.values());
    }

    private Optional<ExamRelease> findMatchingReleaseForStudent(Exam exam,
                                                              List<Long> userGroupIds,
                                                              LocalDateTime now,
                                                              boolean includeUpcoming) {
        if (userGroupIds == null || userGroupIds.isEmpty()) {
            return Optional.empty();
        }
        return examReleaseRepository.findByExamIdAndStudentGroupIdsWithDetails(exam.getId(), userGroupIds).stream()
                .filter(release -> isReleaseAccessibleAtMoment(release, now, includeUpcoming))
                .findFirst();
    }

    private boolean isReleaseAccessibleAtMoment(ExamRelease release, LocalDateTime now, boolean includeUpcoming) {
        if (release == null || release.getStatus() == null || !release.getStatus().isActive()) {
            return false;
        }
        ExamVersion version = release.getExamVersion();
        if (version == null || !isVersionReleasableStatus(version.getStatus())) {
            return false;
        }
        if (release.getEndTime() != null && now.isAfter(release.getEndTime())) {
            return false;
        }
        if (!includeUpcoming && release.getStartTime() != null && now.isBefore(release.getStartTime())) {
            return false;
        }
        return true;
    }

    private boolean isVersionReleasableStatus(ExamStatus status) {
        return status == ExamStatus.APPROVED
                || status == ExamStatus.SCHEDULED
                || status == ExamStatus.RELEASED;
    }

    private boolean isExamRevokedForStudent(Exam exam, List<Long> userGroupIds) {
        if (exam.getCurrentVersion() != null && exam.getCurrentVersion().getStatus() == ExamStatus.REVOKED) {
            return true;
        }
        if (userGroupIds == null || userGroupIds.isEmpty()) {
            return false;
        }
        List<ExamRelease> releases = examReleaseRepository.findByExamIdAndStudentGroupIdsWithDetails(exam.getId(), userGroupIds);
        boolean hasRevoked = releases.stream().anyMatch(r -> r.getStatus() == ReleaseStatus.REVOKED);
        boolean hasActive = releases.stream().anyMatch(r -> r.getStatus().isActive());
        return hasRevoked && !hasActive;
    }

    private ExamRelease requireActiveStudentReleaseOrThrow(Exam exam, User student, LocalDateTime now, String action) {
        List<Long> userGroupIds = getUserGroupIds(student);
        if (isExamRevokedForStudent(exam, userGroupIds)) {
            auditLogService.logSecurityAlert(
                    student.getId(),
                    AuditLogService.ACTION_UNAUTHORIZED_ACCESS,
                    AppConstants.RESOURCE_EXAM,
                    exam.getId(),
                    AuditResult.deny,
                    "Từ chối: " + AuditMessages.displayName(student.getUsername()) + " thao tác " + action
                            + " trên đề thi " + AuditMessages.quote(exam.getTitle()) + " đã bị thu hồi",
                    "Student attempted " + action + " on revoked exam " + exam.getId(),
                    AuditMessages.meta("examId", exam.getId(), "examTitle", exam.getTitle(), "attemptedAction", action)
            );
            throw new IllegalStateException("Đề thi đã bị thu hồi khẩn cấp, phiên làm bài đã bị hủy và không thể tiếp tục.");
        }

        Optional<ExamRelease> activeRelease = findMatchingReleaseForStudent(exam, userGroupIds, now, false);
        if (activeRelease.isEmpty()) {
            auditLogService.logSecurityAlert(
                    student.getId(),
                    AuditLogService.ACTION_UNAUTHORIZED_ACCESS,
                    AppConstants.RESOURCE_EXAM,
                    exam.getId(),
                    AuditResult.deny,
                    "Từ chối: " + AuditMessages.displayName(student.getUsername()) + " thao tác " + action
                            + " trên đề thi " + AuditMessages.quote(exam.getTitle())
                            + " vì không có đợt phát hành hợp lệ trong khung giờ",
                    "Student denied " + action + " for exam " + exam.getId() + ": no active ExamRelease in window",
                    AuditMessages.meta("examId", exam.getId(), "examTitle", exam.getTitle(), "attemptedAction", action)
            );
            throw new AccessDeniedException("Đề thi chưa được phát hành cho lớp của bạn hoặc đã ngoài khung giờ làm bài.");
        }

        List<ExamResult> attempts = examResultRepository.findByStudentIdAndExamIdOrderByAttemptNumberAsc(student.getId(), exam.getId());
        boolean hasDoing = attempts.stream().anyMatch(r -> r.getStatus() == ExamResultStatus.DOING);
        boolean hasCancelledOnly = !hasDoing && attempts.stream().anyMatch(r -> r.getStatus() == ExamResultStatus.CANCELLED)
                && attempts.stream().noneMatch(r -> r.getStatus() == ExamResultStatus.SUBMITTED);
        if (hasCancelledOnly && (exam.getMaxAttempts() == null || attempts.size() >= exam.getMaxAttempts())) {
            throw new IllegalStateException("Phiên làm bài của bạn đã bị hủy do thu hồi đề thi.");
        }

        return activeRelease.get();
    }

    private List<Long> getUserGroupIds(User user) {
        if (user == null || user.getId() == null) {
            return List.of();
        }
        return studentGroupMemberRepository.findByUserId(user.getId()).stream()
                .map(m -> m.getGroup().getId())
                .distinct()
                .collect(Collectors.toList());
    }

    private List<Long> getUserGroupIds(String username) {
        return userRepository.findByUsername(username)
                .map(this::getUserGroupIds)
                .orElse(List.of());
    }

    private boolean isStudent(Authentication authentication) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_STUDENT".equals(authority.getAuthority()));
    }

    private boolean isAttemptAvailableForStudent(Exam exam, User student) {
        int maxAttempts = Math.max(1, exam.getMaxAttempts() == null ? 1 : exam.getMaxAttempts());
        List<ExamResult> attempts = examResultRepository.findByStudentIdAndExamIdOrderByAttemptNumberAsc(student.getId(), exam.getId());

        if (attempts.isEmpty()) {
            return true;
        }

        boolean hasActiveAttempt = attempts.stream().anyMatch(result -> result.getStatus() == ExamResultStatus.DOING);
        long consumedAttempts = attempts.stream()
                .filter(result -> result.getStatus() == ExamResultStatus.SUBMITTED || result.getStatus() == ExamResultStatus.CANCELLED)
                .count();
        return hasActiveAttempt || consumedAttempts < maxAttempts;
    }

    private ExamResult resolveOrCreateAttempt(Exam exam, User student, LocalDateTime now) {
        return resolveOrCreateAttempt(exam, student, now, exam.getEndTime());
    }

    private ExamResult resolveOrCreateAttempt(Exam exam, User student, LocalDateTime now, LocalDateTime effectiveEndTime) {
        List<ExamResult> attempts = examResultRepository.findByStudentIdAndExamIdOrderByAttemptNumberAsc(student.getId(), exam.getId());

        for (ExamResult attempt : attempts) {
            if (attempt.getStatus() == ExamResultStatus.DOING) {
                if (effectiveEndTime != null && now.isAfter(effectiveEndTime)) {
                    return finalizeAttempt(attempt, "Auto-submitted because the exam window ended");
                }
                return attempt;
            }
        }

        int maxAttempts = Math.max(1, exam.getMaxAttempts() == null ? 1 : exam.getMaxAttempts());
        if (attempts.size() >= maxAttempts) {
            throw new IllegalStateException("Max attempts reached for this exam.");
        }

        ExamResult newAttempt = new ExamResult();
        newAttempt.setExam(exam);
        newAttempt.setStudent(student);
        newAttempt.setStatus(ExamResultStatus.DOING);
        newAttempt.setStartedAt(now);
        newAttempt.setAttemptNumber(attempts.size() + 1);
        return examResultRepository.save(newAttempt);
    }

    @Scheduled(fixedDelayString = "${app.exam.auto-submit-delay-ms:30000}")
    @Transactional
    public void autoSubmitExpiredExams() {
        LocalDateTime now = LocalDateTime.now();
        examResultRepository.findAll().stream()
                .filter(result -> result.getExam() != null)
                .filter(result -> result.getStatus() == ExamResultStatus.DOING)
                .filter(result -> isAttemptWindowExpired(result, now))
                .forEach(result -> finalizeAttempt(result, "Auto-submitted because the exam window ended"));
    }

    private boolean isAttemptWindowExpired(ExamResult result, LocalDateTime now) {
        Exam exam = result.getExam();
        List<Long> groupIds = getUserGroupIds(result.getStudent());
        if (!groupIds.isEmpty()) {
            List<ExamRelease> releases = examReleaseRepository.findByExamIdAndStudentGroupIdsWithDetails(exam.getId(), groupIds);
            if (!releases.isEmpty()) {
                boolean hasOpenRelease = releases.stream()
                        .anyMatch(r -> r.getStatus().isActive() && !now.isAfter(r.getEndTime()));
                if (hasOpenRelease) {
                    return false;
                }
                return releases.stream().anyMatch(r -> r.getStatus() != ReleaseStatus.REVOKED);
            }
        }
        return exam.getEndTime() != null && !now.isBefore(exam.getEndTime());
    }

    private ExamResult finalizeAttempt(ExamResult result, String reason) {
        result.setStatus(ExamResultStatus.SUBMITTED);
        result.setSubmittedAt(LocalDateTime.now());
        if (result.getScore() == null) {
            result.setScore(BigDecimal.ZERO);
        }
        if (reason != null && !reason.isBlank()) {
            auditLogService.log(result.getStudent(), PermissionConstants.EXAM_SUBMIT, "exam", result.getExam().getId(), AuditResult.allow,
                    "Hệ thống tự động nộp bài đề thi " + AuditMessages.quote(result.getExam().getTitle())
                            + " của " + AuditMessages.displayName(result.getStudent() == null ? null : result.getStudent().getUsername())
                            + " vì đã hết thời gian làm bài",
                    reason,
                    AuditMessages.meta("examId", result.getExam().getId(), "examTitle", result.getExam().getTitle(), "auto", true));
        }
        return examResultRepository.save(result);
    }

    @Transactional
    public List<ExamQuestionResponse> getExamQuestions(Long examId, Authentication authentication) {
        return getExamQuestions(examId, authentication, null);
    }

    @Transactional
    public List<ExamQuestionResponse> getExamQuestions(Long examId, Authentication authentication, String deviceId) {
        Exam exam = examRepository.findById(examId)
                .orElseThrow(() -> new ResourceNotFoundException("Exam not found: " + examId));
        User currentUser = authentication == null ? null : userRepository.findByUsername(authentication.getName()).orElse(null);
        LocalDateTime now = LocalDateTime.now();

        ExamVersion versionToVerify = exam.getCurrentVersion();
        ExamRelease activeRelease = null;

        if (isStudent(authentication)) {
            if (currentUser == null) {
                throw new AccessDeniedException(AppConstants.ERR_UNAUTHORIZED);
            }
            activeRelease = requireActiveStudentReleaseOrThrow(exam, currentUser, now, "getExamQuestions");
            versionToVerify = activeRelease.getExamVersion();
        } else {
            verifyExamOwnership(exam, currentUser, PermissionConstants.QUESTION_VIEW);
        }

        if (versionToVerify != null
                && ((versionToVerify.getIntegrityTag() != null && !versionToVerify.getIntegrityTag().isBlank()) || activeRelease != null)) {
            examIntegrityService.verifyExamVersion(exam, versionToVerify, currentUser);
        }

        if (isStudent(authentication)) {
            ExamResult attempt = resolveOrCreateAttempt(exam, currentUser, now, activeRelease.getEndTime());
            validateAndBindDevice(exam, currentUser, attempt, deviceId, "getExamQuestions");
        }

        // Học sinh không được nhận đáp án đúng / giải thích trong lúc làm bài.
        boolean includeCorrectness = !isStudent(authentication);
        return examQuestionRepository.findByExamIdOrderByOrderIndexAsc(examId).stream()
                .map(examQuestion -> toQuestionResponse(examQuestion, includeCorrectness))
                .collect(Collectors.toList());
    }

    @Transactional
    @RequirePermission(PermissionConstants.QUESTION_CREATE)
    public ExamQuestionResponse createQuestionForExam(Long examId, ExamQuestionCreateRequest request, Authentication authentication) {
        Exam exam = examRepository.findById(examId)
                .orElseThrow(() -> new ResourceNotFoundException("Exam not found: " + examId));
        Subject subject = subjectRepository.findById(request.getSubjectId())
                .orElseThrow(() -> new ResourceNotFoundException("Subject not found: " + request.getSubjectId()));
        Topic topic = null;
        if (request.getTopicId() != null) {
            topic = topicRepository.findById(request.getTopicId())
                    .orElseThrow(() -> new ResourceNotFoundException("Topic not found: " + request.getTopicId()));
        }
        User creator = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + authentication.getName()));
        verifyExamOwnership(exam, creator, PermissionConstants.QUESTION_CREATE);
        checkExamModifiable(exam);

        Question question = new Question();
        question.setSubject(subject);
        question.setTopic(topic);
        question.setContent(request.getContent());
        question.setType(request.getType());
        question.setDifficulty(request.getDifficulty());
        question.setImageUrl(request.getImageUrl());
        question.setCreatedBy(creator);
        Question savedQuestion = questionRepository.save(question);

        request.getAnswers().forEach(answerRequest -> {
            Answer answer = new Answer();
            answer.setQuestion(savedQuestion);
            answer.setContent(answerRequest.getContent());
            answer.setIsCorrect(Boolean.TRUE.equals(answerRequest.getCorrect()));
            answer.setExplanation(answerRequest.getExplanation());
            answerRepository.save(answer);
            savedQuestion.getAnswers().add(answer);
        });

        ExamQuestion examQuestion = new ExamQuestion();
        examQuestion.setExam(exam);
        examQuestion.setQuestion(savedQuestion);
        examQuestion.setOrderIndex(request.getOrderIndex() != null ? request.getOrderIndex() : nextOrderIndex(examId));
        examQuestion.setScore(request.getScore() != null ? request.getScore() : exam.getScorePerQuestion());
        ExamQuestion savedExamQuestion = examQuestionRepository.save(examQuestion);

        auditLogService.log(creator, PermissionConstants.QUESTION_CREATE, "exam_question", savedExamQuestion.getId(), AuditResult.allow,
                "Thêm câu hỏi vào đề thi " + AuditMessages.quote(exam.getTitle()), null,
                AuditMessages.meta("examId", exam.getId(), "examTitle", exam.getTitle()));
        return toQuestionResponse(savedExamQuestion);
    }

    @Transactional
    @RequirePermission(PermissionConstants.QUESTION_UPDATE)
    public ExamQuestionResponse updateQuestionForExam(Long examId, Long questionId, ExamQuestionCreateRequest request, Authentication authentication) {
        ExamQuestion examQuestion = examQuestionRepository.findByExamIdAndQuestionId(examId, questionId)
                .orElseThrow(() -> new ResourceNotFoundException("Question not found in exam: " + questionId));
        Subject subject = subjectRepository.findById(request.getSubjectId())
                .orElseThrow(() -> new ResourceNotFoundException("Subject not found: " + request.getSubjectId()));
        Topic topic = null;
        if (request.getTopicId() != null) {
            topic = topicRepository.findById(request.getTopicId())
                    .orElseThrow(() -> new ResourceNotFoundException("Topic not found: " + request.getTopicId()));
        }
        User updater = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + authentication.getName()));
        verifyExamOwnership(examQuestion.getExam(), updater, PermissionConstants.QUESTION_UPDATE);
        checkExamModifiable(examQuestion.getExam());

        Question question = examQuestion.getQuestion();
        question.setSubject(subject);
        question.setTopic(topic);
        question.setContent(request.getContent());
        question.setType(request.getType());
        question.setDifficulty(request.getDifficulty());
        question.setImageUrl(request.getImageUrl());
        question.getAnswers().clear();
        request.getAnswers().forEach(answerRequest -> {
            Answer answer = new Answer();
            answer.setQuestion(question);
            answer.setContent(answerRequest.getContent());
            answer.setIsCorrect(Boolean.TRUE.equals(answerRequest.getCorrect()));
            answer.setExplanation(answerRequest.getExplanation());
            question.getAnswers().add(answer);
        });
        questionRepository.save(question);

        if (request.getOrderIndex() != null) {
            examQuestion.setOrderIndex(request.getOrderIndex());
        }
        if (request.getScore() != null) {
            examQuestion.setScore(request.getScore());
        }
        ExamQuestion savedExamQuestion = examQuestionRepository.save(examQuestion);
        auditLogService.log(updater, PermissionConstants.QUESTION_UPDATE, "exam_question", savedExamQuestion.getId(), AuditResult.allow,
                "Cập nhật câu hỏi trong đề thi " + AuditMessages.quote(savedExamQuestion.getExam().getTitle()), null,
                AuditMessages.meta("examId", savedExamQuestion.getExam().getId(), "examTitle", savedExamQuestion.getExam().getTitle()));
        return toQuestionResponse(savedExamQuestion);
    }

    @Transactional
    @RequirePermission(PermissionConstants.EXAM_CREATE)
    public ExamResponse createExam(ExamCreateRequest request, Authentication authentication) {
        User creator = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + authentication.getName()));

        Exam exam = new Exam();
        exam.setCode(generateCode());
        exam.setTitle(request.getTitle());
        exam.setDurationMinutes(request.getDurationMinutes());
        exam.setScorePerQuestion(request.getScorePerQuestion());
        exam.setStartTime(request.getStartTime());
        exam.setEndTime(request.getEndTime());
        exam.setShuffleQuestions(request.getShuffleQuestions());
        exam.setShuffleAnswers(request.getShuffleAnswers());
        exam.setShowAnswersAfterSubmit(Boolean.TRUE.equals(request.getShowAnswersAfterSubmit()));
        exam.setCreatedBy(creator);

        if (request.getGroupIds() != null && !request.getGroupIds().isEmpty()) {
            Set<StudentGroup> groups = new HashSet<>(studentGroupRepository.findAllById(request.getGroupIds()));
            exam.setGroups(groups);
        }

        Exam saved = examRepository.save(exam);
        ExamVersion initialVersion = ExamVersion.builder()
                .exam(saved)
                .versionNo(1)
                .status(ExamStatus.DRAFT)
                .notes("Khởi tạo đề thi")
                .build();
        initialVersion = examVersionRepository.save(initialVersion);
        saved.setCurrentVersion(initialVersion);
        saved = examRepository.save(saved);
        auditLogService.log(creator, AuditLogService.ACTION_CREATE_EXAM, "exam", saved.getId(), AuditResult.allow,
                "Tạo đề thi " + AuditMessages.quote(saved.getTitle()), null,
                AuditMessages.meta("examId", saved.getId(), "examTitle", saved.getTitle(), "examCode", saved.getCode()));
        return toResponse(saved);
    }

    @Transactional
    @RequirePermission(PermissionConstants.EXAM_CREATE)
    public ExamResponse updateExam(Long examId, ExamUpdateRequest request, Authentication authentication) {
        Exam exam = examRepository.findById(examId)
                .orElseThrow(() -> new ResourceNotFoundException("Exam not found: " + examId));
        User updater = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + authentication.getName()));
        verifyExamOwnership(exam, updater, PermissionConstants.EXAM_CREATE);
        checkExamModifiable(exam);

        exam.setTitle(request.getTitle());
        exam.setDurationMinutes(request.getDurationMinutes());
        exam.setScorePerQuestion(request.getScorePerQuestion());
        exam.setStartTime(request.getStartTime());
        exam.setEndTime(request.getEndTime());
        exam.setShuffleQuestions(request.getShuffleQuestions());
        exam.setShuffleAnswers(request.getShuffleAnswers());
        exam.setShowAnswersAfterSubmit(Boolean.TRUE.equals(request.getShowAnswersAfterSubmit()));

        if (request.getGroupIds() != null) {
            Set<StudentGroup> groups = request.getGroupIds().isEmpty() ? new HashSet<>() :
                    new HashSet<>(studentGroupRepository.findAllById(request.getGroupIds()));
            exam.setGroups(groups);
        }

        Exam saved = examRepository.save(exam);
        auditLogService.log(updater, PermissionConstants.EXAM_CREATE, "exam", saved.getId(), AuditResult.allow,
                "Cập nhật đề thi " + AuditMessages.quote(saved.getTitle()), null,
                AuditMessages.meta("examId", saved.getId(), "examTitle", saved.getTitle()));
        return toResponse(saved);
    }

    @Transactional
    @RequirePermission(PermissionConstants.EXAM_DELETE)
    public void deleteExam(Long examId, Authentication authentication) {
        Exam exam = examRepository.findById(examId)
                .orElseThrow(() -> new ResourceNotFoundException("Exam not found: " + examId));
        User currentUser = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + authentication.getName()));
        verifyExamOwnership(exam, currentUser, PermissionConstants.EXAM_DELETE);
        checkExamModifiable(exam);

        examRepository.delete(exam);
        auditLogService.log(currentUser, PermissionConstants.EXAM_DELETE, "exam", examId, AuditResult.allow,
                "Xóa đề thi " + AuditMessages.quote(exam.getTitle()), null,
                AuditMessages.meta("examId", examId, "examTitle", exam.getTitle()));
    }

    @Transactional
    @RequirePermission(PermissionConstants.EXAM_GENERATE)
    public ExamResponse generateExam(ExamGenerateRequest request, Authentication authentication) {
        User creator = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + authentication.getName()));
        if (request.getSubjectId() == null) {
            throw new IllegalArgumentException("Subject is required");
        }
        subjectRepository.findById(request.getSubjectId())
                .orElseThrow(() -> new ResourceNotFoundException("Subject not found: " + request.getSubjectId()));
        if (request.getTopicId() != null) {
            topicRepository.findById(request.getTopicId())
                    .orElseThrow(() -> new ResourceNotFoundException("Topic not found: " + request.getTopicId()));
        }

        List<Question> selectedQuestions = new ArrayList<>();
        selectedQuestions.addAll(selectQuestions(request.getSubjectId(), request.getTopicId(), Difficulty.EASY, request.getEasyCount()));
        selectedQuestions.addAll(selectQuestions(request.getSubjectId(), request.getTopicId(), Difficulty.MEDIUM, request.getMediumCount()));
        selectedQuestions.addAll(selectQuestions(request.getSubjectId(), request.getTopicId(), Difficulty.HARD, request.getHardCount()));
        if (selectedQuestions.isEmpty()) {
            throw new IllegalArgumentException("Select at least one question");
        }
        Collections.shuffle(selectedQuestions);

        Exam exam = new Exam();
        exam.setCode(generateCode());
        exam.setTitle(request.getTitle());
        exam.setDurationMinutes(request.getDurationMinutes());
        exam.setScorePerQuestion(request.getScorePerQuestion());
        exam.setShuffleQuestions(true);
        exam.setShuffleAnswers(true);
        exam.setShowAnswersAfterSubmit(false);
        exam.setStartTime(request.getStartTime() != null ? request.getStartTime() : LocalDateTime.now());
        exam.setEndTime(request.getEndTime() != null ? request.getEndTime() : LocalDateTime.now().plusMinutes(request.getDurationMinutes()));
        exam.setMaxAttempts(request.getMaxAttempts() == null ? 1 : request.getMaxAttempts());
        exam.setCreatedBy(creator);

        if (request.getGroupIds() != null && !request.getGroupIds().isEmpty()) {
            Set<StudentGroup> groups = new HashSet<>(studentGroupRepository.findAllById(request.getGroupIds()));
            exam.setGroups(groups);
        }

        Exam savedExam = examRepository.save(exam);
        ExamVersion initialVersion = ExamVersion.builder()
                .exam(savedExam)
                .versionNo(1)
                .status(ExamStatus.DRAFT)
                .notes("Tự động sinh đề thi")
                .build();
        initialVersion = examVersionRepository.save(initialVersion);
        savedExam.setCurrentVersion(initialVersion);
        savedExam = examRepository.save(savedExam);

        int orderIndex = 1;
        for (Question question : selectedQuestions) {
            ExamQuestion examQuestion = new ExamQuestion();
            examQuestion.setExam(savedExam);
            examQuestion.setQuestion(question);
            examQuestion.setOrderIndex(orderIndex++);
            examQuestion.setScore(savedExam.getScorePerQuestion());
            examQuestionRepository.save(examQuestion);
        }
        auditLogService.log(creator, PermissionConstants.EXAM_GENERATE, "exam", savedExam.getId(), AuditResult.allow,
                "Tự động sinh đề thi " + AuditMessages.quote(savedExam.getTitle()) + " gồm " + selectedQuestions.size() + " câu hỏi", null,
                AuditMessages.meta("examId", savedExam.getId(), "examTitle", savedExam.getTitle(),
                        "questionCount", selectedQuestions.size()));
        return toResponse(savedExam);
    }

    private List<Question> selectQuestions(Long subjectId, Long topicId, Difficulty difficulty, Integer count) {
        int requestedCount = count == null ? 0 : count;
        if (requestedCount <= 0) {
            return new ArrayList<>();
        }
        List<Question> candidates = topicId == null
                ? questionRepository.findBySubjectIdAndDifficulty(subjectId, difficulty)
                : questionRepository.findBySubjectIdAndTopicIdAndDifficulty(subjectId, topicId, difficulty);
        Collections.shuffle(candidates);
        if (candidates.size() < requestedCount) {
            String scope = topicId == null ? "selected subject" : "selected subject/topic";
            throw new IllegalArgumentException(
                    "Not enough " + difficulty.name().toLowerCase(Locale.ROOT) +
                            " questions in " + scope +
                            ": required " + requestedCount + ", found " + candidates.size()
            );
        }
        return new ArrayList<>(candidates.subList(0, requestedCount));
    }

    @Transactional
    @RequirePermission(PermissionConstants.EXAM_SUBMIT)
    public String submitExam(Long examId, ExamSubmitRequest request, Authentication authentication) {
        return submitExam(examId, request, authentication, null);
    }

    @Transactional
    @RequirePermission(PermissionConstants.EXAM_SUBMIT)
    public String submitExam(Long examId, ExamSubmitRequest request, Authentication authentication, String deviceId) {
        Exam exam = examRepository.findById(examId)
                .orElseThrow(() -> new ResourceNotFoundException("Exam not found: " + examId));
        LocalDateTime now = LocalDateTime.now();
        User student = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + authentication.getName()));

        LocalDateTime effectiveEndTime = exam.getEndTime();
        if (isStudent(authentication)) {
            ExamRelease activeRelease = requireActiveStudentReleaseOrThrow(exam, student, now, "submitExam");
            if (!isAttemptAvailableForStudent(exam, student)) {
                throw new IllegalStateException("Max attempts reached for this exam.");
            }
            examIntegrityService.verifyExamVersion(exam, activeRelease.getExamVersion(), student);
            effectiveEndTime = activeRelease.getEndTime();
        }

        ExamResult result = resolveOrCreateAttempt(exam, student, now, effectiveEndTime);

        if (result.getStatus() == ExamResultStatus.SUBMITTED) {
            throw new IllegalStateException("Max attempts reached for this exam.");
        }

        if (isStudent(authentication)) {
            validateAndBindDevice(exam, student, result, deviceId, "submitExam");
        }

        saveStudentResponses(result, request);
        result.setStatus(ExamResultStatus.SUBMITTED);
        result.setSubmittedAt(now);
        result.setScore(calculateScore(examId, request));
        examResultRepository.save(result);
        auditLogService.log(student, PermissionConstants.EXAM_SUBMIT, "exam", exam.getId(), AuditResult.allow,
                AuditMessages.displayName(student.getUsername()) + " nộp bài đề thi " + AuditMessages.quote(exam.getTitle()), null,
                AuditMessages.meta("examId", exam.getId(), "examTitle", exam.getTitle()));
        return "Exam submitted: " + examId;
    }

    private void validateAndBindDevice(Exam exam, User student, ExamResult attempt, String rawDeviceId, String action) {
        String normalizedDeviceId = rawDeviceId == null ? null : rawDeviceId.trim();
        if (normalizedDeviceId != null && normalizedDeviceId.isEmpty()) {
            normalizedDeviceId = null;
        }

        if (normalizedDeviceId != null && normalizedDeviceId.length() < AppConstants.MIN_DEVICE_ID_LENGTH) {
            auditLogService.logSecurityAlert(
                    student.getId(),
                    AuditLogService.ACTION_DEVICE_MISMATCH,
                    AppConstants.RESOURCE_EXAM,
                    exam.getId(),
                    AuditResult.deny,
                    "Từ chối: " + AuditMessages.displayName(student.getUsername()) + " gửi mã thiết bị (X-Device-Id) quá ngắn khi "
                            + action + " đề thi " + AuditMessages.quote(exam.getTitle()),
                    "Invalid short X-Device-Id header on " + action,
                    AuditMessages.meta("examId", exam.getId(), "examTitle", exam.getTitle(), "attemptedAction", action)
            );
            throw new AccessDeniedException(AppConstants.ERR_DEVICE_ID_REQUIRED);
        }

        if (attempt.getBoundDeviceId() != null && !attempt.getBoundDeviceId().isBlank()) {
            if (normalizedDeviceId == null || !attempt.getBoundDeviceId().equals(normalizedDeviceId)) {
                String details = "Device mismatch on " + action + " for exam " + exam.getId();
                auditLogService.logSecurityAlert(
                        student.getId(),
                        AuditLogService.ACTION_DEVICE_MISMATCH,
                        AppConstants.RESOURCE_EXAM,
                        exam.getId(),
                        AuditResult.deny,
                        "Phát hiện thiết bị khác thiết bị đã gắn với lượt làm bài: " + AuditMessages.displayName(student.getUsername())
                                + " khi " + action + " đề thi " + AuditMessages.quote(exam.getTitle()),
                        details,
                        AuditMessages.meta("examId", exam.getId(), "examTitle", exam.getTitle(), "attemptedAction", action)
                );
                ProctoringEventService proctoring = proctoringEventServiceProvider.getIfAvailable();
                if (proctoring != null) {
                    proctoring.recordDeviceMismatchAlert(exam.getId(), student.getId(), details);
                }
                throw new AccessDeniedException(AppConstants.ERR_DEVICE_MISMATCH);
            }
            return;
        }

        if (normalizedDeviceId == null) {
            if (requireDeviceIdHeader) {
                auditLogService.logSecurityAlert(
                        student.getId(),
                        AuditLogService.ACTION_DEVICE_MISMATCH,
                        AppConstants.RESOURCE_EXAM,
                        exam.getId(),
                        AuditResult.deny,
                        "Từ chối: " + AuditMessages.displayName(student.getUsername()) + " thiếu mã thiết bị (X-Device-Id) khi "
                                + action + " đề thi " + AuditMessages.quote(exam.getTitle()),
                        "Missing required X-Device-Id header on " + action,
                        AuditMessages.meta("examId", exam.getId(), "examTitle", exam.getTitle(), "attemptedAction", action)
                );
                throw new AccessDeniedException(AppConstants.ERR_DEVICE_ID_REQUIRED);
            }
            return;
        }

        attempt.setBoundDeviceId(normalizedDeviceId);
        examResultRepository.save(attempt);
    }

    private void saveStudentResponses(ExamResult result, ExamSubmitRequest request) {
        studentResponseRepository.deleteByResultId(result.getId());
        Map<Long, Question> examQuestionMap = examQuestionRepository.findByExamIdOrderByOrderIndexAsc(result.getExam().getId()).stream()
                .collect(Collectors.toMap(examQuestion -> examQuestion.getQuestion().getId(), ExamQuestion::getQuestion));

        if (request.getAnswers() == null) {
            return;
        }

        List<StudentResponse> responses = request.getAnswers().stream()
                .filter(answer -> answer.getQuestionId() != null)
                .filter(answer -> examQuestionMap.containsKey(answer.getQuestionId()))
                .map(answer -> {
                    StudentResponse response = new StudentResponse();
                    response.setResult(result);
                    response.setQuestion(examQuestionMap.get(answer.getQuestionId()));
                    response.setSelectedAnswerIds(toAnswerIdString(answer.getSelectedAnswerIds()));
                    response.setFillContent(answer.getFillContent());
                    response.setLastSavedAt(LocalDateTime.now());
                    return response;
                })
                .collect(Collectors.toList());
        studentResponseRepository.saveAll(responses);
    }

    private BigDecimal calculateScore(Long examId, ExamSubmitRequest request) {
        Map<Long, ExamSubmitRequest.StudentAnswerRequest> submittedAnswers = request.getAnswers() == null
                ? Collections.emptyMap()
                : request.getAnswers().stream()
                .filter(answer -> answer.getQuestionId() != null)
                .collect(Collectors.toMap(
                        ExamSubmitRequest.StudentAnswerRequest::getQuestionId,
                        answer -> answer,
                        (first, second) -> second
                ));

        BigDecimal totalScore = BigDecimal.ZERO;
        for (ExamQuestion examQuestion : examQuestionRepository.findByExamIdOrderByOrderIndexAsc(examId)) {
            ExamSubmitRequest.StudentAnswerRequest submittedAnswer = submittedAnswers.get(examQuestion.getQuestion().getId());
            if (submittedAnswer == null) {
                continue;
            }
            if (isCorrectAnswer(examQuestion.getQuestion(), submittedAnswer)) {
                totalScore = totalScore.add(examQuestion.getScore() == null ? BigDecimal.ZERO : examQuestion.getScore());
            }
        }
        return totalScore;
    }

    private boolean isCorrectAnswer(Question question, ExamSubmitRequest.StudentAnswerRequest submittedAnswer) {
        if (question.getType() != null && "FILL_BLANK".equals(question.getType().name())) {
            String fillContent = normalizeText(submittedAnswer.getFillContent());
            if (fillContent.isEmpty()) {
                return false;
            }
            return question.getAnswers().stream()
                    .filter(answer -> Boolean.TRUE.equals(answer.getIsCorrect()))
                    .map(answer -> normalizeText(answer.getContent()))
                    .anyMatch(fillContent::equals);
        }

        Set<Long> selectedAnswerIds = submittedAnswer.getSelectedAnswerIds() == null
                ? Collections.emptySet()
                : submittedAnswer.getSelectedAnswerIds().stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (selectedAnswerIds.isEmpty()) {
            return false;
        }

        Set<Long> correctAnswerIds = question.getAnswers().stream()
                .filter(answer -> Boolean.TRUE.equals(answer.getIsCorrect()))
                .map(Answer::getId)
                .collect(Collectors.toSet());
        return selectedAnswerIds.equals(correctAnswerIds);
    }

    private String toAnswerIdString(List<Long> selectedAnswerIds) {
        if (selectedAnswerIds == null || selectedAnswerIds.isEmpty()) {
            return "";
        }
        return selectedAnswerIds.stream()
                .filter(Objects::nonNull)
                .map(String::valueOf)
                .collect(Collectors.joining(","));
    }

    private String normalizeText(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private String generateCode() {
        return "EX-" + UUID.randomUUID().toString().replace("-", "")
                .substring(0, 8)
                .toUpperCase(Locale.ROOT);
    }

    private Integer nextOrderIndex(Long examId) {
        return examQuestionRepository.findByExamIdOrderByOrderIndexAsc(examId).stream()
                .map(ExamQuestion::getOrderIndex)
                .filter(index -> index != null)
                .max(Integer::compareTo)
                .map(index -> index + 1)
                .orElse(1);
    }

    private ExamResponse toStudentResponse(Exam exam, ExamRelease release, User student) {
        List<Long> groupIds = release != null && release.getStudentGroup() != null
                ? List.of(release.getStudentGroup().getId())
                : (exam.getGroups() == null ? null : exam.getGroups().stream().map(StudentGroup::getId).collect(Collectors.toList()));

        String status = student != null ? resolveStudentExamStatus(exam, release, student) : null;
        if (status == null) {
            status = exam.getStatus() != null ? exam.getStatus().name() : "DRAFT";
        }

        Integer versionNo = release != null && release.getExamVersion() != null
                ? release.getExamVersion().getVersionNo()
                : (exam.getCurrentVersion() != null ? exam.getCurrentVersion().getVersionNo() : 1);

        return ExamResponse.builder()
                .id(exam.getId())
                .code(exam.getCode())
                .title(exam.getTitle())
                .durationMinutes(exam.getDurationMinutes())
                .scorePerQuestion(exam.getScorePerQuestion())
                .startTime(release != null ? release.getStartTime() : exam.getStartTime())
                .endTime(release != null ? release.getEndTime() : exam.getEndTime())
                .maxAttempts(exam.getMaxAttempts() == null ? 1 : exam.getMaxAttempts())
                .shuffleQuestions(exam.getShuffleQuestions())
                .shuffleAnswers(exam.getShuffleAnswers())
                .showAnswersAfterSubmit(exam.getShowAnswersAfterSubmit())
                .status(status)
                .versionNo(versionNo)
                .releaseId(release != null ? release.getId() : null)
                .releaseStatus(release != null && release.getStatus() != null ? release.getStatus().name() : null)
                .groupIds(groupIds)
                .totalQuestions(exam.getExamQuestions() != null ? exam.getExamQuestions().size() : 0)
                .build();
    }

    private ExamResponse toResponse(Exam exam) {
        return toResponse(exam, null);
    }

    private ExamResponse toResponse(Exam exam, Authentication authentication) {
        List<Long> groupIds = exam.getGroups() == null ? null :
                exam.getGroups().stream().map(StudentGroup::getId).collect(Collectors.toList());

        String status = null;
        if (authentication != null && isStudent(authentication)) {
            User student = userRepository.findByUsername(authentication.getName()).orElse(null);
            if (student != null) {
                status = resolveStudentExamStatus(exam, null, student);
            }
        }
        if (status == null) {
            status = exam.getStatus() != null ? exam.getStatus().name() : "DRAFT";
        }

        return ExamResponse.builder()
                .id(exam.getId())
                .code(exam.getCode())
                .title(exam.getTitle())
                .durationMinutes(exam.getDurationMinutes())
                .scorePerQuestion(exam.getScorePerQuestion())
                .startTime(exam.getStartTime())
                .endTime(exam.getEndTime())
                .maxAttempts(exam.getMaxAttempts() == null ? 1 : exam.getMaxAttempts())
                .shuffleQuestions(exam.getShuffleQuestions())
                .shuffleAnswers(exam.getShuffleAnswers())
                .showAnswersAfterSubmit(exam.getShowAnswersAfterSubmit())
                .status(status)
                .versionNo(exam.getCurrentVersion() != null ? exam.getCurrentVersion().getVersionNo() : 1)
                .groupIds(groupIds)
                .totalQuestions(exam.getExamQuestions() != null ? exam.getExamQuestions().size() : 0)
                .build();
    }

    private String resolveStudentExamStatus(Exam exam, ExamRelease release, User student) {
        List<ExamResult> attempts = examResultRepository.findByStudentIdAndExamIdOrderByAttemptNumberAsc(student.getId(), exam.getId());
        LocalDateTime effectiveEndTime = release != null && release.getEndTime() != null ? release.getEndTime() : exam.getEndTime();
        if (attempts.isEmpty()) {
            return effectiveEndTime != null && LocalDateTime.now().isAfter(effectiveEndTime) ? "EXPIRED" : "NOT_STARTED";
        }
        if (attempts.stream().anyMatch(result -> result.getStatus() == ExamResultStatus.DOING)) {
            return "IN_PROGRESS";
        }
        if (attempts.stream().anyMatch(result -> result.getStatus() == ExamResultStatus.SUBMITTED)) {
            return "SUBMITTED";
        }
        if (attempts.stream().anyMatch(result -> result.getStatus() == ExamResultStatus.CANCELLED)) {
            return "CANCELLED";
        }
        return "NOT_STARTED";
    }

    private void verifyExamOwnership(Exam exam, User user, String action) {
        if (user == null) {
            throw new org.springframework.security.access.AccessDeniedException("Authentication required");
        }
        boolean isAdmin = user.getUserRoles() != null && user.getUserRoles().stream()
                .anyMatch(ur -> ur.getRole() != null &&
                        ("ADMIN".equalsIgnoreCase(ur.getRole().getName()) || "ROLE_ADMIN".equalsIgnoreCase(ur.getRole().getName())));
        if (isAdmin) {
            return;
        }

        boolean isOwner = exam.getCreatedBy() != null && exam.getCreatedBy().getId().equals(user.getId());
        if (!isOwner) {
            auditLogService.logSecurityAlert(
                    user.getId(),
                    AuditLogService.ACTION_UNAUTHORIZED_ACCESS,
                    "exam",
                    exam.getId(),
                    AuditResult.deny,
                    AuditMessages.examDenied(user.getUsername(), "thực hiện thao tác " + action + " trên", exam.getTitle()),
                    "Unauthorized " + action + " attempt on exam " + exam.getId(),
                    AuditMessages.meta("examId", exam.getId(), "examTitle", exam.getTitle(), "attemptedAction", action)
            );
            throw new org.springframework.security.access.AccessDeniedException("Bạn không có quyền thao tác trên đề thi này");
        }
    }

    private void checkExamModifiable(Exam exam) {
        if (exam.getCurrentVersion() != null && !exam.getCurrentVersion().getStatus().isModifiable()) {
            throw new IllegalStateException("Đề thi đang ở trạng thái " + exam.getCurrentVersion().getStatus() + ", không thể chỉnh sửa nội dung hoặc câu hỏi.");
        }
    }

    @Transactional
    @RequirePermission(PermissionConstants.EXAM_SUBMIT_REVIEW)
    public ExamResponse submitExamForReview(Long examId, Authentication authentication) {
        Exam exam = examRepository.findById(examId)
                .orElseThrow(() -> new ResourceNotFoundException("Exam not found: " + examId));
        User user = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + authentication.getName()));
        verifyExamOwnership(exam, user, PermissionConstants.EXAM_SUBMIT_REVIEW);

        if (examQuestionRepository.findByExamIdOrderByOrderIndexAsc(examId).isEmpty()) {
            throw new IllegalStateException("Không thể nộp đề thi chưa có câu hỏi nào để duyệt.");
        }

        ExamVersion currentVersion = exam.getCurrentVersion();
        if (currentVersion == null) {
            currentVersion = ExamVersion.builder()
                    .exam(exam)
                    .versionNo(1)
                    .status(ExamStatus.DRAFT)
                    .notes("Khởi tạo đề thi")
                    .build();
            currentVersion = examVersionRepository.save(currentVersion);
            exam.setCurrentVersion(currentVersion);
        }

        if (currentVersion.getStatus() != ExamStatus.DRAFT) {
            throw new IllegalStateException("Đề thi chỉ có thể nộp duyệt khi đang ở trạng thái DRAFT.");
        }

        currentVersion.setStatus(ExamStatus.SUBMITTED);
        currentVersion.setNotes("Nộp đề thi để phê duyệt");
        examVersionRepository.save(currentVersion);

        auditLogService.log(user, AuditLogService.ACTION_SUBMIT_REVIEW, "exam", exam.getId(), AuditResult.allow,
                AuditMessages.examAction("Gửi duyệt", exam.getTitle(), currentVersion.getVersionNo()), null,
                AuditMessages.meta("examId", exam.getId(), "examTitle", exam.getTitle(),
                        "versionNo", currentVersion.getVersionNo()));
        return toResponse(exam, authentication);
    }

    @Transactional
    @RequireAnyPermission({PermissionConstants.EXAM_REJECT, PermissionConstants.EXAM_REVIEW})
    public ExamResponse requestChangesForExam(Long examId, String comments, Authentication authentication) {
        return examApprovalService.requestChangesForExamResponse(examId, comments, authentication);
    }

    @Transactional(readOnly = true)
    @RequirePermission(PermissionConstants.EXAM_CREATE)
    public List<ExamVersionResponse> getExamVersions(Long examId, Authentication authentication) {
        Exam exam = examRepository.findById(examId)
                .orElseThrow(() -> new ResourceNotFoundException("Exam not found: " + examId));
        User user = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + authentication.getName()));
        verifyExamOwnership(exam, user, PermissionConstants.EXAM_CREATE);

        return examVersionRepository.findByExamIdOrderByVersionNoDesc(examId).stream()
                .map(v -> ExamVersionResponse.builder()
                        .id(v.getId())
                        .examId(exam.getId())
                        .versionNo(v.getVersionNo())
                        .status(v.getStatus() != null ? v.getStatus().name() : null)
                        .notes(v.getNotes())
                        .integrityTag(v.getIntegrityTag())
                        .createdAt(v.getCreatedAt())
                        .build())
                .collect(Collectors.toList());
    }

    private ExamQuestionResponse toQuestionResponse(ExamQuestion examQuestion) {
        return toQuestionResponse(examQuestion, true);
    }

    private ExamQuestionResponse toQuestionResponse(ExamQuestion examQuestion, boolean includeCorrectness) {
        return ExamQuestionResponse.builder()
                .examQuestionId(examQuestion.getId())
                .questionId(examQuestion.getQuestion().getId())
                .orderIndex(examQuestion.getOrderIndex())
                .score(examQuestion.getScore())
                .subjectId(examQuestion.getQuestion().getSubject().getId())
                .topicId(examQuestion.getQuestion().getTopic() == null ? null : examQuestion.getQuestion().getTopic().getId())
                .content(examQuestion.getQuestion().getContent())
                .imageUrl(examQuestion.getQuestion().getImageUrl())
                .type(examQuestion.getQuestion().getType() == null ? null : examQuestion.getQuestion().getType().name())
                .difficulty(examQuestion.getQuestion().getDifficulty() == null ? null : examQuestion.getQuestion().getDifficulty().name())
                .answers(examQuestion.getQuestion().getAnswers().stream()
                        .map(answer -> ExamQuestionResponse.AnswerOptionResponse.builder()
                                .id(answer.getId())
                                .content(answer.getContent())
                                // Chỉ trả cờ đúng/sai và giải thích cho giáo viên/quản trị.
                                .correct(includeCorrectness ? answer.getIsCorrect() : null)
                                .explanation(includeCorrectness ? answer.getExplanation() : null)
                                .build())
                        .collect(Collectors.toList()))
                .build();
    }
}
