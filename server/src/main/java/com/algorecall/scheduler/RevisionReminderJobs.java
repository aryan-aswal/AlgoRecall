package com.algorecall.scheduler;

import com.algorecall.model.RevisionSchedule;
import com.algorecall.notification.NotificationService;
import com.algorecall.repository.RevisionScheduleRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

/**
 * Transactional bodies of the reminder scheduler jobs. They live in their own bean so that the
 * calls from {@link RevisionReminderScheduler} go through the Spring proxy and actually get a
 * transaction (self-invocation would bypass {@code @Transactional}).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RevisionReminderJobs {

    /**
     * PENDING revisions stay actionable (shown as "overdue") for this many days after their
     * scheduled date; only after that are they auto-skipped.
     */
    public static final int AUTO_SKIP_GRACE_DAYS = 7;

    private final RevisionScheduleRepository revisionScheduleRepository;
    private final NotificationService notificationService;
    private final Clock clock;

    @Value("${app.notification.reminder-minutes:30}")
    private int reminderMinutes;

    @Transactional
    public void autoSkipOverdueRevisions() {
        LocalDate cutoff = LocalDate.now(clock).minusDays(AUTO_SKIP_GRACE_DAYS);
        int skipped = revisionScheduleRepository.skipPendingScheduledBefore(
                cutoff, RevisionSchedule.Status.PENDING, RevisionSchedule.Status.SKIPPED);
        if (skipped > 0) {
            log.info("Auto-skipped {} revision(s) still pending more than {} days after their scheduled date (before {})",
                    skipped, AUTO_SKIP_GRACE_DAYS, cutoff);
        }
    }

    /**
     * Creates today's reminder notifications and marks the revisions notified in the same
     * transaction, so a failure can't leave notifications without the flag (or vice versa).
     */
    @Transactional
    public void createTodayReminders() {
        LocalDate today = LocalDate.now(clock);
        List<RevisionSchedule> todaysRevisions = revisionScheduleRepository
                .findByScheduledDateAndStatusAndNotified(today, RevisionSchedule.Status.PENDING, false);

        if (todaysRevisions.isEmpty()) return;

        notificationService.createRevisionReminders(todaysRevisions, reminderMinutes);

        List<Long> ids = todaysRevisions.stream().map(RevisionSchedule::getId).toList();
        revisionScheduleRepository.markNotified(ids);
    }
}
