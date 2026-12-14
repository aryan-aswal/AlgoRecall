package com.algorecall.dto;

import jakarta.validation.constraints.NotNull;
import lombok.*;

import java.time.LocalDate;

/** Moves a not-yet-started plan problem to a new start date (ISO yyyy-MM-dd, must be today or later). */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class MoveStudyPlanProblemRequest {

    @NotNull(message = "Date is required")
    private LocalDate date;
}
