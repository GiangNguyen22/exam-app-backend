package com.android.app.exam_app_backend;

import com.android.app.exam_app_backend.entity.Exam;
import com.android.app.exam_app_backend.entity.ExamRelease;
import com.android.app.exam_app_backend.entity.ExamVersion;
import com.android.app.exam_app_backend.entity.StudentGroup;
import com.android.app.exam_app_backend.entity.StudentGroupMember;
import com.android.app.exam_app_backend.entity.User;
import com.android.app.exam_app_backend.entity.enums.ExamStatus;
import com.android.app.exam_app_backend.entity.enums.ReleaseStatus;
import com.android.app.exam_app_backend.payload.ExamResponse;
import com.android.app.exam_app_backend.repository.ExamReleaseRepository;
import com.android.app.exam_app_backend.repository.ExamRepository;
import com.android.app.exam_app_backend.repository.ExamVersionRepository;
import com.android.app.exam_app_backend.repository.StudentGroupMemberRepository;
import com.android.app.exam_app_backend.repository.StudentGroupRepository;
import com.android.app.exam_app_backend.repository.UserRepository;
import com.android.app.exam_app_backend.service.ExamService;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;

@SpringBootTest
class ExamServiceStudentExamVisibilityTest {

    @Autowired
    private ExamService examService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ExamRepository examRepository;

    @Autowired
    private ExamVersionRepository examVersionRepository;

    @Autowired
    private ExamReleaseRepository examReleaseRepository;

    @Autowired
    private StudentGroupRepository studentGroupRepository;

    @Autowired
    private StudentGroupMemberRepository studentGroupMemberRepository;

    @Test
    void shouldReturnExamForStudentAssignedToReleasedExamGroup() {
        User student = userRepository.findByUsername("student1").orElseThrow();
        User teacher = userRepository.findByUsername("teacher1").orElseThrow();

        StudentGroup group = new StudentGroup();
        group.setName("Assigned Group " + System.currentTimeMillis());
        group.setDescription("For student exam visibility test");
        group = studentGroupRepository.save(group);
        studentGroupMemberRepository.save(createMember(student, group));

        Exam savedExam = createApprovedExamWithRelease(
                "EXAM-" + System.currentTimeMillis(),
                "Exam assigned to group",
                teacher,
                List.of(group),
                LocalDateTime.now().minusMinutes(5),
                LocalDateTime.now().plusMinutes(30)
        );

        Authentication auth = new UsernamePasswordAuthenticationToken(
                "student1",
                null,
                List.of(new SimpleGrantedAuthority("ROLE_STUDENT"))
        );

        ExamResponse response = examService.getExamForStudent(savedExam.getId(), auth);

        Assertions.assertNotNull(response);
        Assertions.assertEquals(savedExam.getId(), response.getId());
        Assertions.assertTrue(response.getGroupIds().contains(group.getId()));
    }

    @Test
    void shouldRejectExamWhenStudentIsNotInAssignedGroup() {
        User teacher = userRepository.findByUsername("teacher1").orElseThrow();

        StudentGroup anotherGroup = new StudentGroup();
        anotherGroup.setName("Other Group " + System.currentTimeMillis());
        anotherGroup.setDescription("Not assigned to student");
        anotherGroup = studentGroupRepository.save(anotherGroup);

        Exam savedExam = createApprovedExamWithRelease(
                "EXAM-OTHER-" + System.currentTimeMillis(),
                "Exam not assigned to this student",
                teacher,
                List.of(anotherGroup),
                LocalDateTime.now().minusMinutes(5),
                LocalDateTime.now().plusMinutes(30)
        );

        Authentication auth = new UsernamePasswordAuthenticationToken(
                "student1",
                null,
                List.of(new SimpleGrantedAuthority("ROLE_STUDENT"))
        );

        Assertions.assertThrows(ResponseStatusException.class,
                () -> examService.getExamForStudent(savedExam.getId(), auth));
    }

    @Test
    void shouldNotReturnScheduledExamWithNoReleasesForStudent() {
        User student = userRepository.findByUsername("student1").orElseThrow();
        User teacher = userRepository.findByUsername("teacher1").orElseThrow();

        StudentGroup group = new StudentGroup();
        group.setName("Target Group " + System.currentTimeMillis());
        group.setDescription("Used to be in assigned group");
        group = studentGroupRepository.save(group);
        studentGroupMemberRepository.save(createMember(student, group));

        Exam exam = new Exam();
        exam.setCode("EXAM-UNRELEASED-" + System.currentTimeMillis());
        exam.setTitle("Exam without any release");
        exam.setDurationMinutes(45);
        exam.setScorePerQuestion(BigDecimal.ONE);
        exam.setMaxAttempts(1);
        exam.setCreatedBy(teacher);
        exam.setStartTime(LocalDateTime.now().minusMinutes(5));
        exam.setEndTime(LocalDateTime.now().plusMinutes(30));
        exam.setGroups(new HashSet<>(List.of(group)));
        Exam savedExam = examRepository.save(exam);

        Authentication auth = new UsernamePasswordAuthenticationToken(
                "student1",
                null,
                List.of(new SimpleGrantedAuthority("ROLE_STUDENT"))
        );

        List<ExamResponse> scheduledExams = examService.getScheduledExams(auth);

        Assertions.assertFalse(scheduledExams.stream().anyMatch(e -> e.getId().equals(savedExam.getId())));
    }

