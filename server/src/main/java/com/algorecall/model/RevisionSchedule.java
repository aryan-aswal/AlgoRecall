package com.algorecall.model;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;

@Entity
@Table(name = "revision_schedules", indexes = {@Index(name = "idx_rs_scheduled_status", columnList = "scheduled_date,status"), @Index(name = "idx_rs_scheduled_status_notified", columnList = "scheduled_date,status,notified")})
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RevisionSchedule {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "study_plan_problem_id", nullable = false)
    private StudyPlanProblem studyPlanProblem;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "problem_id", nullable = false)
    private Problem problem;

    @Column(nullable = false)
    private Integer revisionNumber;

    @Column(nullable = false)
    private LocalDate scheduledDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    @Builder.Default
    private Status status = Status.PENDING;

    @Column(length = 255)
    private String calendarEventId;

    @Builder.Default
    private Boolean notified = false;

    /** Date (in the app time zone) the revision was completed. Null for legacy rows / non-completed. */
    @Column(name = "completed_at")
    private LocalDate completedAt;

    /** Set when the revision was marked done automatically from a linked profile ("LEETCODE" / "GFG"). */
    @Column(length = 20)
    private String completedVia;

    public enum Status {
        PENDING, COMPLETED, SKIPPED
    }
}
