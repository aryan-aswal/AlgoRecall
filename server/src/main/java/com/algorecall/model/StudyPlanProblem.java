package com.algorecall.model;

import com.algorecall.config.TimeConfig;
import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.BatchSize;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "study_plan_problems",
       uniqueConstraints = @UniqueConstraint(columnNames = {"study_plan_id", "problem_id"}))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StudyPlanProblem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "study_plan_id", nullable = false)
    private StudyPlan studyPlan;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "problem_id", nullable = false)
    private Problem problem;

    @Column(nullable = false)
    @Builder.Default
    private Integer orderIndex = 0;

    @Column(nullable = false)
    @Builder.Default
    private Boolean completed = false;

    /** Set by the service (app time zone); falls back to the app zone's today on persist. */
    @Column(nullable = false)
    private LocalDate dateAdded;

    // Revisions belong to the study-plan problem: removing it (or its plan) removes them.
    @OneToMany(mappedBy = "studyPlanProblem", cascade = CascadeType.REMOVE, orphanRemoval = true)
    @BatchSize(size = 100) // plan responses read every problem's revisions; avoid one query per problem
    @Builder.Default
    private List<RevisionSchedule> revisionSchedules = new ArrayList<>();

    @PrePersist
    void defaultDateAdded() {
        if (dateAdded == null) {
            dateAdded = LocalDate.now(TimeConfig.currentZone());
        }
    }
}
