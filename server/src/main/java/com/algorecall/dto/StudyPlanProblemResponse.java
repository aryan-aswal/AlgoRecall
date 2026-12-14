package com.algorecall.dto;

import lombok.*;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * One problem of a study plan. {@code id} is the catalog problem id (same as {@link ProblemResponse#getId()});
 * {@code studyPlanProblemId} identifies the problem's entry within this plan.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StudyPlanProblemResponse {

    // ── Catalog problem fields (unchanged meaning) ──
    private Long id;
    private String title;
    private Integer problemNumber;
    private String url;
    private String platform;
    private String difficulty;
    private String topicTags;
    private String notes;
    private LocalDateTime createdAt;
    /** Day the problem is (or was) first attempted in this plan. */
    private LocalDate dateAdded;

    // ── Plan-entry fields ──
    private Long studyPlanProblemId;
    /** Same as dateAdded. */
    private LocalDate scheduledDate;
    private int completedRevisions;
    private int totalRevisions;
    /** True once revision #1 (the first attempt) is no longer PENDING. */
    private boolean started;
    /** Earliest PENDING revision date (may be overdue), or null when none is pending. */
    private LocalDate nextRevisionDate;
}
