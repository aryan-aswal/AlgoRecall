package com.algorecall.service;

import com.algorecall.dto.CalendarMonthResponse;
import com.algorecall.dto.RevisionScheduleResponse;
import com.algorecall.model.*;
import com.algorecall.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class RevisionServiceTest {

    @Mock private RevisionScheduleRepository revisionScheduleRepository;
    @Mock private UserRepository userRepository;
    @Mock private StudyPlanProblemRepository studyPlanProblemRepository;
    @Mock private CalendarSyncCoordinator calendarSyncCoordinator;

    @Spy private java.time.Clock clock = java.time.Clock.systemDefaultZone();

    @InjectMocks
    private RevisionService revisionService;

    private User testUser;
    private Problem testProblem;
    private StudyPlan testPlan;
    private StudyPlanProblem testSpp;

    @BeforeEach
    void setUp() {
        testUser = User.builder().id(1L).username("alice").build();
        testProblem = Problem.builder().id(10L).title("Two Sum").platform("LEETCODE")
                .difficulty(Problem.Difficulty.EASY).topicTags("Array").build();
        testPlan = StudyPlan.builder().id(100L).name("Plan A").user(testUser)
                .problems(new ArrayList<>()).build();
        testSpp = StudyPlanProblem.builder().id(50L).studyPlan(testPlan).problem(testProblem)
                .dateAdded(LocalDate.now()).build();
    }

    // ─── generateRevisions ──────────────────────────────────────────

    @Test
    void generateRevisions_defaultIntervals_creates5Revisions() {
        when(revisionScheduleRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        List<RevisionSchedule> result = revisionService.generateRevisions(testSpp, testUser, testProblem, null);

        // Default intervals: [1,3,7,30] → revision #1 (day 0) + 4 interval revisions = 5
        assertThat(result).hasSize(5);
        assertThat(result.get(0).getRevisionNumber()).isEqualTo(1);
        assertThat(result.get(0).getScheduledDate()).isEqualTo(LocalDate.now());
        assertThat(result.get(1).getRevisionNumber()).isEqualTo(2);
        assertThat(result.get(1).getScheduledDate()).isEqualTo(LocalDate.now().plusDays(1));
        assertThat(result.get(4).getScheduledDate()).isEqualTo(LocalDate.now().plusDays(30));
    }

    @Test
    void generateRevisions_customIntervals() {
        when(revisionScheduleRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        List<RevisionSchedule> result = revisionService.generateRevisions(
                testSpp, testUser, testProblem, List.of(2, 5));

        // Revision #1 (day 0) + 2 custom intervals = 3
        assertThat(result).hasSize(3);
        assertThat(result.get(1).getScheduledDate()).isEqualTo(LocalDate.now().plusDays(2));
        assertThat(result.get(2).getScheduledDate()).isEqualTo(LocalDate.now().plusDays(5));
    }

    @Test
    void generateRevisions_allStatusesPending() {
        when(revisionScheduleRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        List<RevisionSchedule> result = revisionService.generateRevisions(testSpp, testUser, testProblem, List.of(1));

        assertThat(result).allMatch(rs -> rs.getStatus() == RevisionSchedule.Status.PENDING);
    }

    // ─── getTodaysRevisions ─────────────────────────────────────────

    @Test
    void getTodaysRevisions_returnsPendingOnly() {
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(testUser));

        RevisionSchedule rs = RevisionSchedule.builder()
                .id(1L).user(testUser).problem(testProblem).studyPlanProblem(testSpp)
                .revisionNumber(1).scheduledDate(LocalDate.now())
                .status(RevisionSchedule.Status.PENDING).build();

        when(revisionScheduleRepository.findByUserIdAndScheduledDateAndStatus(
                eq(1L), eq(LocalDate.now()), eq(RevisionSchedule.Status.PENDING)))
                .thenReturn(List.of(rs));

        List<RevisionScheduleResponse> result = revisionService.getTodaysRevisions("alice");

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getProblemTitle()).isEqualTo("Two Sum");
    }

    @Test
    void getTodaysRevisions_userNotFound() {
        when(userRepository.findByUsername("ghost")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> revisionService.getTodaysRevisions("ghost"))
                .isInstanceOf(org.springframework.security.core.userdetails.UsernameNotFoundException.class);
    }

    // ─── getRevisionsByMonth ────────────────────────────────────────

    @Test
    void getRevisionsByMonth_includesProblemsAndRevisions() {
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(testUser));

        LocalDate date = LocalDate.of(2026, 3, 10);
        testSpp.setDateAdded(date);
        testPlan.getProblems().add(testSpp);

        RevisionSchedule rs = RevisionSchedule.builder()
                .id(1L).user(testUser).problem(testProblem).studyPlanProblem(testSpp)
                .revisionNumber(2).scheduledDate(date.plusDays(3))
                .status(RevisionSchedule.Status.PENDING).build();

        // For the new problem's revision #1 status lookup
        RevisionSchedule rev1 = RevisionSchedule.builder()
                .id(2L).user(testUser).problem(testProblem).studyPlanProblem(testSpp)
                .revisionNumber(1).scheduledDate(date)
                .status(RevisionSchedule.Status.COMPLETED).build();

        LocalDate start = LocalDate.of(2026, 3, 1);
        LocalDate end = LocalDate.of(2026, 3, 31);
        when(studyPlanProblemRepository.findByUserIdAndDateAddedBetween(1L, start, end)).thenReturn(List.of(testSpp));
        when(revisionScheduleRepository.findByUserIdAndScheduledDateBetweenFetched(1L, start, end))
                .thenReturn(List.of(rev1, rs));
        when(revisionScheduleRepository.findFirstRevisionsByStudyPlanProblemIds(List.of(50L))).thenReturn(List.of(rev1));
        when(revisionScheduleRepository.countByStudyPlanProblemIds(Set.of(50L)))
                .thenReturn(List.<Object[]>of(new Object[]{50L, 2L}));

        CalendarMonthResponse result = revisionService.getRevisionsByMonth("alice", 3, 2026);

        assertThat(result.getMonth()).isEqualTo(3);
        assertThat(result.getYear()).isEqualTo(2026);
        // New problem on the 10th (rev #1 folded into it, status from rev #1) + revision #2 on the 13th
        assertThat(result.getEvents().get("2026-03-10")).hasSize(1);
        assertThat(result.getEvents().get("2026-03-10").get(0).getType()).isEqualTo("problem");
        assertThat(result.getEvents().get("2026-03-10").get(0).getStatus()).isEqualTo("COMPLETED");
        assertThat(result.getEvents().get("2026-03-13")).hasSize(1);
        assertThat(result.getEvents().get("2026-03-13").get(0).getTotalRevisions()).isEqualTo(2);
    }

    @Test
    void getRevisionsByMonth_invalidMonth_throwsBadRequest() {
        assertThatThrownBy(() -> revisionService.getRevisionsByMonth("alice", 13, 2026))
                .isInstanceOf(com.algorecall.exception.BadRequestException.class)
                .hasMessageContaining("Month must be between 1 and 12");
    }

    @Test
    void generateRevisions_unsortedDuplicateIntervals_areNormalized() {
        when(revisionScheduleRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        List<RevisionSchedule> result = revisionService.generateRevisions(
                testSpp, testUser, testProblem, List.of(7, 1, 7, 3));

        assertThat(result).hasSize(4);
        assertThat(result.get(1).getScheduledDate()).isEqualTo(LocalDate.now().plusDays(1));
        assertThat(result.get(2).getScheduledDate()).isEqualTo(LocalDate.now().plusDays(3));
        assertThat(result.get(3).getScheduledDate()).isEqualTo(LocalDate.now().plusDays(7));
    }

    @Test
    void getRevisionsByMonth_emptyMonth() {
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(testUser));
        when(studyPlanProblemRepository.findByUserIdAndDateAddedBetween(eq(1L), any(), any())).thenReturn(List.of());
        when(revisionScheduleRepository.findByUserIdAndScheduledDateBetweenFetched(eq(1L), any(), any()))
                .thenReturn(List.of());

        CalendarMonthResponse result = revisionService.getRevisionsByMonth("alice", 1, 2026);

        assertThat(result.getEvents()).isEmpty();
    }

    // ─── getAllTodaysRevisions ───────────────────────────────────────

    @Test
    void getAllTodaysRevisions_includesAllStatuses() {
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(testUser));

        RevisionSchedule pending = RevisionSchedule.builder()
                .id(1L).user(testUser).problem(testProblem).studyPlanProblem(testSpp)
                .revisionNumber(1).scheduledDate(LocalDate.now())
                .status(RevisionSchedule.Status.PENDING).build();

        RevisionSchedule completed = RevisionSchedule.builder()
                .id(2L).user(testUser).problem(testProblem).studyPlanProblem(testSpp)
                .revisionNumber(2).scheduledDate(LocalDate.now())
                .status(RevisionSchedule.Status.COMPLETED).build();

        when(revisionScheduleRepository.findByUserIdAndScheduledDate(1L, LocalDate.now()))
                .thenReturn(List.of(pending, completed));

        List<RevisionScheduleResponse> result = revisionService.getAllTodaysRevisions("alice");

        assertThat(result).hasSize(2);
    }

    // ─── base-date scheduling / rescheduling ────────────────────────

    private RevisionSchedule rev(int number, LocalDate date, RevisionSchedule.Status status) {
        return RevisionSchedule.builder().id((long) number * 1000).studyPlanProblem(testSpp).user(testUser)
                .problem(testProblem).revisionNumber(number).scheduledDate(date).status(status)
                .calendarEventId("evt-" + number).notified(true).build();
    }

    @Test
    void generateRevisions_withBaseDate_offsetsFromBase() {
        when(revisionScheduleRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        LocalDate base = LocalDate.now().plusDays(10);

        List<RevisionSchedule> result = revisionService.generateRevisions(
                testSpp, testUser, testProblem, List.of(7, 1, 1), base);

        assertThat(result).extracting(RevisionSchedule::getScheduledDate)
                .containsExactly(base, base.plusDays(1), base.plusDays(7));
        assertThat(result).extracting(RevisionSchedule::getRevisionNumber).containsExactly(1, 2, 3);
        assertThat(result).allSatisfy(rs -> {
            assertThat(rs.getCalendarEventId()).isNull();
            assertThat(rs.getNotified()).isFalse();
        });
        assertThat(testSpp.getRevisionSchedules()).hasSize(3);
    }

    @Test
    void rescheduleFutureRevisions_keepsHistory_replacesFuturePending_andRenumbers() {
        when(revisionScheduleRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        LocalDate today = LocalDate.now();
        testSpp.setDateAdded(today.minusDays(5));
        // Old intervals [1,3,7,30]
        RevisionSchedule r1 = rev(1, today.minusDays(5), RevisionSchedule.Status.COMPLETED);
        RevisionSchedule r2 = rev(2, today.minusDays(4), RevisionSchedule.Status.COMPLETED);
        RevisionSchedule r3 = rev(3, today.minusDays(2), RevisionSchedule.Status.PENDING);   // overdue: kept
        RevisionSchedule r4 = rev(4, today.plusDays(2), RevisionSchedule.Status.PENDING);    // future: deleted
        RevisionSchedule r5 = rev(5, today.plusDays(25), RevisionSchedule.Status.PENDING);   // future: deleted
        testSpp.getRevisionSchedules().addAll(List.of(r1, r2, r3, r4, r5));

        // New targets: -5, -3, -1, +5, +15, +35 → slots 4..6 created (3 kept)
        List<RevisionSchedule> created = revisionService.rescheduleFutureRevisions(
                testSpp, testUser, List.of(2, 4, 10, 20, 40));

        verify(revisionScheduleRepository).deleteAll(List.of(r4, r5));
        assertThat(created).extracting(RevisionSchedule::getScheduledDate)
                .containsExactly(today.plusDays(5), today.plusDays(15), today.plusDays(35));
        assertThat(created).allSatisfy(rs -> {
            assertThat(rs.getStatus()).isEqualTo(RevisionSchedule.Status.PENDING);
            assertThat(rs.getCalendarEventId()).isNull();
            assertThat(rs.getNotified()).isFalse();
        });
        assertThat(testSpp.getRevisionSchedules()).hasSize(6).doesNotContain(r4, r5);
        assertThat(r1.getRevisionNumber()).isEqualTo(1);
        assertThat(r2.getRevisionNumber()).isEqualTo(2);
        assertThat(r3.getRevisionNumber()).isEqualTo(3);
        assertThat(r3.getStatus()).isEqualTo(RevisionSchedule.Status.PENDING);
        assertThat(created).extracting(RevisionSchedule::getRevisionNumber).containsExactly(4, 5, 6);
    }

    @Test
    void rescheduleFutureRevisions_neverCreatesTodayOrPast() {
        when(revisionScheduleRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        LocalDate today = LocalDate.now();
        testSpp.setDateAdded(today.minusDays(10));
        RevisionSchedule r1 = rev(1, today.minusDays(10), RevisionSchedule.Status.COMPLETED);
        RevisionSchedule r2 = rev(2, today.plusDays(20), RevisionSchedule.Status.PENDING);
        testSpp.getRevisionSchedules().addAll(List.of(r1, r2));

        // Targets: -10, -9, -5, 0 (today), +2 → only +2 is created
        List<RevisionSchedule> created = revisionService.rescheduleFutureRevisions(
                testSpp, testUser, List.of(1, 5, 10, 12));

        assertThat(created).extracting(RevisionSchedule::getScheduledDate).containsExactly(today.plusDays(2));
        assertThat(created.get(0).getRevisionNumber()).isEqualTo(2);
        assertThat(testSpp.getRevisionSchedules()).containsExactlyInAnyOrder(r1, created.get(0));
    }

    @Test
    void rescheduleFutureRevisions_notStartedFutureProblem_regeneratesWholeSchedule() {
        when(revisionScheduleRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        LocalDate start = LocalDate.now().plusDays(3);
        testSpp.setDateAdded(start);
        testSpp.getRevisionSchedules().addAll(List.of(
                rev(1, start, RevisionSchedule.Status.PENDING),
                rev(2, start.plusDays(1), RevisionSchedule.Status.PENDING)));

        List<RevisionSchedule> created = revisionService.rescheduleFutureRevisions(testSpp, testUser, List.of(2, 6));

        assertThat(created).extracting(RevisionSchedule::getScheduledDate)
                .containsExactly(start, start.plusDays(2), start.plusDays(6));
        assertThat(created).extracting(RevisionSchedule::getRevisionNumber).containsExactly(1, 2, 3);
        assertThat(testSpp.getRevisionSchedules()).hasSize(3);
    }

    @Test
    void regenerateAllRevisions_movesStartDate() {
        when(revisionScheduleRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        LocalDate today = LocalDate.now();
        RevisionSchedule old1 = rev(1, today, RevisionSchedule.Status.PENDING);
        RevisionSchedule old2 = rev(2, today.plusDays(1), RevisionSchedule.Status.PENDING);
        testSpp.getRevisionSchedules().addAll(List.of(old1, old2));
        LocalDate newDate = today.plusDays(7);

        List<RevisionSchedule> result = revisionService.regenerateAllRevisions(testSpp, testUser, List.of(1, 3), newDate);

        verify(revisionScheduleRepository).deleteAll(List.of(old1, old2));
        assertThat(testSpp.getDateAdded()).isEqualTo(newDate);
        assertThat(result).extracting(RevisionSchedule::getScheduledDate)
                .containsExactly(newDate, newDate.plusDays(1), newDate.plusDays(3));
        assertThat(testSpp.getRevisionSchedules()).containsExactlyElementsOf(result);
    }

    // ─── calendar cleanup marking ───────────────────────────────────

    @Test
    void rescheduleFutureRevisions_marksEventsOfDeletedAndKeptRevisions() {
        when(revisionScheduleRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        LocalDate today = LocalDate.now();
        testSpp.setDateAdded(today.minusDays(1));
        RevisionSchedule kept = rev(1, today.minusDays(1), RevisionSchedule.Status.COMPLETED);
        kept.setCalendarEventId("evKept");
        RevisionSchedule future = rev(2, today.plusDays(2), RevisionSchedule.Status.PENDING);
        future.setCalendarEventId("evFuture");
        RevisionSchedule unsynced = rev(3, today.plusDays(6), RevisionSchedule.Status.PENDING);
        unsynced.setCalendarEventId(null);
        testSpp.getRevisionSchedules().addAll(List.of(kept, future, unsynced));

        revisionService.rescheduleFutureRevisions(testSpp, testUser, List.of(5));

        verify(calendarSyncCoordinator).markEventsAffected("alice", Set.of("evKept", "evFuture"));
    }

    @Test
    void rescheduleFutureRevisions_nothingChanged_marksNothing() {
        LocalDate today = LocalDate.now();
        testSpp.setDateAdded(today.minusDays(10));
        RevisionSchedule done = rev(1, today.minusDays(10), RevisionSchedule.Status.COMPLETED);
        done.setCalendarEventId("ev1");
        RevisionSchedule done2 = rev(2, today.minusDays(9), RevisionSchedule.Status.COMPLETED);
        testSpp.getRevisionSchedules().addAll(List.of(done, done2));

        revisionService.rescheduleFutureRevisions(testSpp, testUser, List.of(1));

        verifyNoInteractions(calendarSyncCoordinator);
    }

    @Test
    void regenerateAllRevisions_marksEventsOfOldRevisions() {
        when(revisionScheduleRepository.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));
        LocalDate today = LocalDate.now();
        RevisionSchedule old1 = rev(1, today, RevisionSchedule.Status.PENDING);
        old1.setCalendarEventId("evA");
        RevisionSchedule old2 = rev(2, today.plusDays(1), RevisionSchedule.Status.PENDING);
        old2.setCalendarEventId("evB");
        RevisionSchedule old3 = rev(3, today.plusDays(3), RevisionSchedule.Status.PENDING);
        old3.setCalendarEventId(null);
        testSpp.getRevisionSchedules().addAll(List.of(old1, old2, old3));

        List<RevisionSchedule> result = revisionService.regenerateAllRevisions(
                testSpp, testUser, List.of(1, 3), today.plusDays(7));

        verify(calendarSyncCoordinator).markEventsAffected("alice", Set.of("evA", "evB"));
        assertThat(result).allSatisfy(rs -> assertThat(rs.getCalendarEventId()).isNull());
    }
}
