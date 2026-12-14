package com.algorecall.profiles;

import com.algorecall.model.Problem;
import com.algorecall.model.RevisionSchedule;
import com.algorecall.model.StudyPlanProblem;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class RevisionMatcherTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 14);
    private long ids = 1;

    private RevisionSchedule rev(Problem p, long sppId, int number, LocalDate scheduled) {
        return RevisionSchedule.builder()
                .id(ids++)
                .problem(p)
                .studyPlanProblem(StudyPlanProblem.builder().id(sppId).problem(p).build())
                .revisionNumber(number)
                .scheduledDate(scheduled)
                .status(RevisionSchedule.Status.PENDING)
                .build();
    }

    private static Problem lc(String slug) {
        return Problem.builder().id((long) slug.hashCode()).title(slug).platform("LEETCODE").slug(slug)
                .url("https://leetcode.com/problems/" + slug + "/").build();
    }

    private static Problem gfg(String slug) {
        // GfG catalog rows may lack a slug: the URL is used instead
        return Problem.builder().id((long) slug.hashCode()).title(slug).platform("GFG")
                .url("https://www.geeksforgeeks.org/problems/" + slug + "/1").build();
    }

    private static List<RevisionMatcher.Completion> lcMatch(List<RevisionSchedule> due, Map<String, List<LocalDate>> solves) {
        return RevisionMatcher.match(due, "LEETCODE", solves, Set.of(), Map.of(), TODAY);
    }

    @Test
    void solveOnOrAfterScheduledDate_completesWithSolveDate() {
        RevisionSchedule overdue = rev(lc("two-sum"), 10, 2, TODAY.minusDays(3));
        List<RevisionMatcher.Completion> result = lcMatch(List.of(overdue),
                Map.of("two-sum", List.of(TODAY.minusDays(5), TODAY.minusDays(1), TODAY)));
        assertThat(result).hasSize(1);
        // earliest qualifying solve
        assertThat(result.get(0).completedAt()).isEqualTo(TODAY.minusDays(1));
    }

    @Test
    void solveOnScheduledDay_counts() {
        RevisionSchedule due = rev(lc("two-sum"), 10, 2, TODAY);
        assertThat(lcMatch(List.of(due), Map.of("two-sum", List.of(TODAY)))).hasSize(1);
    }

    @Test
    void solveBeforeScheduledDate_doesNotComplete() {
        RevisionSchedule due = rev(lc("two-sum"), 10, 2, TODAY);
        assertThat(lcMatch(List.of(due), Map.of("two-sum", List.of(TODAY.minusDays(1))))).isEmpty();
    }

    @Test
    void futureRevisions_areNeverCompleted() {
        RevisionSchedule future = rev(lc("two-sum"), 10, 2, TODAY.plusDays(1));
        assertThat(lcMatch(List.of(future), Map.of("two-sum", List.of(TODAY, TODAY.plusDays(1))))).isEmpty();
    }

    @Test
    void nonPendingRevisions_areIgnored() {
        RevisionSchedule skipped = rev(lc("two-sum"), 10, 2, TODAY);
        skipped.setStatus(RevisionSchedule.Status.SKIPPED);
        assertThat(lcMatch(List.of(skipped), Map.of("two-sum", List.of(TODAY)))).isEmpty();
    }

    @Test
    void otherSlugsAndPlatforms_areIgnored() {
        RevisionSchedule lcRev = rev(lc("two-sum"), 10, 2, TODAY);
        RevisionSchedule gfgRev = rev(gfg("two-sum"), 11, 2, TODAY);
        List<RevisionMatcher.Completion> result = lcMatch(List.of(lcRev, gfgRev), Map.of("three-sum", List.of(TODAY)));
        assertThat(result).isEmpty();
        result = lcMatch(List.of(lcRev, gfgRev), Map.of("two-sum", List.of(TODAY)));
        assertThat(result).extracting(c -> c.revision().getId()).containsExactly(lcRev.getId());
    }

    @Test
    void onlyLowestNumberedDueRevisionPerPlanProblem() {
        Problem p = lc("two-sum");
        RevisionSchedule r2 = rev(p, 10, 2, TODAY.minusDays(10));
        RevisionSchedule r3 = rev(p, 10, 3, TODAY);
        List<RevisionMatcher.Completion> result = lcMatch(List.of(r3, r2), Map.of("two-sum", List.of(TODAY)));
        assertThat(result).extracting(c -> c.revision().getRevisionNumber()).containsExactly(2);
    }

    @Test
    void sameProblemInTwoPlans_completesBoth() {
        Problem p = lc("two-sum");
        RevisionSchedule a = rev(p, 10, 2, TODAY);
        RevisionSchedule b = rev(p, 20, 1, TODAY.minusDays(1));
        assertThat(lcMatch(List.of(a, b), Map.of("two-sum", List.of(TODAY)))).hasSize(2);
    }

    @Test
    void solveAlreadyUsedByEarlierCompletion_isNotReused() {
        // #2 was completed today (by hand or a previous sync); #3 (overdue) must not reuse today's solve
        RevisionSchedule r3 = rev(lc("two-sum"), 10, 3, TODAY.minusDays(1));
        List<RevisionMatcher.Completion> result = RevisionMatcher.match(List.of(r3), "LEETCODE",
                Map.of("two-sum", List.of(TODAY)), Set.of(), Map.of(10L, TODAY), TODAY);
        assertThat(result).isEmpty();
        // a solve on a later day than the last completion is fine
        result = RevisionMatcher.match(List.of(r3), "LEETCODE",
                Map.of("two-sum", List.of(TODAY)), Set.of(), Map.of(10L, TODAY.minusDays(2)), TODAY);
        assertThat(result).hasSize(1);
    }

    @Test
    void gfg_matchesBySlugFromUrl_andUndatedNewSolvesCompleteToday() {
        RevisionSchedule overdue = rev(gfg("kadanes-algorithm-1587115620"), 10, 1, TODAY.minusDays(2));
        List<RevisionMatcher.Completion> result = RevisionMatcher.match(List.of(overdue), "GFG", Map.of(),
                Set.of("kadanes-algorithm-1587115620"), Map.of(), TODAY);
        assertThat(result).hasSize(1);
        assertThat(result.get(0).completedAt()).isEqualTo(TODAY);
    }

    @Test
    void gfg_undatedSolveNotNew_doesNothing() {
        RevisionSchedule due = rev(gfg("kadanes-algorithm-1587115620"), 10, 1, TODAY);
        assertThat(RevisionMatcher.match(List.of(due), "GFG", Map.of(), Set.of(), Map.of(), TODAY)).isEmpty();
    }
}
