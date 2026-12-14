package com.algorecall.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.*;

import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class StudyPlanRequest {

    @NotBlank(message = "Name is required")
    private String name;

    private String description;

    @NotEmpty(message = "At least one problem is required")
    private List<Long> problemIds;

    @NotEmpty(message = "At least one revision interval is required")
    private List<@NotNull(message = "Revision interval must not be null")
                 @Positive(message = "Revision interval must be a positive number of days")
                 @Max(value = 365, message = "Revision interval must be at most 365 days") Integer> revisionIntervals;

    private String reminderTime;
}
