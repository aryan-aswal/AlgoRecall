package com.algorecall.notification;

import com.algorecall.model.Notification;
import com.algorecall.model.RevisionSchedule;
import com.algorecall.model.StudyPlan;
import com.algorecall.model.StudyPlanProblem;
import com.algorecall.model.User;
import com.algorecall.model.UserPreference;
import com.algorecall.repository.NotificationRepository;
import com.algorecall.repository.UserPreferenceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.*;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class NotificationServiceTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-14T08:40:00Z"), ZoneOffset.UTC);
    private static final LocalDateTime NOW = LocalDateTime.now(CLOCK);

    private NotificationRepository notifications;
    private UserPreferenceRepository prefs;
    private NotificationService service;
    private final User user = User.builder().id(1L).username("alice").build();

    @BeforeEach
    void setUp() {
        notifications = mock(NotificationRepository.class);
        prefs = mock(UserPreferenceRepository.class);
        when(notifications.save(any())).thenAnswer(i -> i.getArgument(0));
        service = new NotificationService(notifications, prefs, CLOCK);
    }

    private RevisionSchedule revision(StudyPlan plan) {
        return revision(plan, 1);
    }

    private RevisionSchedule revision(StudyPlan plan, int number) {
        return RevisionSchedule.builder().user(user).revisionNumber(number).scheduledDate(LocalDate.of(2026, 12, 14))
                .studyPlanProblem(StudyPlanProblem.builder().studyPlan(plan).build()).build();
    }

    @Test
    void createsOneReminderPerPlanBeforeItsTime() {
        when(prefs.findByUserId(1L)).thenReturn(Optional.empty());
        StudyPlan plan = StudyPlan.builder().id(5L).name("Arrays").reminderTime(LocalTime.of(9, 0)).build();

        service.createRevisionReminders(List.of(revision(plan), revision(plan)), 30);

        ArgumentCaptor<Notification> saved = ArgumentCaptor.forClass(Notification.class);
        verify(notifications).save(saved.capture());
        assertThat(saved.getValue().getMessage()).isEqualTo("Arrays: 2 problems at 9:00 AM");
        assertThat(saved.getValue().getScheduledTime()).isEqualTo(LocalDateTime.of(2026, 12, 14, 8, 30));
        assertThat(saved.getValue().getType()).isEqualTo(Notification.Type.PUSH);
        assertThat(saved.getValue().getLink()).isEqualTo("/?tab=problems");
    }

    @Test
    void revisionOnlyReminderOpensTheRevisionsTab() {
        when(prefs.findByUserId(1L)).thenReturn(Optional.empty());
        StudyPlan plan = StudyPlan.builder().id(5L).name("Arrays").build();

        service.createRevisionReminders(List.of(revision(plan, 2), revision(plan, 3)), 30);

        ArgumentCaptor<Notification> saved = ArgumentCaptor.forClass(Notification.class);
        verify(notifications).save(saved.capture());
        assertThat(saved.getValue().getLink()).isEqualTo("/?tab=revisions");
        assertThat(saved.getValue().getMessage()).isEqualTo("Arrays: 2 problems at 9:00 AM");
    }

    @Test
    void noRemindersWhenTurnedOff() {
        when(prefs.findByUserId(1L)).thenReturn(Optional.of(UserPreference.builder().user(user).pushNotifications(false).build()));
        service.createRevisionReminders(List.of(revision(StudyPlan.builder().id(5L).build())), 30);
        verify(notifications, never()).save(any());
    }

    @Test
    void claimReturnsDueRemindersOnceAndMarksThemShown() {
        Notification n = Notification.builder().id(9L).user(user).type(Notification.Type.PUSH)
                .scheduledTime(NOW.minusMinutes(5)).sent(false).build();
        when(prefs.findByUserId(1L)).thenReturn(Optional.empty());
        when(notifications.findByUserIdAndTypeAndSentFalseAndScheduledTimeBetween(
                1L, Notification.Type.PUSH, NOW.minusHours(12), NOW)).thenReturn(List.of(n));

        assertThat(service.claimDue(1L)).containsExactly(n);
        assertThat(n.getSent()).isTrue();
        verify(notifications).saveAll(List.of(n));
    }

    @Test
    void claimShowsNothingWhenTurnedOff() {
        Notification n = Notification.builder().id(9L).user(user).type(Notification.Type.PUSH)
                .scheduledTime(NOW.minusMinutes(5)).sent(false).build();
        when(prefs.findByUserId(1L)).thenReturn(Optional.of(UserPreference.builder().user(user).pushNotifications(false).build()));
        when(notifications.findByUserIdAndTypeAndSentFalseAndScheduledTimeBetween(any(), any(), any(), any())).thenReturn(List.of(n));

        assertThat(service.claimDue(1L)).isEmpty();
        assertThat(n.getSent()).isTrue();
    }

    @Test
    void expiresOldRemindersAndLegacyEmail_keepsRecentOnes() {
        Notification old = Notification.builder().type(Notification.Type.PUSH).scheduledTime(NOW.minusHours(13)).sent(false).build();
        Notification recent = Notification.builder().type(Notification.Type.PUSH).scheduledTime(NOW.minusMinutes(1)).sent(false).build();
        Notification email = Notification.builder().type(Notification.Type.EMAIL).scheduledTime(NOW.minusMinutes(1)).sent(false).build();
        when(notifications.findByScheduledTimeBeforeAndSentFalse(NOW)).thenReturn(List.of(old, recent, email));

        service.expireStaleNotifications();

        assertThat(old.getSent()).isTrue();
        assertThat(email.getSent()).isTrue();
        assertThat(recent.getSent()).isFalse();
    }
}
