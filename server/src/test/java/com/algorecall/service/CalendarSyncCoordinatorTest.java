package com.algorecall.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CalendarSyncCoordinatorTest {

    private final GoogleCalendarService googleCalendarService = mock(GoogleCalendarService.class);
    private final CalendarSyncCoordinator coordinator = new CalendarSyncCoordinator(googleCalendarService);

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        // unbind anything a test left behind
        TransactionSynchronizationManager.getResourceMap().keySet()
                .forEach(TransactionSynchronizationManager::unbindResourceIfPossible);
    }

    private static void completeTransaction(boolean commit) {
        List<TransactionSynchronization> syncs = TransactionSynchronizationManager.getSynchronizations();
        if (commit) syncs.forEach(TransactionSynchronization::afterCommit);
        syncs.forEach(s -> s.afterCompletion(commit ? TransactionSynchronization.STATUS_COMMITTED
                : TransactionSynchronization.STATUS_ROLLED_BACK));
    }

    @Test
    void withinTransaction_mergesPerUser_andDispatchesOnlyAfterCommit() {
        TransactionSynchronizationManager.initSynchronization();

        coordinator.markEventsAffected("alice", List.of("ev1", "ev2"));
        coordinator.markEventsAffected("alice", Set.of("ev2", "ev3"));
        coordinator.requestSync("alice");
        coordinator.requestSync("bob");
        verifyNoInteractions(googleCalendarService);
        assertThat(TransactionSynchronizationManager.getSynchronizations()).hasSize(1);

        completeTransaction(true);

        verify(googleCalendarService).reconcileEventsAndSync("alice", Set.of("ev1", "ev2", "ev3"));
        verify(googleCalendarService).reconcileEventsAndSync("bob", Set.of());
        verifyNoMoreInteractions(googleCalendarService);
    }

    @Test
    void rollback_dispatchesNothing_andNextTransactionStartsClean() {
        TransactionSynchronizationManager.initSynchronization();
        coordinator.markEventsAffected("alice", List.of("ev1"));
        completeTransaction(false);
        TransactionSynchronizationManager.clearSynchronization();
        verifyNoInteractions(googleCalendarService);

        TransactionSynchronizationManager.initSynchronization();
        coordinator.markEventsAffected("alice", List.of("ev9"));
        completeTransaction(true);
        verify(googleCalendarService).reconcileEventsAndSync("alice", Set.of("ev9"));
    }

    @Test
    void withoutTransaction_dispatchesImmediately_andSwallowsErrors() {
        doThrow(new RuntimeException("executor full")).when(googleCalendarService).reconcileEventsAndSync(any(), any());

        assertThatCode(() -> coordinator.markEventsAffected("alice", List.of("ev1", " ")))
                .doesNotThrowAnyException();

        verify(googleCalendarService).reconcileEventsAndSync("alice", Set.of("ev1"));
    }

    @Test
    void blankUsername_ignored() {
        coordinator.requestSync(null);
        coordinator.markEventsAffected("", List.of("ev1"));
        verifyNoInteractions(googleCalendarService);
    }
}
