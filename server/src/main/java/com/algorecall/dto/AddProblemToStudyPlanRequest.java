package com.algorecall.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.*;

import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AddProblemToStudyPlanRequest {

    @NotBlank(message = "Platform is required")
    private String platform;

    @NotNull(message = "Problem number is required")
    private Integer problemNumber;

    /** Optional; when empty the plan's stored intervals are used. */
    private List<@NotNull(message = "Revision interval must not be null")
                 @Positive(message = "Revision interval must be a positive number of days")
                 @Max(value = 365, message = "Revision interval must be at most 365 days") Integer> revisionIntervals;
}
