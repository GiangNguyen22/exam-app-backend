package com.android.app.exam_app_backend.repository;

import com.android.app.exam_app_backend.entity.ExamRelease;
import com.android.app.exam_app_backend.entity.enums.ReleaseStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface ExamReleaseRepository extends JpaRepository<ExamRelease, Long> {

    @Query("SELECT r FROM ExamRelease r " +
            "JOIN FETCH r.examVersion v " +
            "JOIN FETCH v.exam e " +
            "JOIN FETCH r.studentGroup g " +
            "JOIN FETCH r.releasedBy rb " +
            "LEFT JOIN FETCH r.revokedBy rvb " +
            "WHERE e.id = :examId ORDER BY r.createdAt DESC")
    List<ExamRelease> findByExamIdWithDetails(@Param("examId") Long examId);

    @Query("SELECT r FROM ExamRelease r " +
            "JOIN FETCH r.examVersion v " +
            "JOIN FETCH v.exam e " +
            "JOIN FETCH r.studentGroup g " +
            "JOIN FETCH r.releasedBy rb " +
            "LEFT JOIN FETCH r.revokedBy rvb " +
            "WHERE r.id = :releaseId")
    Optional<ExamRelease> findByIdWithDetails(@Param("releaseId") Long releaseId);

    @Query("SELECT r FROM ExamRelease r " +
            "JOIN FETCH r.examVersion v " +
            "JOIN FETCH v.exam e " +
            "JOIN FETCH r.studentGroup g " +
            "WHERE g.id IN :groupIds ORDER BY r.startTime ASC, r.createdAt DESC")
    List<ExamRelease> findByStudentGroupIdsWithDetails(@Param("groupIds") Collection<Long> groupIds);

    @Query("SELECT r FROM ExamRelease r " +
            "JOIN FETCH r.examVersion v " +
            "JOIN FETCH v.exam e " +
            "JOIN FETCH r.studentGroup g " +
            "WHERE e.id = :examId AND g.id IN :groupIds ORDER BY r.createdAt DESC")
    List<ExamRelease> findByExamIdAndStudentGroupIdsWithDetails(@Param("examId") Long examId,
                                                                 @Param("groupIds") Collection<Long> groupIds);

    List<ExamRelease> findByExamVersionIdAndStudentGroupIdAndStatusIn(Long examVersionId,
                                                                      Long studentGroupId,
                                                                      Collection<ReleaseStatus> statuses);

    List<ExamRelease> findByExamVersionId(Long examVersionId);

    List<ExamRelease> findByStatusIn(Collection<ReleaseStatus> statuses);
}
