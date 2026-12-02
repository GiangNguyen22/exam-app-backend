package com.android.app.exam_app_backend.entity;

import com.android.app.exam_app_backend.entity.enums.ReleaseStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;
import javax.persistence.FetchType;
import javax.persistence.Index;
import javax.persistence.JoinColumn;
import javax.persistence.ManyToOne;
import javax.persistence.Table;
import javax.persistence.Version;
import java.time.LocalDateTime;

@Entity
@Table(name = "exam_releases",
        indexes = {
                @Index(name = "idx_exam_releases_version_id", columnList = "exam_version_id"),
                @Index(name = "idx_exam_releases_group_id", columnList = "student_group_id"),
                @Index(name = "idx_exam_releases_status", columnList = "status"),
                @Index(name = "idx_exam_releases_window", columnList = "start_time,end_time")
        }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ExamRelease extends BaseEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "exam_version_id", nullable = false)
    private ExamVersion examVersion;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "student_group_id", nullable = false)
    private StudentGroup studentGroup;

    @Column(name = "start_time", nullable = false)
    private LocalDateTime startTime;

    @Column(name = "end_time", nullable = false)
    private LocalDateTime endTime;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    @Builder.Default
    private ReleaseStatus status = ReleaseStatus.RELEASED;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "released_by", nullable = false)
    private User releasedBy;

    @Column(name = "released_at", nullable = false)
    private LocalDateTime releasedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "revoked_by")
    private User revokedBy;

    @Column(name = "revoked_at")
    private LocalDateTime revokedAt;

    @Column(name = "revoke_reason", columnDefinition = "TEXT")
    private String revokeReason;

    @Version
    @Column(name = "entity_version")
    private Long entityVersion;

    public boolean isWithinWindow(LocalDateTime moment) {
        if (moment == null) {
            return false;
        }
        return !moment.isBefore(startTime) && !moment.isAfter(endTime);
    }
}
