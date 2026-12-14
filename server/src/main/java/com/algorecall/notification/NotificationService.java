package com.algorecall.notification;

import com.algorecall.model.Notification;
import com.algorecall.model.RevisionSchedule;
import com.algorecall.model.StudyPlan;
import com.algorecall.model.User;
import com.algorecall.model.UserPreference;
import com.algorecall.repository.NotificationRepository;
import com.algorecall.repository.UserPreferenceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Study reminders. The server stores one reminder per study plan and day; the macOS app collects due
 * reminders ({@link #claimDue}) and shows them as system notifications, and the bell lists them in the app.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NotificationService {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH);

    /** Reminders not shown within this many hours of their time (e.g. the Mac was off) are dropped, not shown late. */
    static final long MAX_NOTIFICATION_AGE_HOURS = 12;

    private final NotificationRepository notificationRepository;
    private final UserPreferenceRepository userPreferenceRepository;
    private final Clock clock;

    static final String TODAY_PROBLEMS = "/?tab=problems";
    static final String TODAY_REVISIONS = "/?tab=revisions";

    @Transactional
    public Notification createNotification(User user, String message, LocalDateTime scheduledTime, Notification.Type type) {
        return createNotification(user, message, scheduledTime, type, null);
    }

    @Transactional
    public Notification createNotification(User user, String message, LocalDateTime scheduledTime, Notification.Type type,
                                           String link) {
        return notificationRepository.save(Notification.builder()
                .user(user)
                .message(message)
                .scheduledTime(scheduledTime)
                .type(type)
                .link(link)
                .sent(false)
                .build());
    }

    /** One reminder per user and study plan, {@code reminderMinutes} before the plan's reminder time. */
    @Transactional
    public void createRevisionReminders(List<RevisionSchedule> revisions, int reminderMinutes) {
        if (revisions.isEmpty()) return;

        Map<String, List<RevisionSchedule>> grouped = revisions.stream()
                .collect(Collectors.groupingBy(r -> r.getUser().getId() + "|"
                        + (r.getStudyPlanProblem() != null ? r.getStudyPlanProblem().getStudyPlan().getId() : 0L)));

        for (List<RevisionSchedule> group : grouped.values()) {
            RevisionSchedule first = group.get(0);
            User user = first.getUser();
            UserPreference pref = userPreferenceRepository.findByUserId(user.getId()).orElse(null);
            if (pref != null && !Boolean.TRUE.equals(pref.getPushNotifications())) continue;

            StudyPlan plan = first.getStudyPlanProblem() != null ? first.getStudyPlanProblem().getStudyPlan() : null;
            LocalTime reminderTime = plan != null && plan.getReminderTime() != null ? plan.getReminderTime() : LocalTime.of(9, 0);
            String planName = plan != null && plan.getName() != null && !plan.getName().isBlank() ? plan.getName() : "Study Plan";
            LocalDateTime scheduledTime = first.getScheduledDate().atTime(reminderTime).minusMinutes(reminderMinutes);

            String message = String.format("%s: %d problem%s at %s", planName, group.size(),
                    group.size() == 1 ? "" : "s", reminderTime.format(TIME));
            // Revision #1 is the first attempt (a new problem); later numbers are revisions.
            boolean onlyRevisions = group.stream().allMatch(r -> r.getRevisionNumber() != null && r.getRevisionNumber() > 1);
            createNotification(user, message, scheduledTime, Notification.Type.PUSH,
                    onlyRevisions ? TODAY_REVISIONS : TODAY_PROBLEMS);
            log.info("Created reminder for user {} plan '{}' (fires at {})", user.getUsername(), planName, scheduledTime);
        }
    }

    /**
     * Returns the user's reminders that are due and not yet shown, and marks them shown. Called by the
     * macOS app, which displays each one as a system notification.
     */
    @Transactional
    public List<Notification> claimDue(Long userId) {
        LocalDateTime now = LocalDateTime.now(clock);
        UserPreference pref = userPreferenceRepository.findByUserId(userId).orElse(null);
        List<Notification> due = notificationRepository.findByUserIdAndTypeAndSentFalseAndScheduledTimeBetween(
                userId, Notification.Type.PUSH, now.minusHours(MAX_NOTIFICATION_AGE_HOURS), now);
        due.forEach(n -> n.setSent(true));
        notificationRepository.saveAll(due);
        return pref != null && !Boolean.TRUE.equals(pref.getPushNotifications()) ? List.of() : due;
    }

    /** Drops reminders that are too old to show, and legacy email/SMS rows (those channels were removed). */
    @Transactional
    public void expireStaleNotifications() {
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime cutoff = now.minusHours(MAX_NOTIFICATION_AGE_HOURS);
        List<Notification> stale = notificationRepository.findByScheduledTimeBeforeAndSentFalse(now).stream()
                .filter(n -> n.getType() != Notification.Type.PUSH || n.getScheduledTime().isBefore(cutoff))
                .toList();
        stale.forEach(n -> n.setSent(true));
        notificationRepository.saveAll(stale);
        if (!stale.isEmpty()) log.info("Expired {} reminders", stale.size());
    }

    /** Due reminders for the bell, newest first. */
    @Transactional(readOnly = true)
    public List<Notification> getUserNotifications(Long userId) {
        return notificationRepository.findDueByUserIdAndType(userId, Notification.Type.PUSH, LocalDateTime.now(clock));
    }
}
