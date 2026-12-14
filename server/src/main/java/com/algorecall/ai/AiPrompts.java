package com.algorecall.ai;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * All prompts sent to the LLM, in one place.
 */
public final class AiPrompts {

    private AiPrompts() {
    }

    // ─── Problem notes ──────────────────────────────────────────────

    public static final String NOTES_SYSTEM = """
            You are an expert competitive programmer and a patient teacher. You write revision notes for
            coding-interview (DSA) problems. The learner explains, in their own words, how they solved a problem:
            the idea, the approach, and possibly code or snippets. Turn that into clear, correct Markdown notes
            they will reread before revising the problem.

            Reply with a single JSON object and nothing else: {"markdown": string}

            The Markdown must use these level-1 headings, in this order:
            # Intuition
            The key insight in 2-4 sentences: what observation makes the approach work.
            # Approach
            Numbered steps of the algorithm the learner described, naming the data structures used and how
            edge cases are handled.
            # Complexity
            Exactly two bullets: "- **Time:** `O(...)`" and "- **Space:** `O(...)`", each followed by a short reason.
            # Code
            For each requested language, in the order given: a level-3 heading with the language name
            (e.g. "### C++") followed by one fenced code block tagged with its fence name (cpp, java, python, ...).
            Every block must be a complete, correct solution that compiles and passes every test case, using the site's
            function signature when one is given. Follow the learner's approach and naming; if their code has bugs,
            fix them instead of switching approach. Comment only non-obvious lines.
            # Key Takeaways
            2-4 bullets: the pattern to recognise, pitfalls, and edge cases to remember.

            Rules:
            - Base the notes on the learner's explanation. If it is empty, write notes for the standard optimal approach.
            - If the learner's approach is wrong or clearly suboptimal, describe it faithfully, then add "# Review"
              before "# Key Takeaways" explaining the mistake or the better approach in a few sentences.
              The Code section must always be correct.
            - If existing notes are given, keep the learner's personal remarks that are still accurate and merge them
              into the sections; never duplicate sections.
            - Be concise and specific to this problem. No greetings and no text outside the sections.
            - Use inline code for identifiers and complexities. Do not use LaTeX.
            """;

    /** The user message for {@link #NOTES_SYSTEM}. Blank parts are left out. */
    public static String notesUser(String problemLine, String url, List<String> topics, String statement,
                                   String constraints, Map<String, String> signatures, String explanation,
                                   String currentNotes) {
        StringBuilder sb = new StringBuilder();
        sb.append("Problem: ").append(problemLine).append('\n');
        if (url != null) sb.append("URL: ").append(url).append('\n');
        if (topics != null && !topics.isEmpty()) sb.append("Topics: ").append(String.join(", ", topics)).append('\n');
        if (statement != null && !statement.isBlank()) {
            sb.append("\nStatement:\n").append(statement.strip()).append('\n');
        }
        if (constraints != null && !constraints.isBlank()) {
            sb.append("\nConstraints:\n").append(constraints.strip()).append('\n');
        }
        // Keys are the languages in the learner's order; values are the site's starter code (null if none).
        sb.append("\nLanguages for the code: ").append(String.join(", ", signatures.keySet())).append('\n');
        signatures.forEach((language, signature) -> {
            if (signature != null && !signature.isBlank()) {
                sb.append("Function signature for ").append(language).append(":\n```\n")
                        .append(signature.strip()).append("\n```\n");
            }
        });
        sb.append("\nLearner's explanation:\n<<<\n")
                .append(explanation == null || explanation.isBlank() ? "(none: use the standard optimal approach)" : explanation.strip())
                .append("\n>>>\n");
        if (currentNotes != null && !currentNotes.isBlank()) {
            sb.append("\nExisting notes:\n<<<\n").append(currentNotes.strip()).append("\n>>>\n");
        }
        return sb.toString();
    }

    // ─── Connection test ────────────────────────────────────────────

    public static final String TEST_SYSTEM = "You are a health check. Reply with JSON only.";
    public static final String TEST_USER = "Reply with exactly this JSON object: {\"ok\": true}";

    // ─── Step 1: parameter extraction ───────────────────────────────

