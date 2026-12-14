package com.algorecall.ai;

import com.algorecall.model.Problem;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;

class ScheduleValidatorTest {

    private final ObjectMapper om = new ObjectMapper();
    // 2026-12-14 is a Monday
    private final LocalDate start = LocalDate.of(2026, 12, 14);

    private List<Candidate> candidates(int n) {
        return LongStream.rangeClosed(1, n)
                .mapToObj(i -> new Candidate(i, "P" + i,
                        i % 3 == 0 ? Problem.Difficulty.HARD : i % 2 == 0 ? Problem.Difficulty.MEDIUM : Problem.Difficulty.EASY,
                        "LEETCODE", "Array"))
                .toList();
    }

    private PlanParameters params(LocalDate end, int perDay, int total, List<DayOfWeek> rest,
                                  Map<Problem.Difficulty, Integer> targets) {
        return new PlanParameters("n", "d", start, end, perDay, total, targets, List.of(), List.of(),
                List.of(1, 3), "09:00", rest, PlanParameterNormalizer.studyDates(start, end, rest));
    }

    private JsonNode json(String s) throws Exception {
        return om.readTree(s);
    }

    @Test
    void keepsValidEntries_dropsUnknownDuplicateAndBadDates_thenTopsUp() throws Exception {
        PlanParameters p = params(start.plusDays(6), 2, 6, List.of(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY), Map.of());
        JsonNode raw = json("""
                {"schedule":[
                  {"date":"2026-12-14","problemIds":[1,2]},
                  {"date":"2026-12-15","problemIds":[3,999,1]},
                  {"date":"2026-12-19","problemIds":[4]},
                  {"date":"2025-01-01","problemIds":[5]},
                  {"date":"not-a-date","problemIds":["6"]}
                ]}""");
        List<String> warnings = new ArrayList<>();

        SortedMap<LocalDate, List<Long>> out = ScheduleValidator.validate(raw, candidates(20), p, warnings);

        List<Long> all = out.values().stream().flatMap(List::stream).toList();
        assertThat(all).hasSize(6).doesNotHaveDuplicates().contains(1L, 2L, 3L, 4L, 5L, 6L);
        assertThat(out.get(LocalDate.of(2026, 12, 14))).startsWith(1L, 2L);
        assertThat(out.keySet()).allSatisfy(d -> {
            assertThat(d).isBetween(start, start.plusDays(6));
            assertThat(d.getDayOfWeek()).isNotIn(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY);
        });
        assertThat(String.join("\n", warnings))
                .contains("weren't in the candidate list")
                .contains("duplicate")
                .contains("invalid dates");
    }

    @Test
    void emptyAiOutput_isFullyToppedUpOnLeastLoadedDays() {
        PlanParameters p = params(start.plusDays(4), 2, 10, List.of(), Map.of());
        List<String> warnings = new ArrayList<>();

        SortedMap<LocalDate, List<Long>> out = ScheduleValidator.validate(null, candidates(30), p, warnings);

        assertThat(out).hasSize(5);
        assertThat(out.values()).allSatisfy(l -> assertThat(l).hasSize(2));
        assertThat(warnings).anyMatch(w -> w.contains("10 more were added automatically"));
    }

    @Test
    void topUp_prefersDifficultyDeficit() throws Exception {
        Map<Problem.Difficulty, Integer> targets = new EnumMap<>(Problem.Difficulty.class);
        targets.put(Problem.Difficulty.HARD, 2);
        targets.put(Problem.Difficulty.EASY, 2);
        PlanParameters p = params(start.plusDays(1), 2, 4, List.of(), targets);
        // AI only picked two EASY problems (1 and 5)
        JsonNode raw = json("{\"schedule\":[{\"date\":\"2026-12-14\",\"problemIds\":[1,5]}]}");

        SortedMap<LocalDate, List<Long>> out = ScheduleValidator.validate(raw, candidates(12), p, new ArrayList<>());

        List<Long> all = out.values().stream().flatMap(List::stream).toList();
        assertThat(all).hasSize(4);
        assertThat(all.stream().filter(id -> id % 3 == 0).count()).isEqualTo(2); // two HARD added
        // least-loaded day gets the top-up
        assertThat(out.get(LocalDate.of(2026, 12, 15))).hasSize(2);
    }

    @Test
    void trimsWhenAiReturnsTooMany() throws Exception {
        PlanParameters p = params(start.plusDays(1), 2, 3, List.of(), Map.of());
        JsonNode raw = json("""
                {"schedule":[{"date":"2026-12-14","problemIds":[1,2]},{"date":"2026-12-15","problemIds":[3,4]}]}""");
        List<String> warnings = new ArrayList<>();

        SortedMap<LocalDate, List<Long>> out = ScheduleValidator.validate(raw, candidates(10), p, warnings);

        assertThat(out.get(LocalDate.of(2026, 12, 14))).containsExactly(1L, 2L);
        assertThat(out.get(LocalDate.of(2026, 12, 15))).containsExactly(3L);
        assertThat(warnings).anyMatch(w -> w.contains("trimmed"));
    }

    @Test
    void capsAtFiftyPerDay() throws Exception {
        PlanParameters p = params(start, 20, 60, List.of(), Map.of());
        StringBuilder ids = new StringBuilder();
        for (int i = 1; i <= 60; i++) ids.append(i == 1 ? "" : ",").append(i);
        JsonNode raw = json("{\"schedule\":[{\"date\":\"2026-12-14\",\"problemIds\":[" + ids + "]}]}");
        List<String> warnings = new ArrayList<>();

        SortedMap<LocalDate, List<Long>> out = ScheduleValidator.validate(raw, candidates(100), p, warnings);

        assertThat(out.get(start)).hasSize(ScheduleValidator.MAX_PER_DAY);
        assertThat(warnings).anyMatch(w -> w.contains("fit in the date range"));
    }

    @Test
    void notEnoughCandidates_warns() {
        PlanParameters p = params(start.plusDays(9), 2, 20, List.of(), Map.of());
        List<String> warnings = new ArrayList<>();

        SortedMap<LocalDate, List<Long>> out = ScheduleValidator.validate(null, candidates(5), p, warnings);

        assertThat(out.values().stream().mapToInt(List::size).sum()).isEqualTo(5);
        assertThat(warnings).anyMatch(w -> w.contains("suitable problems were available"));
    }
}
