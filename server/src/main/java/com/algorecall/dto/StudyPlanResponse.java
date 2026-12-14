package com.algorecall.dto;

import lombok.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StudyPlanResponse {

    private Long id;
    private String name;
    private String description;
    private Long userId;
    private String username;
    private List<StudyPlanProblemResponse> problems;
    private List<Integer> revisionIntervals;
    private String reminderTime;
    /** Earliest / latest problem start date (dateAdded) in the plan; null for an empty plan. */
    private LocalDate firstDate;
    private LocalDate lastDate;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
