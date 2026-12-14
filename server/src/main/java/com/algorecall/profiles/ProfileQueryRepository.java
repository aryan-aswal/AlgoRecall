package com.algorecall.profiles;

import com.algorecall.model.Problem;
import com.algorecall.model.RevisionSchedule;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

/** Queries used by the coding-profile features (kept here so shared repositories stay untouched). */
public interface ProfileQueryRepository extends Repository<RevisionSchedule, Long> {

    /** PENDING revisions of a user scheduled on/before {@code today}, with problem and study-plan problem fetched. */
    @Query("SELECT rs FROM RevisionSchedule rs " +
           "JOIN FETCH rs.problem " +
           "JOIN FETCH rs.studyPlanProblem " +
           "WHERE rs.user.id = :userId AND rs.status = :status AND rs.scheduledDate <= :today " +
           "ORDER BY rs.scheduledDate ASC, rs.revisionNumber ASC")
    List<RevisionSchedule> findDueByStatus(@Param("userId") Long userId,
                                           @Param("status") RevisionSchedule.Status status,
                                           @Param("today") LocalDate today);

    /** Latest completedAt per study-plan problem: rows of [sppId (Long), LocalDate]. */
    @Query("SELECT rs.studyPlanProblem.id, MAX(rs.completedAt) FROM RevisionSchedule rs " +
           "WHERE rs.studyPlanProblem.id IN :sppIds AND rs.status = :status AND rs.completedAt IS NOT NULL " +
           "GROUP BY rs.studyPlanProblem.id")
    List<Object[]> findLastCompletedAt(@Param("sppIds") Collection<Long> sppIds,
                                       @Param("status") RevisionSchedule.Status status);

    /** Problems in any of the user's plans: rows of [problemId (Long), planName (String)]. */
    @Query("SELECT spp.problem.id, sp.name FROM StudyPlanProblem spp JOIN spp.studyPlan sp " +
           "WHERE sp.user.id = :userId ORDER BY sp.id ASC")
    List<Object[]> findPlannedProblemIds(@Param("userId") Long userId);

    @Query("SELECT p FROM Problem p WHERE p.platform = :platform AND LOWER(p.slug) IN :slugs")
    List<Problem> findProblemsBySlugs(@Param("platform") String platform, @Param("slugs") Collection<String> slugs);

    @Query("SELECT p FROM Problem p WHERE p.platform = :platform AND p.url IN :urls")
    List<Problem> findProblemsByUrls(@Param("platform") String platform, @Param("urls") Collection<String> urls);

    @Query("SELECT p FROM Problem p WHERE p.platform = :platform AND p.problemNumber IN :numbers")
    List<Problem> findProblemsByNumbers(@Param("platform") String platform,
                                        @Param("numbers") Collection<Integer> numbers);

    /** Users with at least one linked coding profile. */
    @Query("SELECT p.user.id FROM UserPreference p " +
           "WHERE (p.leetcodeUsername IS NOT NULL AND p.leetcodeUsername <> '') " +
           "OR (p.gfgHandle IS NOT NULL AND p.gfgHandle <> '')")
    List<Long> findUserIdsWithLinkedProfiles();

    /** Targeted update so a concurrent settings save is never overwritten (and vice versa). */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE UserPreference p SET p.profilesLastSyncAt = :at, p.profilesLastSyncError = :error " +
           "WHERE p.user.id = :userId")
    int updateSyncState(@Param("userId") Long userId, @Param("at") LocalDateTime at, @Param("error") String error);

    /** Replaces the GfG solved-slug baseline, only if the handle is still the one that was synced. */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE UserPreference p SET p.gfgKnownSolvedSlugs = :slugs " +
           "WHERE p.user.id = :userId AND p.gfgHandle = :handle")
    int updateGfgBaseline(@Param("userId") Long userId, @Param("handle") String handle, @Param("slugs") String slugs);

    /** Revisions auto-completed from linked profiles, newest first (problem, plan problem and plan loaded). */
    @Query("SELECT rs FROM RevisionSchedule rs JOIN FETCH rs.problem p JOIN FETCH rs.studyPlanProblem spp JOIN FETCH spp.studyPlan sp " +
           "WHERE rs.user.id = :userId AND rs.completedVia IS NOT NULL ORDER BY rs.completedAt DESC, rs.id DESC")
    List<RevisionSchedule> findAutoCompleted(@Param("userId") Long userId, org.springframework.data.domain.Pageable page);
}