    @Test
    void shouldReturnScheduledExamOnceWhenStudentBelongsToMultipleAssignedGroups() {
        User student = userRepository.findByUsername("student1").orElseThrow();
        User teacher = userRepository.findByUsername("teacher1").orElseThrow();

        StudentGroup groupA = new StudentGroup();
        groupA.setName("Group A " + System.currentTimeMillis());
        groupA.setDescription("Assigned group A");
        groupA = studentGroupRepository.save(groupA);

        StudentGroup groupB = new StudentGroup();
        groupB.setName("Group B " + System.currentTimeMillis());
        groupB.setDescription("Assigned group B");
        groupB = studentGroupRepository.save(groupB);

        studentGroupMemberRepository.saveAll(List.of(
                createMember(student, groupA),
                createMember(student, groupB)
        ));

        Exam savedExam = createApprovedExamWithRelease(
                "EXAM-MULTI-GROUP-" + System.currentTimeMillis(),
                "Exam assigned to multiple groups",
                teacher,
                List.of(groupA, groupB),
                LocalDateTime.now().minusMinutes(5),
                LocalDateTime.now().plusMinutes(60)
        );

        Authentication auth = new UsernamePasswordAuthenticationToken(
                "student1",
                null,
                List.of(new SimpleGrantedAuthority("ROLE_STUDENT"))
        );

        List<ExamResponse> scheduledExams = examService.getScheduledExams(auth);

        Assertions.assertEquals(1, scheduledExams.stream().filter(e -> e.getId().equals(savedExam.getId())).count());
    }

    @Test
    void shouldReturnUpcomingExamAssignedToStudentGroupEvenBeforeStartTime() {
        User student = userRepository.findByUsername("student1").orElseThrow();
        User teacher = userRepository.findByUsername("teacher1").orElseThrow();

        StudentGroup group = new StudentGroup();
        group.setName("Future Exam Group " + System.currentTimeMillis());
        group.setDescription("Upcoming exam assignment");
        group = studentGroupRepository.save(group);
        studentGroupMemberRepository.save(createMember(student, group));

        Exam savedExam = createApprovedExamWithRelease(
                "EXAM-UPCOMING-" + System.currentTimeMillis(),
                "Upcoming assigned exam",
                teacher,
                List.of(group),
                LocalDateTime.now().plusDays(1),
                LocalDateTime.now().plusDays(1).plusHours(2)
        );

        Authentication auth = new UsernamePasswordAuthenticationToken(
                "student1",
                null,
                List.of(new SimpleGrantedAuthority("ROLE_STUDENT"))
        );

        List<ExamResponse> upcoming = examService.getMyValidAndUpcomingExams(auth);

        Assertions.assertTrue(upcoming.stream().anyMatch(e -> e.getId().equals(savedExam.getId())));
    }

    private Exam createApprovedExamWithRelease(String code,
                                               String title,
                                               User creator,
                                               List<StudentGroup> groups,
                                               LocalDateTime startTime,
                                               LocalDateTime endTime) {
        Exam exam = new Exam();
        exam.setCode(code);
        exam.setTitle(title);
        exam.setDurationMinutes(30);
        exam.setScorePerQuestion(BigDecimal.ONE);
        exam.setMaxAttempts(1);
        exam.setCreatedBy(creator);
        exam.setStartTime(startTime);
        exam.setEndTime(endTime);
        exam.setGroups(new HashSet<>(groups));
        Exam savedExam = examRepository.save(exam);

        boolean upcoming = startTime.isAfter(LocalDateTime.now());
        ExamVersion version = ExamVersion.builder()
                .exam(savedExam)
                .versionNo(1)
                .status(upcoming ? ExamStatus.SCHEDULED : ExamStatus.RELEASED)
                .notes("Released for visibility test")
                .build();
        version = examVersionRepository.save(version);
        savedExam.setCurrentVersion(version);
        savedExam = examRepository.save(savedExam);

        for (StudentGroup group : groups) {
            ExamRelease release = ExamRelease.builder()
                    .examVersion(version)
                    .studentGroup(group)
                    .startTime(startTime)
                    .endTime(endTime)
                    .status(upcoming ? ReleaseStatus.SCHEDULED : ReleaseStatus.RELEASED)
                    .releasedBy(creator)
                    .releasedAt(LocalDateTime.now())
                    .build();
            examReleaseRepository.save(release);
        }

        return savedExam;
    }

    private StudentGroupMember createMember(User user, StudentGroup group) {
        StudentGroupMember member = new StudentGroupMember();
        member.setUser(user);
        member.setGroup(group);
        return member;
    }
}
