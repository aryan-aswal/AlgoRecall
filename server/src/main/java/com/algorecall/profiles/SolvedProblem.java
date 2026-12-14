package com.algorecall.profiles;

import java.time.Instant;

/**
 * A problem the user solved on a coding site.
 *
 * @param slug       site slug (normalized: trimmed, lower-case)
 * @param title      display title (may be null)
 * @param frontendId LeetCode question number (null when unknown / GfG)
 * @param solvedAt   accepted-submission time (null when the site does not say)
 * @param difficulty site difficulty label as given (e.g. "Medium", "Basic"); may be null
 */
public record SolvedProblem(String slug, String title, Integer frontendId, Instant solvedAt, String difficulty) {
}
