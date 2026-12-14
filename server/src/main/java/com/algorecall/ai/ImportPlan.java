package com.algorecall.ai;

import java.util.List;

/**
 * Plan JSON in the import format consumed by the study-plan import endpoint:
 * <pre>
 * { "version": 1, "name": "...", "description": "...", "reminderTime": "09:00",
 *   "revisionIntervals": [1,3,7,14,30],
 *   "schedule": [ { "date": "2026-12-15", "problems": [ { "id": 123 } ] } ] }
 * </pre>
 */
public record ImportPlan(int version,
                         String name,
                         String description,
                         String reminderTime,
                         List<Integer> revisionIntervals,
                         List<Day> schedule) {

    public static final int FORMAT_VERSION = 1;

    public record Day(String date, List<ProblemRef> problems) {
    }

    public record ProblemRef(long id) {
    }
}
