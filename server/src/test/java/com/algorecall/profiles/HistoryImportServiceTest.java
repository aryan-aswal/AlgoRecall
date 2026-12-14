package com.algorecall.profiles;

import com.algorecall.exception.BadRequestException;
import com.algorecall.mapper.ProblemMapper;
import com.algorecall.mapper.StudyPlanMapper;
import com.algorecall.model.Problem;
import com.algorecall.model.RevisionSchedule;
import com.algorecall.model.StudyPlan;
import com.algorecall.model.User;
import com.algorecall.profiles.ProfileDtos.ImportHistoryRequest;
import com.algorecall.profiles.ProfileDtos.ImportHistoryResponse;
import com.algorecall.repository.ProblemRepository;
import com.algorecall.repository.RevisionScheduleRepository;
import com.algorecall.repository.StudyPlanRepository;
import com.algorecall.service.CalendarSyncCoordinator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class HistoryImportServiceTest {

    private static final ZoneId ZONE = ZoneId.of("UTC");
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-14T09:00:00Z"), ZONE);
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 14);

    private ProfileService profileService;
    private SolvedHistoryService historyService;
    private ProfileQueryRepository queries;
    private ProblemRepository problemRepository;
    private StudyPlanRepository planRepository;
    private RevisionScheduleRepository revisionRepository;
    private CalendarSyncCoordinator calendar;
    private HistoryImportService service;
    private final User alice = User.builder().id(1L).username("alice").build();

    @BeforeEach
    void setUp() {
        profileService = mock(ProfileService.class);
        historyService = mock(SolvedHistoryService.class);
        queries = mock(ProfileQueryRepository.class);
        problemRepository = mock(ProblemRepository.class);
        planRepository = mock(StudyPlanRepository.class);
        revisionRepository = mock(RevisionScheduleRepository.class);
        calendar = mock(CalendarSyncCoordinator.class);
        service = new HistoryImportService(profileService, historyService, queries, problemRepository, planRepository,
                revisionRepository, new StudyPlanMapper(new ProblemMapper()), calendar,
                new TransactionTemplate(mock(PlatformTransactionManager.class)), CLOCK);
        when(profileService.loadUser("alice")).thenReturn(alice);
        when(planRepository.save(any(StudyPlan.class))).thenAnswer(inv -> {
            StudyPlan plan = inv.getArgument(0);
            plan.setId(55L);
            long id = 900;
            for (var spp : plan.getProblems()) spp.setId(id++);
            return plan;
        });
    }

    private static Problem lc(long id, String slug) {
        return Problem.builder().id(id).title(slug).platform("LEETCODE").slug(slug).build();
    }

    @Test
    void laterRevisionDates_spreadBasePerDay() {
        LocalDate start = LocalDate.of(2026, 12, 14);
        List<Integer> intervals = List.of(7, 30);
        assertThat(HistoryImportService.laterRevisionDates(start, 0, 2, intervals))
                .containsExactly(LocalDate.of(2026, 12, 21), LocalDate.of(2027, 1, 13));
        assertThat(HistoryImportService.laterRevisionDates(start, 1, 2, intervals))
                .containsExactly(LocalDate.of(2026, 12, 21), LocalDate.of(2027, 1, 13));
        assertThat(HistoryImportService.laterRevisionDates(start, 2, 2, intervals))
                .containsExactly(LocalDate.of(2026, 12, 22), LocalDate.of(2027, 1, 14));
        assertThat(HistoryImportService.laterRevisionDates(start, 7, 3, intervals))
                .containsExactly(LocalDate.of(2026, 12, 23), LocalDate.of(2027, 1, 15));
    }

    @SuppressWarnings("unchecked")
    @Test
    void importHistory_createsCompletedFirstAttempt_andSpreadsLaterRevisions() {
        Problem p1 = lc(1, "two-sum");
        Problem p2 = lc(2, "add-two-numbers");
        Problem p3 = lc(3, "already-planned");
        Problem p5 = lc(5, "valid-parentheses");
        Problem p6 = lc(6, "never-solved");
        Problem g7 = Problem.builder().id(7L).title("gfg").platform("GFG").slug("gfg").build();
        Instant solved1 = Instant.parse("2024-03-05T10:15:30Z");
        Instant solved5 = Instant.parse("2026-12-10T23:00:00Z");
        SolvedHistoryService.History history = new SolvedHistoryService.History("LEETCODE", true, null, List.of());
        when(historyService.fetch(1L, "LEETCODE")).thenReturn(history);
        when(historyService.matchCatalog("LEETCODE", List.of())).thenReturn(new SolvedHistoryService.CatalogMatch(List.of(
                new SolvedHistoryService.Matched(p1, solved1),
                new SolvedHistoryService.Matched(p2, null),
                new SolvedHistoryService.Matched(p3, solved1),
                new SolvedHistoryService.Matched(p5, solved5)), 0));
        when(queries.findPlannedProblemIds(1L)).thenReturn(List.<Object[]>of(new Object[]{3L, "Blind 75"}));
        when(problemRepository.findAllById(any())).thenReturn(List.of(p1, p2, p3, p5, p6, g7));

        ImportHistoryResponse response = service.importHistory("alice", new ImportHistoryRequest("leetcode",
                List.of(1L, 2L, 3L, 4L, 1L, 6L, 7L, 5L), "  My LeetCode history ", List.of(30, 7), 2,
                LocalDate.of(2026, 12, 20)));

        assertThat(response.skipped()).extracting(ProfileDtos.Skipped::problemId, ProfileDtos.Skipped::reason)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(3L, "Already in plan “Blind 75”"),
                        org.assertj.core.groups.Tuple.tuple(4L, "Problem not found"),
                        org.assertj.core.groups.Tuple.tuple(1L, "Listed more than once"),
                        org.assertj.core.groups.Tuple.tuple(6L, "Not in your solved LeetCode history"),
                        org.assertj.core.groups.Tuple.tuple(7L, "Not a LeetCode problem"));

        ArgumentCaptor<List<RevisionSchedule>> saved = ArgumentCaptor.forClass(List.class);
        verify(revisionRepository).saveAll(saved.capture());
        List<RevisionSchedule> revs = new ArrayList<>(saved.getValue());
        assertThat(revs).hasSize(9); // 3 problems × (first attempt + 2 intervals)

        // problem 0 (two-sum): first attempt = original solve, completed on the solve date
        RevisionSchedule first = revs.get(0);
        assertThat(first.getRevisionNumber()).isEqualTo(1);
        assertThat(first.getStatus()).isEqualTo(RevisionSchedule.Status.COMPLETED);
        assertThat(first.getScheduledDate()).isEqualTo(LocalDate.of(2024, 3, 5));
        assertThat(first.getCompletedAt()).isEqualTo(LocalDate.of(2024, 3, 5));
        assertThat(revs.get(1).getScheduledDate()).isEqualTo(LocalDate.of(2026, 12, 27)); // start + 7
        assertThat(revs.get(2).getScheduledDate()).isEqualTo(LocalDate.of(2027, 1, 19));  // start + 30
        assertThat(revs.get(1).getStatus()).isEqualTo(RevisionSchedule.Status.PENDING);

        // problem 1 (unknown solve time → today), same base day (perDay = 2)
        assertThat(revs.get(3).getCompletedAt()).isEqualTo(TODAY);
        assertThat(revs.get(4).getScheduledDate()).isEqualTo(LocalDate.of(2026, 12, 27));

        // problem 2 (valid-parentheses) → next base day
        assertThat(revs.get(6).getCompletedAt()).isEqualTo(LocalDate.of(2026, 12, 10));
        assertThat(revs.get(7).getScheduledDate()).isEqualTo(LocalDate.of(2026, 12, 28));
        assertThat(revs.get(8).getRevisionNumber()).isEqualTo(3);

        assertThat(response.plan().getName()).isEqualTo("My LeetCode history");
        assertThat(response.plan().getRevisionIntervals()).containsExactly(7, 30);
        assertThat(response.plan().getProblems()).hasSize(3);
        assertThat(response.plan().getProblems().get(0).getDateAdded()).isEqualTo(LocalDate.of(2024, 3, 5));
        assertThat(response.plan().getProblems().get(0).getCompletedRevisions()).isEqualTo(1);
        assertThat(response.plan().getProblems().get(0).isStarted()).isTrue();
        verify(calendar).requestSync("alice");
    }

    @Test
    void importHistory_nothingImportable_isBadRequest() {
        when(historyService.fetch(1L, "GFG")).thenReturn(new SolvedHistoryService.History("GFG", true, null, List.of()));
        when(historyService.matchCatalog(eq("GFG"), any())).thenReturn(new SolvedHistoryService.CatalogMatch(List.of(), 0));
        when(problemRepository.findAllById(any())).thenReturn(List.of());
        assertThatThrownBy(() -> service.importHistory("alice",
                new ImportHistoryRequest("GFG", List.of(9L), "x", null, null, null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Problem not found");
        verify(planRepository, never()).save(any());
    }

    @Test
    void validate_defaultsAndLimits() {
        HistoryImportService.Params p = HistoryImportService.validate(
                new ImportHistoryRequest("GFG", List.of(1L), "n", null, null, null), TODAY);
        assertThat(p.intervals()).containsExactly(7, 30, 90);
        assertThat(p.perDay()).isEqualTo(3);
        assertThat(p.startDate()).isEqualTo(TODAY);

        assertThatThrownBy(() -> HistoryImportService.validate(
                new ImportHistoryRequest("GFG", List.of(1L), "n", null, null, TODAY.minusDays(1)), TODAY))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("in the past");
        assertThatThrownBy(() -> HistoryImportService.validate(
                new ImportHistoryRequest("GFG", List.of(1L), "n", List.of(400), null, null), TODAY))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("between 1 and 365");
        assertThatThrownBy(() -> HistoryImportService.validate(
                new ImportHistoryRequest("GFG", List.of(1L), "n", null, 51, null), TODAY))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("perDay");
        assertThatThrownBy(() -> HistoryImportService.validate(
                new ImportHistoryRequest("CODEFORCES", List.of(1L), "n", null, null, null), TODAY))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("platform");
        assertThatThrownBy(() -> HistoryImportService.validate(
                new ImportHistoryRequest("GFG", List.of(), "n", null, null, null), TODAY))
                .isInstanceOf(BadRequestException.class);
        List<Long> tooMany = new ArrayList<>();
        for (long i = 0; i < 2001; i++) tooMany.add(i);
        assertThatThrownBy(() -> HistoryImportService.validate(
                new ImportHistoryRequest("GFG", tooMany, "n", null, null, null), TODAY))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("2000");
        assertThatThrownBy(() -> HistoryImportService.validate(
                new ImportHistoryRequest("GFG", List.of(1L), " ", null, null, null), TODAY))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("name");
    }
}
