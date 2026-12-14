package com.algorecall.scheduler;

import com.algorecall.notification.NotificationService;
import com.algorecall.service.GoogleCalendarService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;

@Component
@RequiredArgsConstructor
@Slf4j
public class RevisionReminderScheduler {

    private final RevisionReminderJobs revisionReminderJobs;
    private final NotificationService notificationService;
    private final GoogleCalendarService googleCalendarService;
    private final AtomicBoolean schedulerRunning = new AtomicBoolean(false);

    private long calendarSyncCounter = 0;

    /**
     * Runs every minute. Auto-skips revisions past the grace period, creates reminders,
     * sends notifications. Calendar sync runs every 5th invocation (~5 min).
     * Each job is a call into another bean, so its @Transactional boundary applies.
     */
    @Scheduled(fixedRate = 60000)
    public void checkAndSendReminders() {
        if (!schedulerRunning.compareAndSet(false, true)) {
            log.warn("Skipping scheduler tick because previous run is still in progress");
            return;
        }

        try {
            try {
                revisionReminderJobs.autoSkipOverdueRevisions();
            } catch (Exception e) {
                log.error("Error auto-skipping overdue revisions: {}", e.getMessage(), e);
            }
            try {
                revisionReminderJobs.createTodayReminders();
            } catch (Exception e) {
                log.error("Error creating today's reminders: {}", e.getMessage(), e);
            }
            try {
                notificationService.expireStaleNotifications();
            } catch (Exception e) {
                log.error("Error expiring old reminders: {}", e.getMessage(), e);
            }
            // Calendar sync every ~5 minutes to avoid duplicate event creation
            calendarSyncCounter++;
            if (calendarSyncCounter % 5 == 0) {
                try {
                    googleCalendarService.syncAllUsers();
                } catch (Exception e) {
                    log.error("Error syncing calendar events: {}", e.getMessage(), e);
                }
            }
        } finally {
            schedulerRunning.set(false);
        }
    }
}
