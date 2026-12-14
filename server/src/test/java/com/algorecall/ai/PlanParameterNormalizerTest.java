package com.algorecall.ai;

import com.algorecall.model.Problem;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PlanParameterNormalizerTest {

    private final ObjectMapper om = new ObjectMapper();
    private final LocalDate today = LocalDate.of(2026, 12, 14);
    private final List<String> topics = List.of("Array", "Dynamic Programming", "Graph");

    private PlanParameters norm(String json, LocalDate requestedStart, List<String> warnings) throws Exception {
        return PlanParameterNormalizer.normalize(om.readTree(json), today, requestedStart, topics, warnings);
    }

    @Test
    void emptyExtraction_usesDefaults() throws Exception {
        PlanParameters p = norm("{}", null, new ArrayList<>());
        assertThat(p.startDate()).isEqualTo(today);
        assertThat(p.endDate()).isEqualTo(today.plusDays(29));
        assertThat(p.problemsPerDay()).isEqualTo(2);
        assertThat(p.totalProblems()).isEqualTo(60);
        assertThat(p.revisionIntervals()).containsExactly(1, 3, 7, 14, 30);
        assertThat(p.reminderTime()).isEqualTo("09:00");
        assertThat(p.name()).isEqualTo("AI Study Plan");
        assertThat(p.difficultyTargets()).isEmpty();
    }

    @Test
    void clampsAndMapsFields() throws Exception {
        List<String> warnings = new ArrayList<>();
        PlanParameters p = norm("""
                {"name":"DP sprint","startDate":"2026-12-01","endDate":"2028-01-01","problemsPerDay":50,
                 "totalProblems":5000,"topics":["dynamic programming","Heaps"],"platforms":["leetcode","x"],
                 "restDays":["sunday","SAT"],"reminderTime":"7:30","revisionIntervals":[7,1,1,0,3],
                 "difficultyMode":"percent","difficulty":{"EASY":20,"MEDIUM":50,"HARD":30}}""", null, warnings);

        assertThat(p.startDate()).isEqualTo(today); // past start ignored
        assertThat(p.endDate()).isEqualTo(today.plusDays(365));
        assertThat(p.problemsPerDay()).isEqualTo(20);
        assertThat(p.totalProblems()).isEqualTo(600);
        assertThat(p.topics()).containsExactly("Dynamic Programming");
        assertThat(p.platforms()).containsExactly("LEETCODE");
        assertThat(p.restDays()).containsExactly(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY);
        assertThat(p.studyDates()).noneMatch(d -> d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY);
        assertThat(p.reminderTime()).isEqualTo("07:30");
        assertThat(p.revisionIntervals()).containsExactly(1, 3, 7);
        assertThat(p.difficultyTargets()).containsEntry(Problem.Difficulty.EASY, 120)
                .containsEntry(Problem.Difficulty.MEDIUM, 300).containsEntry(Problem.Difficulty.HARD, 180);
        assertThat(warnings).anyMatch(w -> w.contains("Heaps"));
    }

    @Test
    void derivesEndDateFromTotalAndPerDay_skippingRestDays() throws Exception {
        // today is Monday; 10 problems at 2/day = 5 study days Mon..Fri
        PlanParameters p = norm("{\"totalProblems\":10,\"problemsPerDay\":2,\"restDays\":[\"SATURDAY\",\"SUNDAY\"]}",
                null, new ArrayList<>());
        assertThat(p.endDate()).isEqualTo(LocalDate.of(2026, 12, 18));
        assertThat(p.studyDates()).hasSize(5);
    }

    @Test
    void countModeDifficulty_derivesTotal() throws Exception {
        PlanParameters p = norm("{\"difficultyMode\":\"count\",\"difficulty\":{\"EASY\":5,\"MEDIUM\":10,\"HARD\":null}}",
                LocalDate.of(2026, 12, 20), new ArrayList<>());
        assertThat(p.startDate()).isEqualTo(LocalDate.of(2026, 12, 20));
        assertThat(p.totalProblems()).isEqualTo(15);
        assertThat(p.difficultyTargets()).containsOnlyKeys(Problem.Difficulty.EASY, Problem.Difficulty.MEDIUM);
    }

    @Test
    void raisesPerDayWhenTotalDoesNotFit() throws Exception {
        List<String> warnings = new ArrayList<>();
        PlanParameters p = norm("{\"endDate\":\"2026-12-18\",\"problemsPerDay\":2,\"totalProblems\":25}", null, warnings);
        assertThat(p.problemsPerDay()).isEqualTo(5);
        assertThat(p.totalProblems()).isEqualTo(25);
        assertThat(warnings).anyMatch(w -> w.contains("Raised problems per day"));
    }

    @Test
    void allRestDaysAreIgnored() throws Exception {
        List<String> warnings = new ArrayList<>();
        PlanParameters p = norm("{\"restDays\":[\"MON\",\"TUE\",\"WED\",\"THU\",\"FRI\",\"SAT\",\"SUN\"]}", null, warnings);
        assertThat(p.restDays()).isEmpty();
        assertThat(p.studyDates()).hasSize(30);
    }
}
