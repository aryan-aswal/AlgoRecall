package com.algorecall.service;

import com.algorecall.model.RevisionSchedule;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Collects Google Calendar work produced inside a DB transaction and hands it to
 * {@link GoogleCalendarService#reconcileEventsAndSync} (asynchronous) once the transaction commits.
 * <p>
 * Everything requested within one transaction is merged into a single call per user, so the Google
 * calls run once, outside the transaction, and never race each other. On rollback nothing is sent.
 * Without an active transaction the work is dispatched immediately (still asynchronously).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class CalendarSyncCoordinator {

    /** Transaction-bound resource key for the pending username → affected event ids batch. */
    private static final Object RESOURCE_KEY = new Object();

    private final GoogleCalendarService googleCalendarService;

    /** Only pushes unsynced revisions after commit (no events to clean up). */
    public void requestSync(String username) {
        enqueue(username, Set.of());
    }

    /**
     * Marks Google Calendar events whose revisions are being deleted, moved or renumbered. After
     * commit each event is deleted (no revision references it anymore) or rebuilt from the
     * revisions that still do; then unsynced revisions are pushed.
     */
    public void markEventsAffected(String username, Collection<String> eventIds) {
        enqueue(username, eventIds);
    }

    /** Distinct, non-blank calendar event ids of the given revisions. */
    public static Set<String> eventIdsOf(Collection<RevisionSchedule> revisions) {
        Set<String> ids = new LinkedHashSet<>();
        if (revisions == null) return ids;
        for (RevisionSchedule rs : revisions) {
            if (rs == null) continue;
            String id = rs.getCalendarEventId();
            if (id != null && !id.isBlank()) ids.add(id);
        }
        return ids;
    }

    @SuppressWarnings("unchecked")
    private void enqueue(String username, Collection<String> eventIds) {
        if (username == null || username.isBlank()) return;
        Set<String> ids = new LinkedHashSet<>();
        if (eventIds != null) {
            eventIds.stream().filter(Objects::nonNull).filter(id -> !id.isBlank()).forEach(ids::add);
        }

        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            dispatch(username, ids);
            return;
        }

        Map<String, Set<String>> batch = (Map<String, Set<String>>) TransactionSynchronizationManager.getResource(RESOURCE_KEY);
        if (batch == null) {
            Map<String, Set<String>> newBatch = new LinkedHashMap<>();
            TransactionSynchronizationManager.bindResource(RESOURCE_KEY, newBatch);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    newBatch.forEach(CalendarSyncCoordinator.this::dispatch);
                }

                @Override
                public void afterCompletion(int status) {
                    TransactionSynchronizationManager.unbindResourceIfPossible(RESOURCE_KEY);
                }
            });
            batch = newBatch;
        }
        batch.computeIfAbsent(username, k -> new LinkedHashSet<>()).addAll(ids);
    }

    private void dispatch(String username, Set<String> eventIds) {
        try {
            googleCalendarService.reconcileEventsAndSync(username, new LinkedHashSet<>(eventIds));
        } catch (Exception e) {
            // Never break the user's action because of the calendar.
            log.warn("Calendar sync could not be started for user {}: {}", username, e.getMessage());
        }
    }
}
