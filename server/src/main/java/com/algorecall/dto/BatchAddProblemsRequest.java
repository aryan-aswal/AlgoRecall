package com.algorecall.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.*;

import java.time.LocalDate;
import java.util.List;

/** Adds several catalog problems to a plan, each with an optional start date (default today). */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BatchAddProblemsRequest {

    @NotEmpty(message = "At least one problem is required")
    @Size(max = 500, message = "At most 500 problems can be added at once")
    private List<@NotNull(message = "Problem entry must not be null") @Valid Item> problems;

    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class Item {
        @NotNull(message = "problemId is required")
        private Long problemId;

        /** Optional start date; defaults to today and must not be in the past. */
        private LocalDate date;
    }
}
