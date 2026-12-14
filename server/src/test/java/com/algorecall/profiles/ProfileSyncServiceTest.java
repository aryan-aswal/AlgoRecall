package com.algorecall.profiles;

import com.algorecall.model.Problem;
import com.algorecall.model.RevisionSchedule;
import com.algorecall.model.StudyPlanProblem;
import com.algorecall.model.UserPreference;
import com.algorecall.profiles.ProfileDtos.SyncResponse;
import com.algorecall.repository.UserPreferenceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ProfileSyncServiceTest {

    private static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");
    /** 2026-12-14 11:30 in the app zone. */
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-14T06:00:00Z"), ZONE);
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 14);
    private static final long USER_ID = 7L;

    private UserPreferenceRepository prefsRepo;
    private ProfileQueryRepository queries;
    private LeetCodeProfileClient leetCode;
    private GfgProfileClient gfg;
    private ProfileSyncService service;
    private UserPreference prefs;

    @BeforeEach
    void setUp() {
        prefsRepo = mock(UserPreferenceRepository.class);
        queries = mock(ProfileQueryRepository.class);
        leetCode = mock(LeetCodeProfileClient.class);
        gfg = mock(GfgProfileClient.class);
        service = new ProfileSyncService(mock(ProfileService.class), prefsRepo, queries, leetCode, gfg,
                new TransactionTemplate(mock(PlatformTransactionManager.class)), CLOCK);
        prefs = UserPreference.builder().build();
        when(prefsRepo.findByUserId(USER_ID)).thenReturn(Optional.of(prefs));
        when(queries.findLastCompletedAt(anyCollection(), any())).thenReturn(List.of());
    }

    private static RevisionSchedule revision(long id, Problem p, int number, LocalDate scheduled) {
        return RevisionSchedule.builder().id(id).problem(p)
                .studyPlanProblem(StudyPlanProblem.builder().id(100 + id).problem(p).build())
                .revisionNumber(number).scheduledDate(scheduled).status(RevisionSchedule.Status.PENDING).build();
    }

    private static Problem gfgProblem(String slug) {
        return Problem.builder().id((long) slug.hashCode()).title(slug).platform("GFG").slug(slug).build();
    }

    private static Problem lcProblem(String slug) {
        return Problem.builder().id((long) slug.hashCode()).title(slug).platform("LEETCODE").slug(slug).build();
    }

    private static SolvedProblem undated(String slug) {
        return new SolvedProblem(slug, slug, null, null, "Easy");
    }

    @Test
    void gfg_firstSync_onlyRecordsBaseline() {
        prefs.setGfgHandle("geek");
        prefs.setGfgKnownSolvedSlugs(null); // never synced
        RevisionSchedule due = revision(1, gfgProblem("new-one"), 1, TODAY);
        when(queries.findDueByStatus(eq(USER_ID), eq(RevisionSchedule.Status.PENDING), eq(TODAY))).thenReturn(List.of(due));
        when(gfg.fetchSolved("geek")).thenReturn(new GfgProfileClient.GfgSolved(
                List.of(undated("old-one"), undated("new-one")), Map.of()));

        SyncResponse r = service.syncUser(USER_ID);

        assertThat(r.completed()).isEmpty();
        assertThat(due.getStatus()).isEqualTo(RevisionSchedule.Status.PENDING);
        verify(queries).updateGfgBaseline(USER_ID, "geek", "new-one\nold-one");
        verify(queries).updateSyncState(USER_ID, LocalDateTime.of(2026, 12, 14, 11, 30), null);
    }

    @Test
    void gfg_laterSync_completesOnlyNewlySolved_dueRevisions() {
        prefs.setGfgHandle("geek");
        prefs.setGfgKnownSolvedSlugs("old-one");
        RevisionSchedule newDue = revision(1, gfgProblem("new-one"), 1, TODAY.minusDays(1));
        RevisionSchedule oldDue = revision(2, gfgProblem("old-one"), 2, TODAY);
        when(queries.findDueByStatus(eq(USER_ID), any(), eq(TODAY))).thenReturn(List.of(newDue, oldDue));
        when(gfg.fetchSolved("geek")).thenReturn(new GfgProfileClient.GfgSolved(
                List.of(undated("old-one"), undated("new-one")), Map.of()));

        SyncResponse r = service.syncUser(USER_ID);

        assertThat(r.completed()).singleElement().satisfies(c -> {
            assertThat(c.revisionScheduleId()).isEqualTo(1L);
            assertThat(c.platform()).isEqualTo("GFG");
            assertThat(c.revisionNumber()).isEqualTo(1);
        });
        assertThat(newDue.getStatus()).isEqualTo(RevisionSchedule.Status.COMPLETED);
        assertThat(newDue.getCompletedAt()).isEqualTo(TODAY);
        assertThat(oldDue.getStatus()).isEqualTo(RevisionSchedule.Status.PENDING); // old solve never counts
        verify(queries).updateGfgBaseline(USER_ID, "geek", "new-one\nold-one");
    }

    @Test
    void gfg_datedSolve_usesTimestampRule() {
        prefs.setGfgHandle("geek");
        prefs.setGfgKnownSolvedSlugs("dated");
        RevisionSchedule due = revision(1, gfgProblem("dated"), 3, TODAY.minusDays(2));
        when(queries.findDueByStatus(eq(USER_ID), any(), eq(TODAY))).thenReturn(List.of(due));
        Instant yesterdayEvening = LocalDate.of(2026, 12, 13).atTime(20, 0).atZone(ZONE).toInstant();
        when(gfg.fetchSolved("geek")).thenReturn(new GfgProfileClient.GfgSolved(
                List.of(new SolvedProblem("dated", "Dated", null, yesterdayEvening, "Medium")), Map.of()));

        service.syncUser(USER_ID);

        assertThat(due.getStatus()).isEqualTo(RevisionSchedule.Status.COMPLETED);
        assertThat(due.getCompletedAt()).isEqualTo(LocalDate.of(2026, 12, 13));
    }

    @Test
    void leetCode_timestampIsReadInAppZone() {
        prefs.setLeetcodeUsername("me");
        RevisionSchedule due = revision(1, lcProblem("two-sum"), 2, TODAY);
        when(queries.findDueByStatus(eq(USER_ID), any(), eq(TODAY))).thenReturn(List.of(due));
        // 2026-12-13T20:00Z is 2026-12-14 01:30 in Asia/Kolkata → on the scheduled day
        Instant solved = Instant.parse("2026-12-13T20:00:00Z");
        when(leetCode.fetchUser("me")).thenReturn(new LeetCodeProfileClient.LeetCodeUser("me", 1, null, null,
                Map.of(), 0, 0, List.of(new SolvedProblem("two-sum", "Two Sum", null, solved, null))));

        SyncResponse r = service.syncUser(USER_ID);

        assertThat(r.completed()).hasSize(1);
        assertThat(due.getCompletedAt()).isEqualTo(TODAY);
        verify(queries, never()).updateGfgBaseline(anyLong(), any(), any());
    }

    @Test
    void leetCode_solveBeforeScheduledDay_doesNotComplete() {
        prefs.setLeetcodeUsername("me");
        RevisionSchedule due = revision(1, lcProblem("two-sum"), 2, TODAY);
        when(queries.findDueByStatus(eq(USER_ID), any(), eq(TODAY))).thenReturn(List.of(due));
        Instant solved = Instant.parse("2026-12-13T10:00:00Z"); // 15:30 on the 13th in the app zone
        when(leetCode.fetchUser("me")).thenReturn(new LeetCodeProfileClient.LeetCodeUser("me", 1, null, null,
                Map.of(), 0, 0, List.of(new SolvedProblem("two-sum", "Two Sum", null, solved, null))));

        assertThat(service.syncUser(USER_ID).completed()).isEmpty();
        assertThat(due.getStatus()).isEqualTo(RevisionSchedule.Status.PENDING);
    }

    @Test
    void fetchErrors_areReported_andStored_neverThrown() {
        prefs.setLeetcodeUsername("me");
        prefs.setGfgHandle("geek");
        prefs.setGfgKnownSolvedSlugs("a");
        when(leetCode.fetchUser("me")).thenThrow(new ProfileFetchException("LeetCode is rate-limiting requests (HTTP 429); try again in a few minutes."));
        when(gfg.fetchSolved("geek")).thenThrow(new RuntimeException("boom"));

        SyncResponse r = service.syncUser(USER_ID);

        assertThat(r.errors()).containsKeys("leetcode", "gfg");
        assertThat(r.errors().get("leetcode")).contains("HTTP 429");
        assertThat(r.checkedAt()).isEqualTo(CLOCK.instant());
        verify(queries, never()).findDueByStatus(anyLong(), any(), any());
        verify(queries, never()).updateGfgBaseline(anyLong(), any(), any()); // baseline kept on failure
        verify(queries).updateSyncState(eq(USER_ID), any(), contains("LeetCode: LeetCode is rate-limiting"));
    }

    @Test
    void syncAll_neverThrows() {
        when(queries.findUserIdsWithLinkedProfiles()).thenReturn(List.of(1L, USER_ID));
        when(prefsRepo.findByUserId(1L)).thenThrow(new RuntimeException("db down"));
        prefs.setLeetcodeUsername("me");
        when(leetCode.fetchUser("me")).thenReturn(null);

        service.syncAllLinkedUsers();

        verify(queries).updateSyncState(eq(USER_ID), any(), contains("No LeetCode user"));
    }
}
