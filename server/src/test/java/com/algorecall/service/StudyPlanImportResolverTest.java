package com.algorecall.service;

import com.algorecall.dto.ImportPreviewResponse;
import com.algorecall.dto.ImportStudyPlanRequest;
import com.algorecall.dto.ImportStudyPlanRequest.ProblemRef;
import com.algorecall.dto.ImportStudyPlanRequest.ScheduleDay;
import com.algorecall.mapper.ProblemMapper;
import com.algorecall.model.Problem;
import com.algorecall.repository.ProblemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.jpa.domain.Specification;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StudyPlanImportResolverTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 14);

    @Mock private ProblemRepository problemRepository;

    private StudyPlanImportResolver resolver;

    private final Problem twoSum = Problem.builder().id(1L).title("Two Sum").platform("LEETCODE")
            .problemNumber(1).slug("two-sum").url("https://leetcode.com/problems/two-sum").build();
    private final Problem climbing = Problem.builder().id(70L).title("Climbing Stairs").platform("LEETCODE")
            .problemNumber(70).slug("climbing-stairs").url("https://leetcode.com/problems/climbing-stairs").build();
    private final Problem knapsack = Problem.builder().id(300L).title("0 - 1 Knapsack Problem").platform("GFG")
            .slug("0-1-knapsack-problem0945")
            .url("https://www.geeksforgeeks.org/problems/0-1-knapsack-problem0945/1").build();
    private final Problem gfgTwoSum = Problem.builder().id(301L).title("Two Sum").platform("GFG")
            .slug("two-sum-gfg").url("https://www.geeksforgeeks.org/problems/two-sum-gfg/1").build();

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-14T10:00:00Z"), ZoneOffset.UTC);
        resolver = new StudyPlanImportResolver(problemRepository, new ProblemMapper(), clock);
        List<Problem> catalog = List.of(twoSum, climbing, knapsack, gfgTwoSum);
        // The resolver matches strictly in Java, so returning the whole catalog for every query is fine.
        lenient().when(problemRepository.findAll(any(Specification.class))).thenReturn(catalog);
        lenient().when(problemRepository.findAllById(anyIterable())).thenAnswer(inv -> {
            Set<Long> ids = new HashSet<>();
            ((Iterable<Long>) inv.getArgument(0)).forEach(ids::add);
            return catalog.stream().filter(p -> ids.contains(p.getId())).toList();
        });
    }

    private static ImportStudyPlanRequest plan(List<ScheduleDay> days) {
        return ImportStudyPlanRequest.builder().version(1).name("December DP Sprint").schedule(days).build();
    }

    private static ScheduleDay day(String date, ProblemRef... refs) {
        return new ScheduleDay(date, new ArrayList<>(List.of(refs)));
    }

    @Test
    void resolvesEveryRefKind_dedupesAndReportsUnresolved() {
        ImportStudyPlanRequest request = plan(List.of(
                day("2026-12-20",
                        ProblemRef.builder().platform("LEETCODE").number(70).build(),
                        ProblemRef.builder().title("No Such Problem").build()),
                day("2026-12-15",
                        ProblemRef.builder().id(1L).build(),
                        ProblemRef.builder().url("http://www.LeetCode.com/problems/climbing-stairs/?envType=study").build(),
                        ProblemRef.builder().platform("GFG").title("0 - 1 knapsack problem").build()),
                day("2026-12-21",
                        ProblemRef.builder().url("https://leetcode.com/problems/two-sum/").build())));

        StudyPlanImportResolver.Resolution res = resolver.resolve(request);
        ImportPreviewResponse preview = res.preview();

        assertThat(preview.getErrors()).isEmpty();
        assertThat(preview.getTotalProblems()).isEqualTo(6);
        assertThat(preview.getResolvedProblems()).isEqualTo(3);  // climbing (day 1), twoSum, knapsack
        assertThat(preview.getDuplicateProblems()).isEqualTo(2); // climbing (day 2), twoSum (day 3)
        assertThat(preview.getUnresolvedProblems()).isEqualTo(1);
        assertThat(preview.getFirstDate()).isEqualTo(LocalDate.of(2026, 12, 15));
        assertThat(preview.getLastDate()).isEqualTo(LocalDate.of(2026, 12, 21));
        assertThat(preview.getRevisionIntervals()).containsExactly(1, 3, 7, 30);

        ImportPreviewResponse.Item unresolved = preview.getDays().get(0).getProblems().get(1);
        assertThat(unresolved.getProblem()).isNull();
        assertThat(unresolved.getError()).contains("No problem titled 'No Such Problem'");
        assertThat(unresolved.getRef().getTitle()).isEqualTo("No Such Problem");

        ImportPreviewResponse.Item byUrl = preview.getDays().get(1).getProblems().get(1);
        assertThat(byUrl.getProblem().getId()).isEqualTo(70L);
        assertThat(byUrl.isDuplicate()).isTrue();
        assertThat(preview.getDays().get(1).getProblems().get(2).getProblem().getId()).isEqualTo(300L);
        assertThat(preview.getWarnings()).anyMatch(w -> w.contains("already appears in the plan"));

        // Entries: first occurrences only, ordered by date
        assertThat(res.entries()).extracting(e -> e.problem().getId()).containsExactly(1L, 300L, 70L);
        assertThat(res.entries()).extracting(StudyPlanImportResolver.Entry::date).containsExactly(
                LocalDate.of(2026, 12, 15), LocalDate.of(2026, 12, 15), LocalDate.of(2026, 12, 20));
        assertThat(res.unresolved()).hasSize(1);
    }

    @Test
    void ambiguousTitle_prefersLeetCode_withWarning() {
        StudyPlanImportResolver.Resolution res = resolver.resolve(plan(List.of(
                day("2026-12-14", ProblemRef.builder().title("  two   SUM ").build()))));

        assertThat(res.entries()).extracting(e -> e.problem().getId()).containsExactly(1L);
        assertThat(res.preview().getWarnings()).anyMatch(w -> w.contains("ambiguous") && w.contains("GFG"));
    }

    @Test
    void titleWithPlatform_filtersPlatform() {
        StudyPlanImportResolver.Resolution res = resolver.resolve(plan(List.of(
                day("2026-12-14", ProblemRef.builder().platform("gfg").title("Two Sum").build()))));

        assertThat(res.entries()).extracting(e -> e.problem().getId()).containsExactly(301L);
        assertThat(res.preview().getWarnings()).isEmpty();
    }

    @Test
    void failedEarlierKey_fallsThroughWithWarning() {
        StudyPlanImportResolver.Resolution res = resolver.resolve(plan(List.of(
                day("2026-12-14", ProblemRef.builder().id(999L).title("Climbing Stairs").build()))));

        assertThat(res.entries()).extracting(e -> e.problem().getId()).containsExactly(70L);
        assertThat(res.preview().getWarnings()).anyMatch(w -> w.contains("No problem with id 999")
                && w.contains("matched by title"));
    }

    @Test
    void gfgUrlWithoutSuffix_resolvesBySlug() {
        StudyPlanImportResolver.Resolution res = resolver.resolve(plan(List.of(
                day("2026-12-14", ProblemRef.builder()
                        .url("https://practice.geeksforgeeks.org/problems/0-1-knapsack-problem0945").build()))));

        assertThat(res.entries()).extracting(e -> e.problem().getId()).containsExactly(300L);
    }

    @Test
    void planLevelValidationErrors() {
        List<ProblemRef> tooMany = new ArrayList<>();
        for (int i = 0; i < 51; i++) tooMany.add(ProblemRef.builder().id(1L).build());
        ImportStudyPlanRequest request = ImportStudyPlanRequest.builder()
                .version(2).name(" ").reminderTime("9am").revisionIntervals(List.of(0, 3))
                .schedule(List.of(
                        day("2026-12-13", ProblemRef.builder().id(1L).build()),
                        day("not-a-date", ProblemRef.builder().id(70L).build()),
                        new ScheduleDay("2026-12-16", List.of()),
                        new ScheduleDay("2026-12-17", tooMany)))
                .build();

        List<String> errors = resolver.resolve(request).preview().getErrors();

        assertThat(errors).anyMatch(e -> e.contains("Unsupported version 2"));
        assertThat(errors).anyMatch(e -> e.contains("name is required"));
        assertThat(errors).anyMatch(e -> e.contains("reminderTime"));
        assertThat(errors).anyMatch(e -> e.contains("revisionIntervals"));
        assertThat(errors).anyMatch(e -> e.contains("2026-12-13 is in the past"));
        assertThat(errors).anyMatch(e -> e.contains("invalid date 'not-a-date'"));
        assertThat(errors).anyMatch(e -> e.contains("at least one problem"));
        assertThat(errors).anyMatch(e -> e.contains("at most 50 per day"));
    }

    @Test
    void emptyRefAndMissingSchedule() {
        ImportPreviewResponse p1 = resolver.resolve(plan(List.of(day("2026-12-14", new ProblemRef())))).preview();
        assertThat(p1.getDays().get(0).getProblems().get(0).getError()).contains("must include id, url");

        ImportPreviewResponse p2 = resolver.resolve(plan(null)).preview();
        assertThat(p2.getErrors()).anyMatch(e -> e.contains("schedule must contain at least one day"));
    }

    @Test
    void totalProblemLimit_skipsResolution() {
        List<ScheduleDay> days = new ArrayList<>();
        for (int d = 0; d < 41; d++) {
            List<ProblemRef> refs = new ArrayList<>();
            for (int i = 0; i < 50; i++) refs.add(ProblemRef.builder().id((long) i).build());
            days.add(new ScheduleDay(TODAY.plusDays(d).toString(), refs));
        }

        ImportPreviewResponse preview = resolver.resolve(plan(days)).preview();

        assertThat(preview.getErrors()).anyMatch(e -> e.contains("at most 2000"));
        assertThat(preview.getTotalProblems()).isEqualTo(2050);
        verify(problemRepository, never()).findAllById(anyIterable());
    }

    @Test
    void customIntervals_sortedDistinct() {
        ImportStudyPlanRequest request = plan(List.of(day("2026-12-14", ProblemRef.builder().id(1L).build())));
        request.setRevisionIntervals(List.of(30, 1, 7, 1, 14, 3));

        StudyPlanImportResolver.Resolution res = resolver.resolve(request);

        assertThat(res.intervals()).containsExactly(1, 3, 7, 14, 30);
        assertThat(res.preview().getRevisionIntervals()).containsExactly(1, 3, 7, 14, 30);
    }

    @Test
    void urlKey_normalization() {
        StudyPlanImportResolver.UrlKey key = StudyPlanImportResolver.UrlKey.parse(
                "HTTP://www.LeetCode.com/problems/Two-Sum/description/?envType=x#top");
        assertThat(key.platform()).isEqualTo("LEETCODE");
        assertThat(key.slug()).isEqualTo("two-sum");
        assertThat(key.key()).isEqualTo("leetcode.com/problems/two-sum/description");
        assertThat(StudyPlanImportResolver.UrlKey.parse("https://leetcode.com/problems/two-sum/").key())
                .isEqualTo(StudyPlanImportResolver.UrlKey.parse("http://www.leetcode.com/problems/two-sum").key());
        assertThat(StudyPlanImportResolver.UrlKey.parse("not a url")).isNull();
    }
}
