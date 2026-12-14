package com.algorecall.repository;

import com.algorecall.model.RevisionSchedule;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

@Repository
public interface RevisionScheduleRepository extends JpaRepository<RevisionSchedule, Long> {

    @Query("SELECT rs FROM RevisionSchedule rs " +
           "JOIN FETCH rs.user " +
           "JOIN FETCH rs.problem " +
           "JOIN FETCH rs.studyPlanProblem spp " +
           "JOIN FETCH spp.studyPlan " +
           "WHERE rs.user.id = :userId")
    List<RevisionSchedule> findByUserId(@Param("userId") Long userId);

    List<RevisionSchedule> findByUserIdAndScheduledDate(Long userId, LocalDate date);

    List<RevisionSchedule> findByUserIdAndScheduledDateAndStatus(Long userId, LocalDate date, RevisionSchedule.Status status);

    List<RevisionSchedule> findByStudyPlanProblemId(Long studyPlanProblemId);

    long countByUserIdAndStatus(Long userId, RevisionSchedule.Status status);

    long countByUserId(Long userId);

    List<RevisionSchedule> findByUserIdAndStatusOrderByScheduledDateDesc(Long userId, RevisionSchedule.Status status);

    @Query("SELECT rs FROM RevisionSchedule rs " +
           "JOIN FETCH rs.user " +
           "JOIN FETCH rs.problem " +
           "WHERE rs.scheduledDate < :date AND rs.status = :status")
    List<RevisionSchedule> findByScheduledDateBeforeAndStatus(@Param("date") LocalDate date, @Param("status") RevisionSchedule.Status status);

    @Query("SELECT rs FROM RevisionSchedule rs " +
           "JOIN FETCH rs.user " +
           "JOIN FETCH rs.problem " +
           "JOIN FETCH rs.studyPlanProblem spp " +
           "JOIN FETCH spp.studyPlan " +
           "WHERE rs.scheduledDate = :date AND rs.status = :status AND rs.notified = :notified")
    List<RevisionSchedule> findByScheduledDateAndStatusAndNotified(
            @Param("date") LocalDate date,
            @Param("status") RevisionSchedule.Status status,
            @Param("notified") Boolean notified);

    /** Revisions of a user within [start, end] with problem and study-plan problem fetched (calendar month view). */
    @Query("SELECT rs FROM RevisionSchedule rs " +
           "JOIN FETCH rs.problem " +
           "JOIN FETCH rs.studyPlanProblem spp " +
           "WHERE rs.user.id = :userId AND rs.scheduledDate BETWEEN :start AND :end " +
           "ORDER BY rs.scheduledDate ASC, rs.id ASC")
    List<RevisionSchedule> findByUserIdAndScheduledDateBetweenFetched(
            @Param("userId") Long userId,
            @Param("start") LocalDate start,
            @Param("end") LocalDate end);

    /** Total revision count per study-plan problem: rows of [studyPlanProblemId (Long), count (Long)]. */
    @Query("SELECT rs.studyPlanProblem.id, COUNT(rs) FROM RevisionSchedule rs " +
           "WHERE rs.studyPlanProblem.id IN :sppIds GROUP BY rs.studyPlanProblem.id")
    List<Object[]> countByStudyPlanProblemIds(@Param("sppIds") Collection<Long> sppIds);

    /** Revision #1 of the given study-plan problems. */
    @Query("SELECT rs FROM RevisionSchedule rs " +
           "WHERE rs.studyPlanProblem.id IN :sppIds AND rs.revisionNumber = 1")
    List<RevisionSchedule> findFirstRevisionsByStudyPlanProblemIds(@Param("sppIds") Collection<Long> sppIds);

    /** Auto-skip PENDING revisions scheduled before the cutoff (grace period elapsed). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE RevisionSchedule rs SET rs.status = :skipped " +
           "WHERE rs.status = :pending AND rs.scheduledDate < :cutoff")
    int skipPendingScheduledBefore(@Param("cutoff") LocalDate cutoff,
                                   @Param("pending") RevisionSchedule.Status pending,
                                   @Param("skipped") RevisionSchedule.Status skipped);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE RevisionSchedule rs SET rs.notified = true WHERE rs.id IN :ids")
    int markNotified(@Param("ids") Collection<Long> ids);

    // ─── Google Calendar bookkeeping ───────────────────────────────

    /**
     * A user's revisions that still reference a Google Calendar event, with everything needed to
     * rebuild the event payload (problem, study-plan problem, study plan) fetched.
     */
    @Query("SELECT rs FROM RevisionSchedule rs " +
           "JOIN FETCH rs.problem " +
           "JOIN FETCH rs.studyPlanProblem spp " +
           "JOIN FETCH spp.studyPlan " +
           "WHERE rs.user.id = :userId AND rs.calendarEventId = :eventId " +
           "ORDER BY rs.id ASC")
    List<RevisionSchedule> findByUserIdAndCalendarEventIdFetched(@Param("userId") Long userId,
                                                                 @Param("eventId") String eventId);

    /** Distinct (owner username, calendarEventId) pairs of a study plan's revisions: rows of [String, String]. */
    @Query("SELECT DISTINCT rs.user.username, rs.calendarEventId FROM RevisionSchedule rs " +
           "WHERE rs.studyPlanProblem.studyPlan.id = :planId AND rs.calendarEventId IS NOT NULL")
    List<Object[]> findCalendarEventRefsByStudyPlanId(@Param("planId") Long planId);

    /** Points a user's revisions from one calendar event id to another (event was recreated). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE RevisionSchedule rs SET rs.calendarEventId = :newId " +
           "WHERE rs.user.id = :userId AND rs.calendarEventId = :oldId")
    int replaceCalendarEventId(@Param("userId") Long userId,
                               @Param("oldId") String oldId,
                               @Param("newId") String newId);

    /** Forgets every calendar event id of a user (calendar disconnected); remote events are left alone. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE RevisionSchedule rs SET rs.calendarEventId = NULL " +
           "WHERE rs.user.id = :userId AND rs.calendarEventId IS NOT NULL")
    int clearCalendarEventIds(@Param("userId") Long userId);

    /** The user's attempts of one problem across all plans, with the plan loaded. */
    @Query("SELECT r FROM RevisionSchedule r LEFT JOIN FETCH r.studyPlanProblem spp LEFT JOIN FETCH spp.studyPlan "
            + "WHERE r.user.id = :userId AND r.problem.id = :problemId ORDER BY r.scheduledDate, r.revisionNumber")
    List<RevisionSchedule> findByUserIdAndProblemIdFetched(@Param("userId") Long userId,
                                                          @Param("problemId") Long problemId);
}
