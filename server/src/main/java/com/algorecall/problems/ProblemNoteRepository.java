package com.algorecall.problems;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ProblemNoteRepository extends JpaRepository<ProblemNote, Long> {

    Optional<ProblemNote> findByUserIdAndProblemId(Long userId, Long problemId);
}