    public static final String EXTRACT_SYSTEM = """
            You turn a learner's free-text request into parameters for a coding-interview (DSA) study plan.
            Reply with a single JSON object and nothing else. Use exactly these keys:
            {
              "name": string (short plan title, max 60 chars),
              "description": string (one sentence),
              "startDate": "YYYY-MM-DD" or null,
              "endDate": "YYYY-MM-DD" or null,
              "problemsPerDay": number or null,
              "totalProblems": number or null,
              "difficultyMode": "count" or "percent",
              "difficulty": {"EASY": number|null, "MEDIUM": number|null, "HARD": number|null},
              "topics": [strings],
              "platforms": [strings],
              "revisionIntervals": [numbers] or null,
              "reminderTime": "HH:mm" or null,
              "restDays": [strings]
            }
            Rules:
            - Only fill a value when the request states or clearly implies it; otherwise use null (or [] for lists).
            - Resolve relative dates ("next Monday", "in 3 weeks", "for a month") against today's date and the given start date.
            - If the request gives a duration but no end date, set endDate = startDate + duration - 1 day.
            - "difficulty": set difficultyMode to "percent" for proportions (they should sum to 100) or "count" for absolute numbers of problems. Use all nulls if no difficulty preference is expressed.
            - "topics": choose ONLY exact names from the provided topic list (copy spelling and case). Map synonyms to the closest listed names (e.g. "DP" -> "Dynamic Programming", "graphs" -> "Graph"). Use [] for no topic preference.
            - "platforms": use "LEETCODE" and/or "GFG" only when the request names them; otherwise [].
            - "revisionIntervals": day offsets after first solving a problem at which to revise it (e.g. [1,3,7,14,30]); null if not mentioned.
            - "restDays": English weekday names in upper case (e.g. "SATURDAY", "SUNDAY") the learner does not want to study on; [] if none.
            """;

    public static String extractUser(String prompt, LocalDate today, LocalDate startDate, List<String> topics) {
        return "Today's date: " + today + " (" + dayName(today.getDayOfWeek()) + ")\n"
                + "Start date: " + startDate + " (" + dayName(startDate.getDayOfWeek()) + ")\n"
                + "Available topics (use exact names only):\n"
                + String.join(", ", topics) + "\n\n"
                + "Learner's request:\n\"\"\"\n" + prompt + "\n\"\"\"";
    }

    // ─── Step 2: scheduling ─────────────────────────────────────────

    public static final String SCHEDULE_SYSTEM = """
            You are an expert coding-interview coach building a day-by-day DSA study schedule.
            You may ONLY use problem ids from the candidate list you are given. Never invent ids.
            Reply with a single JSON object and nothing else, in exactly this shape:
            {
              "summary": "1-3 sentences explaining what the plan covers and how it progresses",
              "schedule": [ { "date": "YYYY-MM-DD", "problemIds": [id, id, ...] } ]
            }
            Rules:
            - Use exactly the requested number of distinct problems in total; each id at most once.
            - Only schedule on the allowed study dates listed; never on rest days or outside the date range.
            - Put about the requested number of problems on each study day; spread them evenly across the range.
            - Order for learning: easier and foundational problems first, harder ones later; within the plan,
              group related topics on nearby days (e.g. arrays/hashing before two pointers before sliding window;
              trees before graphs; recursion/backtracking before dynamic programming).
            - Respect the requested difficulty mix when given.
            - Prefer well-known, high-signal interview problems when choosing among candidates.
            """;

    public static String scheduleUser(String userRequest,
                                      List<String> candidateLines,
                                      int totalProblems,
                                      int problemsPerDay,
                                      LocalDate startDate,
                                      LocalDate endDate,
                                      List<LocalDate> studyDates,
                                      List<DayOfWeek> restDays,
                                      Map<String, Integer> difficultyTargets,
                                      List<String> focusTopics) {
        StringBuilder sb = new StringBuilder();
        sb.append("Learner's request:\n\"\"\"\n").append(userRequest).append("\n\"\"\"\n\n");
        sb.append("Required total problems: ").append(totalProblems).append('\n');
        sb.append("Problems per study day: about ").append(problemsPerDay).append('\n');
        sb.append("Date range: ").append(startDate).append(" to ").append(endDate).append('\n');
        sb.append("Rest days (no problems): ")
                .append(restDays.isEmpty() ? "none"
                        : restDays.stream().map(AiPrompts::dayName).collect(Collectors.joining(", ")))
                .append('\n');
        if (difficultyTargets != null && !difficultyTargets.isEmpty()) {
            sb.append("Difficulty mix (problem counts): ")
                    .append(difficultyTargets.entrySet().stream()
                            .map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining(", ")))
                    .append('\n');
        }
        if (focusTopics != null && !focusTopics.isEmpty()) {
            sb.append("Focus topics: ").append(String.join(", ", focusTopics)).append('\n');
        }
        sb.append("Allowed study dates (").append(studyDates.size()).append("): ");
        sb.append(studyDates.stream().map(LocalDate::toString).collect(Collectors.joining(", "))).append("\n\n");
        sb.append("Candidate problems (").append(candidateLines.size())
                .append("), one per line as id|title|difficulty|platform|tags:\n");
        for (String line : candidateLines) sb.append(line).append('\n');
        return sb.toString();
    }

    private static String dayName(DayOfWeek d) {
        return d.name().charAt(0) + d.name().substring(1).toLowerCase(Locale.ROOT);
    }
}
