package com.algorecall.repository;

import com.algorecall.model.StudyPlanProblem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public interface StudyPlanProblemRepository extends JpaRepository<StudyPlanProblem, Long> {

    List<StudyPlanProblem> findByStudyPlanIdOrderByOrderIndexAsc(Long studyPlanId);

    Optional<StudyPlanProblem> findByStudyPlanIdAndProblemId(Long studyPlanId, Long problemId);

    void deleteByStudyPlanIdAndProblemId(Long studyPlanId, Long problemId);

    boolean existsByProblemId(Long problemId);

    /** Study-plan problems of a user added within [start, end], with problem fetched. */
    @Query("SELECT spp FROM StudyPlanProblem spp " +
           "JOIN FETCH spp.problem " +
           "JOIN spp.studyPlan sp " +
           "WHERE sp.user.id = :userId AND spp.dateAdded BETWEEN :start AND :end " +
           "ORDER BY sp.id ASC, spp.orderIndex ASC")
    List<StudyPlanProblem> findByUserIdAndDateAddedBetween(
            @Param("userId") Long userId,
            @Param("start") LocalDate start,
            @Param("end") LocalDate end);
}
