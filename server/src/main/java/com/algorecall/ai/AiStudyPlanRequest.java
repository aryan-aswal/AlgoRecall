package com.algorecall.ai;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class AiStudyPlanRequest {

    @NotBlank(message = "Describe the plan you want")
    @Size(max = 4000, message = "Prompt must be at most 4000 characters")
    private String prompt;

    /** Optional; defaults to today and must not be in the past. */
    private LocalDate startDate;
}
