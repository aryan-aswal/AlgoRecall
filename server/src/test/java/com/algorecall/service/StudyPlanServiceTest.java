package com.algorecall.service;

import com.algorecall.dto.*;
import com.algorecall.mapper.StudyPlanMapper;
import com.algorecall.model.*;
import com.algorecall.repository.*;
import com.algorecall.scraper.LeetCodeImporter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StudyPlanServiceTest {

    @Mock private StudyPlanRepository studyPlanRepository;
    @Mock private UserRepository userRepository;
    @Mock private ProblemRepository problemRepository;
    @Mock private StudyPlanMapper studyPlanMapper;
    @Mock private RevisionService revisionService;
    @Mock private LeetCodeImporter leetCodeImporter;
    @Mock private CalendarSyncCoordinator calendarSyncCoordinator;
    @Mock private RevisionScheduleRepository revisionScheduleRepository;
    @Mock private StudyPlanProblemRepository studyPlanProblemRepository;
    @Mock private StudyPlanImportResolver importResolver;

    @Spy private java.time.Clock clock = java.time.Clock.systemDefaultZone();

    @InjectMocks
    private StudyPlanService studyPlanService;

    private User testUser;
    private Problem testProblem;
    private StudyPlan testPlan;

    @BeforeEach
    void setUp() {
        TransactionSynchronizationManager.initSynchronization();

        testUser = User.builder().id(1L).username("alice").email("alice@mail.com")
                .password("hashed").role(User.Role.USER).build();

        testProblem = Problem.builder().id(10L).title("Two Sum").platform("LEETCODE")
                .problemNumber(1).difficulty(Problem.Difficulty.EASY)
                .topicTags("Array,Hash Table").slug("two-sum").build();

        testPlan = StudyPlan.builder().id(100L).name("DP Mastery").user(testUser)
                .problems(new ArrayList<>()).revisionIntervals("1,3,7").build();
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    // ─── getPlansByUsername ─────────────────────────────────────────

    @Test
    void getPlansByUsername_returnsList() {
        when(studyPlanRepository.findByUserUsername("alice")).thenReturn(List.of(testPlan));
        StudyPlanResponse mockResp = StudyPlanResponse.builder().id(100L).name("DP Mastery").build();
        when(studyPlanMapper.toResponse(testPlan)).thenReturn(mockResp);

        List<StudyPlanResponse> result = studyPlanService.getPlansByUsername("alice");

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getName()).isEqualTo("DP Mastery");
    }

    @Test
    void getPlansByUsername_empty() {
        when(studyPlanRepository.findByUserUsername("bob")).thenReturn(List.of());

        List<StudyPlanResponse> result = studyPlanService.getPlansByUsername("bob");

        assertThat(result).isEmpty();
    }

    // ─── getPlanById ────────────────────────────────────────────────

    @Test
    void getPlanById_exists() {
        when(studyPlanRepository.findById(100L)).thenReturn(Optional.of(testPlan));
        StudyPlanResponse mockResp = StudyPlanResponse.builder().id(100L).name("DP Mastery").build();
        when(studyPlanMapper.toResponse(testPlan)).thenReturn(mockResp);

        StudyPlanResponse result = studyPlanService.getPlanById(100L);

        assertThat(result.getId()).isEqualTo(100L);
    }

    @Test
    void getPlanById_notFound_throws() {
        when(studyPlanRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> studyPlanService.getPlanById(999L))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Study plan not found");
    }

    // ─── createPlan ─────────────────────────────────────────────────

    @Test
    void createPlan_withProblems_generatesRevisions() {
        StudyPlanRequest request = StudyPlanRequest.builder()
                .name("New Plan").problemIds(List.of(10L))
                .revisionIntervals(List.of(1, 3, 7)).reminderTime("09:00").build();

        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(testUser));
        when(studyPlanMapper.toEntity(any(), eq(testUser))).thenReturn(testPlan);
        when(studyPlanRepository.save(any(StudyPlan.class))).thenAnswer(inv -> {
            StudyPlan plan = inv.getArgument(0);
            if (plan.getId() == null) plan.setId(100L);
            return plan;
        });
        when(problemRepository.findById(10L)).thenReturn(Optional.of(testProblem));
        StudyPlanResponse mockResp = StudyPlanResponse.builder().id(100L).name("New Plan").build();
        when(studyPlanMapper.toResponse(any())).thenReturn(mockResp);

        StudyPlanResponse result = studyPlanService.createPlan(request, "alice");

        assertThat(result.getId()).isEqualTo(100L);
        verify(revisionService).generateRevisions(any(), eq(testUser), eq(testProblem), eq(List.of(1, 3, 7)));
    }

    @Test
    void createPlan_withoutProblems() {
        StudyPlanRequest request = StudyPlanRequest.builder()
                .name("Empty Plan").build();

        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(testUser));
        when(studyPlanMapper.toEntity(any(), eq(testUser))).thenReturn(testPlan);
        when(studyPlanRepository.save(any(StudyPlan.class))).thenReturn(testPlan);
        StudyPlanResponse mockResp = StudyPlanResponse.builder().id(100L).name("Empty Plan").build();
        when(studyPlanMapper.toResponse(any())).thenReturn(mockResp);

        StudyPlanResponse result = studyPlanService.createPlan(request, "alice");

        assertThat(result).isNotNull();
        verify(revisionService, never()).generateRevisions(any(), any(), any(), any());
    }

    @Test
    void createPlan_problemNotFound_throws() {
        StudyPlanRequest request = StudyPlanRequest.builder()
                .name("Plan").problemIds(List.of(999L))
                .revisionIntervals(List.of(1)).build();

        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(testUser));
        when(studyPlanMapper.toEntity(any(), eq(testUser))).thenReturn(testPlan);
        when(studyPlanRepository.save(any(StudyPlan.class))).thenReturn(testPlan);
        when(problemRepository.findById(999L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> studyPlanService.createPlan(request, "alice"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Problem not found");
    }

    // ─── updatePlan ─────────────────────────────────────────────────

    @Test
    void updatePlan_success() {
        UpdateStudyPlanRequest request = UpdateStudyPlanRequest.builder().name("Updated").build();

        when(studyPlanRepository.findById(100L)).thenReturn(Optional.of(testPlan));
        when(studyPlanRepository.save(any())).thenReturn(testPlan);
        StudyPlanResponse mockResp = StudyPlanResponse.builder().id(100L).name("Updated").build();
        when(studyPlanMapper.toResponse(any())).thenReturn(mockResp);

        StudyPlanResponse result = studyPlanService.updatePlan(100L, request, "alice");

        assertThat(result.getName()).isEqualTo("Updated");
        verify(studyPlanMapper).updateEntity(testPlan, request);
        verify(revisionService, never()).rescheduleFutureRevisions(any(), any(), any());
    }

    @Test
    void updatePlan_notOwner_forbidden() {
        when(studyPlanRepository.findById(100L)).thenReturn(Optional.of(testPlan));

        assertThatThrownBy(() -> studyPlanService.updatePlan(100L, new UpdateStudyPlanRequest(), "mallory"))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        verify(studyPlanRepository, never()).save(any());
    }

    @Test
    void updatePlan_changedIntervals_reschedulesEveryProblem() {
        StudyPlanProblem spp1 = StudyPlanProblem.builder().id(1L).problem(testProblem).studyPlan(testPlan).build();
        StudyPlanProblem spp2 = StudyPlanProblem.builder().id(2L).problem(testProblem).studyPlan(testPlan).build();
        testPlan.getProblems().addAll(List.of(spp1, spp2));
        UpdateStudyPlanRequest request = UpdateStudyPlanRequest.builder().revisionIntervals(List.of(14, 2)).build();

        when(studyPlanRepository.findById(100L)).thenReturn(Optional.of(testPlan));
        when(studyPlanRepository.save(any())).thenReturn(testPlan);
        when(studyPlanMapper.toResponse(any())).thenReturn(StudyPlanResponse.builder().id(100L).build());

        studyPlanService.updatePlan(100L, request, "alice");

        verify(revisionService).rescheduleFutureRevisions(spp1, testUser, List.of(2, 14));
        verify(revisionService).rescheduleFutureRevisions(spp2, testUser, List.of(2, 14));
    }

    @Test
    void updatePlan_sameIntervalsReordered_noReschedule() {
        testPlan.getProblems().add(StudyPlanProblem.builder().id(1L).problem(testProblem).studyPlan(testPlan).build());
        UpdateStudyPlanRequest request = UpdateStudyPlanRequest.builder().revisionIntervals(List.of(7, 3, 1, 3)).build();

        when(studyPlanRepository.findById(100L)).thenReturn(Optional.of(testPlan));
        when(studyPlanRepository.save(any())).thenReturn(testPlan);
        when(studyPlanMapper.toResponse(any())).thenReturn(StudyPlanResponse.builder().id(100L).build());

        studyPlanService.updatePlan(100L, request, "alice");

        verify(revisionService, never()).rescheduleFutureRevisions(any(), any(), any());
    }

    // ─── moveProblem ────────────────────────────────────────────────

    private StudyPlanProblem sppWithFirstRevision(RevisionSchedule.Status status) {
        StudyPlanProblem spp = StudyPlanProblem.builder().id(7L).problem(testProblem).studyPlan(testPlan)
                .dateAdded(LocalDate.now()).build();
        spp.getRevisionSchedules().add(RevisionSchedule.builder().id(70L).studyPlanProblem(spp)
                .revisionNumber(1).scheduledDate(LocalDate.now()).status(status).build());
        testPlan.getProblems().add(spp);
        return spp;
    }

    @Test
    void moveProblem_notStarted_regeneratesFromNewDate() {
        StudyPlanProblem spp = sppWithFirstRevision(RevisionSchedule.Status.PENDING);
        LocalDate newDate = LocalDate.now().plusDays(4);
        when(studyPlanRepository.findById(100L)).thenReturn(Optional.of(testPlan));
        when(studyPlanRepository.save(any())).thenReturn(testPlan);
        when(studyPlanMapper.toResponse(any())).thenReturn(StudyPlanResponse.builder().id(100L).build());

        studyPlanService.moveProblem(100L, 7L, newDate, "alice");

        verify(revisionService).regenerateAllRevisions(spp, testUser, List.of(1, 3, 7), newDate);
    }

    @Test
    void moveProblem_started_conflict() {
        sppWithFirstRevision(RevisionSchedule.Status.COMPLETED);
        when(studyPlanRepository.findById(100L)).thenReturn(Optional.of(testPlan));

        assertThatThrownBy(() -> studyPlanService.moveProblem(100L, 7L, LocalDate.now().plusDays(1), "alice"))
                .isInstanceOf(com.algorecall.exception.ConflictException.class)
                .hasMessageContaining("already been started");
        verify(revisionService, never()).regenerateAllRevisions(any(), any(), any(), any());
    }

    @Test
    void moveProblem_pastDate_conflict() {
        sppWithFirstRevision(RevisionSchedule.Status.PENDING);
        when(studyPlanRepository.findById(100L)).thenReturn(Optional.of(testPlan));

        assertThatThrownBy(() -> studyPlanService.moveProblem(100L, 7L, LocalDate.now().minusDays(1), "alice"))
                .isInstanceOf(com.algorecall.exception.ConflictException.class)
                .hasMessageContaining("past");
    }

    @Test
    void moveProblem_unknownSpp_notFound() {
        when(studyPlanRepository.findById(100L)).thenReturn(Optional.of(testPlan));

        assertThatThrownBy(() -> studyPlanService.moveProblem(100L, 99L, LocalDate.now(), "alice"))
                .isInstanceOf(com.algorecall.exception.NotFoundException.class);
    }

    @Test
    void moveProblem_notOwner_forbidden() {
        sppWithFirstRevision(RevisionSchedule.Status.PENDING);
        when(studyPlanRepository.findById(100L)).thenReturn(Optional.of(testPlan));

        assertThatThrownBy(() -> studyPlanService.moveProblem(100L, 7L, LocalDate.now(), "mallory"))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }

    // ─── addProblemsBatch ───────────────────────────────────────────

    @Test
    void addProblemsBatch_addsWithDates_andSkipsDuplicatesAndUnknown() {
        testPlan.getProblems().add(StudyPlanProblem.builder().id(1L).problem(testProblem).studyPlan(testPlan)
                .dateAdded(LocalDate.now()).build());
        Problem climbing = Problem.builder().id(70L).title("Climbing Stairs").platform("GFG").build();
        LocalDate date = LocalDate.now().plusDays(2);
        BatchAddProblemsRequest request = BatchAddProblemsRequest.builder().problems(List.of(
                new BatchAddProblemsRequest.Item(10L, null),      // already in plan
                new BatchAddProblemsRequest.Item(70L, date),
                new BatchAddProblemsRequest.Item(70L, null),      // repeated in request
                new BatchAddProblemsRequest.Item(404L, null)))    // unknown
                .build();

        when(studyPlanRepository.findById(100L)).thenReturn(Optional.of(testPlan));
        when(problemRepository.findAllById(any())).thenReturn(List.of(testProblem, climbing));
        when(studyPlanProblemRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(studyPlanMapper.toResponse(any())).thenReturn(StudyPlanResponse.builder().id(100L).build());

        BatchAddProblemsResponse result = studyPlanService.addProblemsBatch(100L, request, "alice");

        assertThat(testPlan.getProblems()).hasSize(2);
        StudyPlanProblem added = testPlan.getProblems().get(1);
        assertThat(added.getProblem()).isEqualTo(climbing);
        assertThat(added.getDateAdded()).isEqualTo(date);
        assertThat(added.getOrderIndex()).isEqualTo(1);
        verify(revisionService).generateRevisions(added, testUser, climbing, List.of(1, 3, 7), date);
        assertThat(result.getSkipped()).extracting(BatchAddProblemsResponse.Skipped::getProblemId)
                .containsExactly(10L, 70L, 404L);
        assertThat(result.getSkipped()).extracting(BatchAddProblemsResponse.Skipped::getReason)
                .containsExactly("Already in plan", "Already in plan", "Problem not found");
        assertThat(result.getPlan().getId()).isEqualTo(100L);
    }

    @Test
    void addProblemsBatch_pastDate_badRequest() {
        BatchAddProblemsRequest request = BatchAddProblemsRequest.builder().problems(List.of(
                new BatchAddProblemsRequest.Item(10L, LocalDate.now().minusDays(1)))).build();
        when(studyPlanRepository.findById(100L)).thenReturn(Optional.of(testPlan));

        assertThatThrownBy(() -> studyPlanService.addProblemsBatch(100L, request, "alice"))
                .isInstanceOf(com.algorecall.exception.BadRequestException.class);
        verify(studyPlanProblemRepository, never()).save(any());
    }

    // ─── import ─────────────────────────────────────────────────────

    private StudyPlanImportResolver.Resolution resolution(List<String> errors, List<String> unresolved,
                                                          List<StudyPlanImportResolver.Entry> entries) {
        ImportPreviewResponse preview = ImportPreviewResponse.builder()
                .name("December DP Sprint").description("desc").reminderTime("09:00")
                .revisionIntervals(List.of(1, 3, 7)).errors(errors).warnings(List.of()).build();
        return new StudyPlanImportResolver.Resolution(preview, entries, unresolved, List.of(1, 3, 7),
                LocalTime.of(9, 0));
    }

    @Test
    void importPlan_createsDatedProblemsAndRevisions() {
        Problem second = Problem.builder().id(11L).title("Climbing Stairs").platform("LEETCODE")
                .topicTags("DP").build();
        LocalDate d1 = LocalDate.now().plusDays(1);
        LocalDate d2 = LocalDate.now().plusDays(30);
        ImportStudyPlanRequest request = new ImportStudyPlanRequest();
        when(importResolver.resolve(request)).thenReturn(resolution(List.of(), List.of(), List.of(
                new StudyPlanImportResolver.Entry(testProblem, d1),
                new StudyPlanImportResolver.Entry(second, d2))));
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(testUser));
        when(studyPlanRepository.save(any(StudyPlan.class))).thenAnswer(inv -> inv.getArgument(0));
        when(studyPlanMapper.toResponse(any())).thenReturn(StudyPlanResponse.builder().id(5L).build());

        StudyPlanResponse result = studyPlanService.importPlan(request, false, "alice");

        assertThat(result.getId()).isEqualTo(5L);
        ArgumentCaptor<StudyPlan> planCaptor = ArgumentCaptor.forClass(StudyPlan.class);
        verify(studyPlanRepository).save(planCaptor.capture());
        StudyPlan saved = planCaptor.getValue();
        assertThat(saved.getName()).isEqualTo("December DP Sprint");
        assertThat(saved.getRevisionIntervals()).isEqualTo("1,3,7");
        assertThat(saved.getReminderTime()).isEqualTo(LocalTime.of(9, 0));
        assertThat(saved.getUser()).isEqualTo(testUser);
        assertThat(saved.getProblems()).extracting(StudyPlanProblem::getDateAdded).containsExactly(d1, d2);
        verify(revisionService).generateRevisions(any(), eq(testUser), eq(testProblem), eq(List.of(1, 3, 7)), eq(d1));
        verify(revisionService).generateRevisions(any(), eq(testUser), eq(second), eq(List.of(1, 3, 7)), eq(d2));
    }

    @Test
    void importPlan_planErrors_badRequest() {
        ImportStudyPlanRequest request = new ImportStudyPlanRequest();
        when(importResolver.resolve(request)).thenReturn(
                resolution(List.of("Day 1: date 2020-01-01 is in the past"), List.of(), List.of()));

        assertThatThrownBy(() -> studyPlanService.importPlan(request, true, "alice"))
                .isInstanceOf(com.algorecall.exception.BadRequestException.class)
                .hasMessageContaining("in the past");
        verify(studyPlanRepository, never()).save(any());
    }

    @Test
    void importPlan_unresolvedWithoutSkip_badRequest() {
        ImportStudyPlanRequest request = new ImportStudyPlanRequest();
        when(importResolver.resolve(request)).thenReturn(resolution(List.of(),
                List.of("Day 1 (2026-12-15), problem 2: No problem titled 'Foo'"),
                List.of(new StudyPlanImportResolver.Entry(testProblem, LocalDate.now()))));

        assertThatThrownBy(() -> studyPlanService.importPlan(request, false, "alice"))
                .isInstanceOf(com.algorecall.exception.BadRequestException.class)
                .hasMessageContaining("No problem titled 'Foo'");
        verify(studyPlanRepository, never()).save(any());
    }

    @Test
    void importPlan_unresolvedWithSkip_importsResolvedOnes() {
        ImportStudyPlanRequest request = new ImportStudyPlanRequest();
        when(importResolver.resolve(request)).thenReturn(resolution(List.of(), List.of("unresolved"),
                List.of(new StudyPlanImportResolver.Entry(testProblem, LocalDate.now()))));
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(testUser));
        when(studyPlanRepository.save(any(StudyPlan.class))).thenAnswer(inv -> inv.getArgument(0));
        when(studyPlanMapper.toResponse(any())).thenReturn(StudyPlanResponse.builder().id(5L).build());

        studyPlanService.importPlan(request, true, "alice");

        verify(revisionService).generateRevisions(any(), eq(testUser), eq(testProblem), any(), eq(LocalDate.now()));
    }

    // ─── deletePlan ─────────────────────────────────────────────────

    @Test
    void deletePlan_success() {
        when(studyPlanRepository.existsById(100L)).thenReturn(true);

        studyPlanService.deletePlan(100L);

        verify(studyPlanRepository).deleteById(100L);
    }

    @Test
    void deletePlan_notFound_throws() {
        when(studyPlanRepository.existsById(999L)).thenReturn(false);

        assertThatThrownBy(() -> studyPlanService.deletePlan(999L))
                .isInstanceOf(RuntimeException.class);
    }

    // ─── addProblemToPlan ───────────────────────────────────────────

    @Test
    void addProblemToPlan_success() {
        AddProblemToStudyPlanRequest req = AddProblemToStudyPlanRequest.builder()
                .platform("LEETCODE").problemNumber(1).revisionIntervals(List.of(1, 3)).build();

        when(studyPlanRepository.findById(100L)).thenReturn(Optional.of(testPlan));
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(testUser));
        when(problemRepository.findByPlatformAndProblemNumber("LEETCODE", 1))
                .thenReturn(Optional.of(testProblem));
        when(studyPlanRepository.save(any())).thenReturn(testPlan);
        StudyPlanResponse mockResp = StudyPlanResponse.builder().id(100L).build();
        when(studyPlanMapper.toResponse(any())).thenReturn(mockResp);

        StudyPlanResponse result = studyPlanService.addProblemToPlan(100L, req, "alice");

        assertThat(result).isNotNull();
        verify(revisionService).generateRevisions(any(), eq(testUser), eq(testProblem), eq(List.of(1, 3)));
    }

    // ─── removeProblemFromPlan ──────────────────────────────────────

    @Test
    void removeProblemFromPlan_success() {
        StudyPlanProblem spp = StudyPlanProblem.builder().problem(testProblem).studyPlan(testPlan).build();
        testPlan.getProblems().add(spp);

        when(studyPlanRepository.findById(100L)).thenReturn(Optional.of(testPlan));
        when(studyPlanRepository.save(any())).thenReturn(testPlan);
        StudyPlanResponse mockResp = StudyPlanResponse.builder().id(100L).build();
        when(studyPlanMapper.toResponse(any())).thenReturn(mockResp);

        StudyPlanResponse result = studyPlanService.removeProblemFromPlan(100L, 10L);

        assertThat(result).isNotNull();
        assertThat(testPlan.getProblems()).isEmpty();
    }

    // ─── calendar cleanup marking ───────────────────────────────────

    @Test
    void deletePlan_marksEveryEventOfThePlan() {
        when(studyPlanRepository.existsById(100L)).thenReturn(true);
        when(revisionScheduleRepository.findCalendarEventRefsByStudyPlanId(100L)).thenReturn(List.of(
                new Object[]{"alice", "ev1"}, new Object[]{"alice", "ev2"}));

        studyPlanService.deletePlan(100L);

        InOrder order = inOrder(revisionScheduleRepository, studyPlanRepository, calendarSyncCoordinator);
        order.verify(revisionScheduleRepository).findCalendarEventRefsByStudyPlanId(100L);
        order.verify(studyPlanRepository).deleteById(100L);
        order.verify(calendarSyncCoordinator).markEventsAffected("alice", new LinkedHashSet<>(List.of("ev1", "ev2")));
    }

    @Test
    void deletePlan_withoutSyncedEvents_doesNotTouchCalendar() {
        when(studyPlanRepository.existsById(100L)).thenReturn(true);

        studyPlanService.deletePlan(100L);

        verifyNoInteractions(calendarSyncCoordinator);
    }

    @Test
    void removeProblemFromPlan_marksEventsOfRemovedProblemOnly() {
        Problem other = Problem.builder().id(11L).title("Other").build();
        StudyPlanProblem removed = StudyPlanProblem.builder().id(1L).problem(testProblem).studyPlan(testPlan).build();
        removed.getRevisionSchedules().add(RevisionSchedule.builder().id(1L).calendarEventId("evShared").build());
        removed.getRevisionSchedules().add(RevisionSchedule.builder().id(2L).calendarEventId(null).build());
        StudyPlanProblem stays = StudyPlanProblem.builder().id(2L).problem(other).studyPlan(testPlan).build();
        stays.getRevisionSchedules().add(RevisionSchedule.builder().id(3L).calendarEventId("evOther").build());
        testPlan.getProblems().addAll(List.of(removed, stays));

        when(studyPlanRepository.findById(100L)).thenReturn(Optional.of(testPlan));
        when(studyPlanRepository.save(any())).thenReturn(testPlan);
        when(studyPlanMapper.toResponse(any())).thenReturn(StudyPlanResponse.builder().id(100L).build());

        studyPlanService.removeProblemFromPlan(100L, 10L);

        verify(calendarSyncCoordinator).markEventsAffected("alice", Set.of("evShared"));
        assertThat(testPlan.getProblems()).containsExactly(stays);
    }

    @Test
    void moveProblem_requestsCalendarSyncAfterRegenerating() {
        sppWithFirstRevision(RevisionSchedule.Status.PENDING);
        when(studyPlanRepository.findById(100L)).thenReturn(Optional.of(testPlan));
        when(studyPlanRepository.save(any())).thenReturn(testPlan);
        when(studyPlanMapper.toResponse(any())).thenReturn(StudyPlanResponse.builder().id(100L).build());

        studyPlanService.moveProblem(100L, 7L, LocalDate.now().plusDays(2), "alice");

        verify(calendarSyncCoordinator).requestSync("alice");
    }
}
