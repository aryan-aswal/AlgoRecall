package com.algorecall.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.*;

import java.util.List;

/**
 * JSON study-plan import, format version 1. Validation is done by the import resolver (not bean
 * validation) so that the preview endpoint can report every problem at once.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ImportStudyPlanRequest {

    private Integer version;
    private String name;
    private String description;
    /** Optional "HH:mm". */
    private String reminderTime;
    /** Optional; defaults to [1,3,7,30]. Each 1..365. */
    private List<Integer> revisionIntervals;
    private List<ScheduleDay> schedule;

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class ScheduleDay {
        /** ISO date yyyy-MM-dd (kept as text so invalid values are reported per entry). */
        private String date;
        private List<ProblemRef> problems;
    }

    /** A reference to a catalog problem: id, url, platform+number, or title (+ optional platform). */
    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class ProblemRef {
        private Long id;
        private String url;
        private String platform;
        private Integer number;
        private String title;
    }
}
