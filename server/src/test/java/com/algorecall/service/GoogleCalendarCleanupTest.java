package com.algorecall.service;

import com.algorecall.model.*;
import com.algorecall.repository.RevisionScheduleRepository;
import com.algorecall.repository.UserPreferenceRepository;
import com.algorecall.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class GoogleCalendarCleanupTest {

    private static final String TOKEN_URL = "https://oauth2.googleapis.com/token";
    private static final String EVENTS = "https://www.googleapis.com/calendar/v3/calendars/primary/events";

    private final RevisionScheduleRepository revisionRepo = mock(RevisionScheduleRepository.class);
    private final UserRepository userRepository = mock(UserRepository.class);
    private final UserPreferenceRepository prefRepo = mock(UserPreferenceRepository.class);
    private final RestTemplate restTemplate = mock(RestTemplate.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-14T10:00:00Z"), ZoneOffset.UTC);
    private GoogleCalendarService service;

    private User user;
    private UserPreference pref;
    private StudyPlan plan;

    @BeforeEach
    void setUp() {
        TransactionTemplate tx = new TransactionTemplate(mock(PlatformTransactionManager.class));
        service = new GoogleCalendarService(revisionRepo, userRepository, prefRepo, new ObjectMapper(),
                restTemplate, clock, ZoneOffset.UTC, tx);
        ReflectionTestUtils.setField(service, "calendarEnabled", true);
        ReflectionTestUtils.setField(service, "clientId", "cid");
        ReflectionTestUtils.setField(service, "clientSecret", "sec");

        user = User.builder().id(1L).username("alice").build();
        pref = UserPreference.builder().user(user).googleRefreshToken("rt").calendarSync(true).build();
        plan = StudyPlan.builder().id(100L).name("DP").user(user).reminderTime(LocalTime.of(9, 0)).build();
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(user));
        when(prefRepo.findByUserId(1L)).thenReturn(Optional.of(pref));
        when(revisionRepo.findByUserId(1L)).thenReturn(List.of());
        when(revisionRepo.findByUserIdAndCalendarEventIdFetched(eq(1L), anyString())).thenReturn(List.of());
        when(restTemplate.exchange(eq(TOKEN_URL), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok("{\"access_token\":\"at\"}"));
    }

    private RevisionSchedule rev(long id, String title, int number, String eventId) {
        Problem p = Problem.builder().id(id).title(title).platform("LEETCODE").build();
        StudyPlanProblem spp = StudyPlanProblem.builder().id(id).studyPlan(plan).problem(p).build();
        return RevisionSchedule.builder().id(id).user(user).problem(p).studyPlanProblem(spp)
                .revisionNumber(number).scheduledDate(LocalDate.of(2026, 12, 20))
                .status(RevisionSchedule.Status.PENDING).calendarEventId(eventId).build();
    }

    private static HttpClientErrorException httpError(HttpStatus status, String body) {
        return HttpClientErrorException.create(status, status.getReasonPhrase(), null,
                body.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
    }

    @Test
    void eventWithoutRemainingRevisions_isDeleted_thenSyncRuns() {
        service.reconcileEventsAndSync("alice", Set.of("ev1"));

        verify(restTemplate).exchange(eq(EVENTS + "/ev1"), eq(HttpMethod.DELETE), any(HttpEntity.class), eq(String.class));
        verify(revisionRepo).findByUserId(1L); // the regular unsynced-revision sync ran afterwards
        verify(revisionRepo, never()).replaceCalendarEventId(any(), any(), any());
    }

    @Test
    void deleteReturning404or410_isTreatedAsGone_andOtherEventsStillProcessed() {
        when(restTemplate.exchange(eq(EVENTS + "/gone"), eq(HttpMethod.DELETE), any(HttpEntity.class), eq(String.class)))
                .thenThrow(httpError(HttpStatus.GONE, "{}"));
        when(restTemplate.exchange(eq(EVENTS + "/missing"), eq(HttpMethod.DELETE), any(HttpEntity.class), eq(String.class)))
                .thenThrow(httpError(HttpStatus.NOT_FOUND, "{}"));

        assertThatCode(() -> service.reconcileEventsAndSync("alice", new LinkedHashSet<>(List.of("gone", "missing", "ok"))))
                .doesNotThrowAnyException();

        verify(restTemplate).exchange(eq(EVENTS + "/ok"), eq(HttpMethod.DELETE), any(HttpEntity.class), eq(String.class));
    }

    @Test
    void deleteServerError_isLoggedNotThrown() {
        when(restTemplate.exchange(eq(EVENTS + "/ev1"), eq(HttpMethod.DELETE), any(HttpEntity.class), eq(String.class)))
                .thenThrow(new org.springframework.web.client.HttpServerErrorException(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThatCode(() -> service.reconcileEventsAndSync("alice", Set.of("ev1"))).doesNotThrowAnyException();
        verify(revisionRepo).findByUserId(1L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void eventWithRemainingRevisions_isRebuiltFromThem() throws Exception {
        RevisionSchedule a = rev(1, "Two Sum", 2, "ev1");
        RevisionSchedule aOlder = rev(1, "Two Sum", 1, "ev1"); // same problem: deduplicated
        RevisionSchedule b = rev(2, "Coin Change", 3, "ev1");
        when(revisionRepo.findByUserIdAndCalendarEventIdFetched(1L, "ev1")).thenReturn(List.of(a, aOlder, b));
        when(restTemplate.exchange(eq(EVENTS + "/ev1"), eq(HttpMethod.PUT), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok("{}"));

        service.reconcileEventsAndSync("alice", Set.of("ev1"));

        ArgumentCaptor<HttpEntity> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).exchange(eq(EVENTS + "/ev1"), eq(HttpMethod.PUT), captor.capture(), eq(String.class));
        Map<String, Object> body = new ObjectMapper().readValue((String) captor.getValue().getBody(), Map.class);
        assertThat(body.get("summary")).isEqualTo("AlgoRecall: DP – 2 problem(s)");
        assertThat((String) body.get("description")).contains("Two Sum").contains("Coin Change");
        // 2 revisions x 15 min default
        assertThat(((Map<String, String>) body.get("end")).get("dateTime")).isEqualTo("2026-12-20T09:30:00Z");
        verify(restTemplate, never()).exchange(anyString(), eq(HttpMethod.DELETE), any(HttpEntity.class), eq(String.class));
        verify(revisionRepo, never()).replaceCalendarEventId(any(), any(), any());
    }

    @Test
    void rebuildFallsBackToCreate_remainingRevisionsArePointedAtNewEvent() {
        when(revisionRepo.findByUserIdAndCalendarEventIdFetched(1L, "ev1")).thenReturn(List.of(rev(1, "Two Sum", 2, "ev1")));
        when(restTemplate.exchange(eq(EVENTS + "/ev1"), eq(HttpMethod.PUT), any(HttpEntity.class), eq(String.class)))
                .thenThrow(httpError(HttpStatus.NOT_FOUND, "{}"));
        when(restTemplate.exchange(eq(EVENTS), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok("{\"id\":\"ev2\"}"));

        service.reconcileEventsAndSync("alice", Set.of("ev1"));

        verify(revisionRepo).replaceCalendarEventId(1L, "ev1", "ev2");
    }

    @Test
    void syncDisabled_orNotConnected_noGoogleCalls() {
        pref.setCalendarSync(false);
        service.reconcileEventsAndSync("alice", Set.of("ev1"));
        pref.setCalendarSync(true);
        pref.setGoogleRefreshToken(null);
        service.reconcileEventsAndSync("alice", Set.of("ev1"));

        verifyNoInteractions(restTemplate);
    }

    @Test
    void calendarFeatureDisabled_doesNothing() {
        ReflectionTestUtils.setField(service, "calendarEnabled", false);
        service.reconcileEventsAndSync("alice", Set.of("ev1"));
        verifyNoInteractions(restTemplate, revisionRepo);
    }

    @Test
    void invalidGrant_disconnectsAndForgetsEventIds_withoutTouchingEvents() {
        when(restTemplate.exchange(eq(TOKEN_URL), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenThrow(httpError(HttpStatus.BAD_REQUEST, "{\"error\":\"invalid_grant\"}"));

        service.reconcileEventsAndSync("alice", Set.of("ev1"));

        assertThat(pref.getGoogleRefreshToken()).isNull();
        assertThat(pref.getCalendarSync()).isFalse();
        verify(revisionRepo).clearCalendarEventIds(1L);
        verify(restTemplate, never()).exchange(startsWith(EVENTS), any(HttpMethod.class), any(HttpEntity.class), eq(String.class));
    }

    @Test
    void disconnect_clearsEventIds_leavesRemoteEventsAlone() {
        service.disconnect("alice");

        assertThat(pref.getGoogleRefreshToken()).isNull();
        assertThat(pref.getCalendarSync()).isFalse();
        verify(revisionRepo).clearCalendarEventIds(1L);
        verifyNoInteractions(restTemplate);
    }
}
