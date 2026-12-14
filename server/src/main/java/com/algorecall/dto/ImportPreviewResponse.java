package com.algorecall.dto;

import lombok.*;

import java.time.LocalDate;
import java.util.List;

/** Result of resolving an {@link ImportStudyPlanRequest} against the problem catalog (no writes). */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ImportPreviewResponse {

    private String name;
    private String description;
    private String reminderTime;
    /** Effective intervals: sorted, distinct (defaults applied). */
    private List<Integer> revisionIntervals;
    private List<Day> days;
    /** Number of problem references in the schedule. */
    private int totalProblems;
    /** References resolved to a problem that will be imported (duplicates excluded). */
    private int resolvedProblems;
    /** References that could not be resolved (they carry an error). */
    private int unresolvedProblems;
    /** References resolved to a problem already scheduled earlier in the file (dropped, see warnings). */
    private int duplicateProblems;
    private LocalDate firstDate;
    private LocalDate lastDate;
    private List<String> warnings;
    /** Plan-level validation errors; when non-empty the plan cannot be imported. */
    private List<String> errors;

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class Day {
        /** The date as given (yyyy-MM-dd when valid). */
        private String date;
        private List<Item> problems;
    }

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class Item {
        private ImportStudyPlanRequest.ProblemRef ref;
        private ProblemResponse problem;
        private String error;
        /** True when the problem already appears earlier in the plan; this occurrence is not imported. */
        private boolean duplicate;
    }
}
