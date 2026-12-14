package com.algorecall.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.*;

import java.util.List;

/**
 * Partial update of a study plan: null fields are left unchanged.
 * {@code reminderTime} = "" clears the reminder. Changing {@code revisionIntervals} reschedules
 * future pending revisions of every problem in the plan.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UpdateStudyPlanRequest {

    @Size(max = 100, message = "Name must be at most 100 characters")
    @Pattern(regexp = "(?s).*\\S.*", message = "Name must not be blank")
    private String name;

    private String description;

    @Pattern(regexp = "^$|^([01]\\d|2[0-3]):[0-5]\\d$", message = "Reminder time must be HH:mm or empty")
    private String reminderTime;

    @Size(min = 1, message = "At least one revision interval is required")
    private List<@NotNull(message = "Revision interval must not be null")
                 @Positive(message = "Revision interval must be a positive number of days")
                 @Max(value = 365, message = "Revision interval must be at most 365 days") Integer> revisionIntervals;
}
