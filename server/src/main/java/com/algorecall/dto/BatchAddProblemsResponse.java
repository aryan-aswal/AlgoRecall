package com.algorecall.dto;

import lombok.*;

import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BatchAddProblemsResponse {

    private StudyPlanResponse plan;
    private List<Skipped> skipped;

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class Skipped {
        private Long problemId;
        private String reason;
    }
}
