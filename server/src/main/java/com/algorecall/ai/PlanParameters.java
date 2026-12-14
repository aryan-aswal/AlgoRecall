package com.algorecall.ai;

import com.algorecall.model.Problem;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Validated, clamped plan parameters derived from the LLM's extraction step.
 *
 * @param difficultyTargets problem counts per difficulty summing to {@code totalProblems}; empty = no preference
 * @param studyDates        dates in [startDate, endDate] that are not rest days (never empty)
 */
public record PlanParameters(String name,
                             String description,
                             LocalDate startDate,
                             LocalDate endDate,
                             int problemsPerDay,
                             int totalProblems,
                             Map<Problem.Difficulty, Integer> difficultyTargets,
                             List<String> topics,
                             List<String> platforms,
                             List<Integer> revisionIntervals,
                             String reminderTime,
                             List<DayOfWeek> restDays,
                             List<LocalDate> studyDates) {

    public PlanParameters withTotalProblems(int total, Map<Problem.Difficulty, Integer> targets) {
        return new PlanParameters(name, description, startDate, endDate, problemsPerDay, total, targets,
                topics, platforms, revisionIntervals, reminderTime, restDays, studyDates);
    }
}
