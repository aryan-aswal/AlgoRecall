package com.algorecall.profiles;

import com.algorecall.model.RevisionSchedule;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Decides which due revisions a site's solved data completes. Pure logic (no I/O).
 * <p>
 * Rules, consistent with completing a revision by hand ({@code RevisionController}):
 * <ul>
 *   <li>only PENDING revisions scheduled on or before today; never future ones;</li>
 *   <li>at most one revision per study-plan problem per sync: its lowest-numbered due one;</li>
 *   <li>dated solve: completes when the solve date (app zone) is on/after the revision's scheduled date,
 *       not after today, and strictly after the problem's latest earlier completion (so one solve never
 *       completes two revisions); completedAt = that solve date (the earliest qualifying one);</li>
 *   <li>undated solve (GfG without a timestamp): only for slugs that newly appeared in the solved list
 *       since the previous sync; completedAt = today.</li>
 * </ul>
 */
public final class RevisionMatcher {

    private RevisionMatcher() {
    }

    public record Completion(RevisionSchedule revision, LocalDate completedAt) {
    }

    /**
     * @param duePending         PENDING revisions of the user scheduled on/before today (any platform)
     * @param platform           "LEETCODE" or "GFG": only revisions of that platform's problems are considered
     * @param solveDates         normalized slug → solve dates in the app zone (dated evidence)
     * @param undatedNewSolves   normalized slugs newly solved since the previous sync, without a date
     * @param lastCompletedBySpp study-plan problem id → latest completedAt of its COMPLETED revisions
     * @param today              today in the app zone
     */
    public static List<Completion> match(List<RevisionSchedule> duePending, String platform,
                                         Map<String, List<LocalDate>> solveDates, Set<String> undatedNewSolves,
                                         Map<Long, LocalDate> lastCompletedBySpp, LocalDate today) {
        Map<Object, RevisionSchedule> firstDueBySpp = new LinkedHashMap<>();
        duePending.stream()
                .filter(rs -> rs.getStatus() == RevisionSchedule.Status.PENDING)
                .filter(rs -> rs.getScheduledDate() != null && !rs.getScheduledDate().isAfter(today))
                .filter(rs -> platform.equals(ProblemKeys.platformOf(rs.getProblem())))
                .sorted(Comparator.comparing(RevisionSchedule::getScheduledDate)
                        .thenComparing(rs -> rs.getRevisionNumber() == null ? Integer.MAX_VALUE : rs.getRevisionNumber()))
                .forEach(rs -> firstDueBySpp.merge(sppKey(rs), rs, (a, b) -> lowerNumber(a, b)));

        List<Completion> completions = new ArrayList<>();
        for (RevisionSchedule rs : firstDueBySpp.values()) {
            String key = ProblemKeys.keyOf(rs.getProblem());
            if (key == null) continue;
            LocalDate floor = rs.getScheduledDate();
            LocalDate lastCompleted = rs.getStudyPlanProblem() == null ? null
                    : lastCompletedBySpp.get(rs.getStudyPlanProblem().getId());
            if (lastCompleted != null && !lastCompleted.plusDays(1).isBefore(floor)) {
                floor = lastCompleted.plusDays(1);
            }
            LocalDate earliest = null;
            for (LocalDate d : solveDates.getOrDefault(key, List.of())) {
                if (d == null || d.isBefore(floor) || d.isAfter(today)) continue;
                if (earliest == null || d.isBefore(earliest)) earliest = d;
            }
            if (earliest != null) {
                completions.add(new Completion(rs, earliest));
            } else if (undatedNewSolves.contains(key) && !today.isBefore(floor)) {
                completions.add(new Completion(rs, today));
            }
        }
        return completions;
    }

    private static Object sppKey(RevisionSchedule rs) {
        if (rs.getStudyPlanProblem() != null && rs.getStudyPlanProblem().getId() != null) {
            return rs.getStudyPlanProblem().getId();
        }
        return rs; // unknown owner: treat on its own
    }

    private static RevisionSchedule lowerNumber(RevisionSchedule a, RevisionSchedule b) {
        int na = a.getRevisionNumber() == null ? Integer.MAX_VALUE : a.getRevisionNumber();
        int nb = b.getRevisionNumber() == null ? Integer.MAX_VALUE : b.getRevisionNumber();
        return nb < na ? b : a;
    }
}
