package com.algorecall.service;

import com.algorecall.dto.ProblemRequest;
import com.algorecall.dto.ProblemResponse;
import com.algorecall.exception.BadRequestException;
import com.algorecall.exception.ConflictException;
import com.algorecall.exception.NotFoundException;
import com.algorecall.mapper.ProblemMapper;
import com.algorecall.model.Problem;
import com.algorecall.repository.ProblemRepository;
import com.algorecall.repository.StudyPlanProblemRepository;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class ProblemService {

    private final ProblemRepository problemRepository;
    private final ProblemMapper problemMapper;
    private final StudyPlanProblemRepository studyPlanProblemRepository;

    static final int MAX_PAGE_SIZE = 100;
    /** Escape character used for user-supplied LIKE patterns built with the Criteria API. */
    static final char LIKE_ESCAPE = '\\';
    /**
     * Escape character for ProblemRepository.fuzzySearch (JPQL "ESCAPE '!'"): a backslash
     * literal inside an HQL string is ambiguous, so '!' is used there; backslash is then literal.
     */
    static final char JPQL_LIKE_ESCAPE = '!';

    @Transactional(readOnly = true)
    public List<String> getDistinctTopics() {
        return problemRepository.findDistinctTopics();
    }

    @Transactional(readOnly = true)
    public List<ProblemResponse> getAllProblems() {
        return problemRepository.findAll().stream()
                .map(problemMapper::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public ProblemResponse getProblemById(Long id) {
        Problem problem = problemRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Problem not found with id: " + id));
        return problemMapper.toResponse(problem);
    }

    @Transactional
    public ProblemResponse createProblem(ProblemRequest request) {
        Problem problem = problemMapper.toEntity(request);
        problem = problemRepository.save(problem);
        return problemMapper.toResponse(problem);
    }

    @Transactional
    public ProblemResponse updateProblem(Long id, ProblemRequest request) {
        Problem problem = problemRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Problem not found with id: " + id));
        problemMapper.updateEntity(problem, request);
        problem = problemRepository.save(problem);
        return problemMapper.toResponse(problem);
    }

    @Transactional
    public void deleteProblem(Long id) {
        if (!problemRepository.existsById(id)) {
            throw new NotFoundException("Problem not found with id: " + id);
        }
        // Catalog problems no longer cascade to user data; refuse to delete one that is in use.
        if (studyPlanProblemRepository.existsByProblemId(id)) {
            throw new ConflictException("Problem is used in study plans and cannot be deleted");
        }
        problemRepository.deleteById(id);
    }

    @Transactional(readOnly = true)
    public List<ProblemResponse> searchByTitle(String title) {
        return problemRepository.findByTitleContainingIgnoreCase(title).stream()
                .map(problemMapper::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<ProblemResponse> searchByTitle(String title, int limit) {
        int safeLimit = clampSize(limit);
        return problemRepository.fuzzySearch(escapeLike(title.trim().toLowerCase(), JPQL_LIKE_ESCAPE), PageRequest.of(0, safeLimit)).stream()
                .map(problemMapper::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public Page<ProblemResponse> browseProblems(String search, String platform, String difficulty,
                                                 String topic, String sortBy, int page, int size) {
        Sort sort = switch (sortBy != null ? sortBy : "number") {
            case "title" -> Sort.by("title").ascending();
            case "difficulty" -> Sort.by("difficulty").ascending();
            case "newest" -> Sort.by("createdAt").descending();
            default -> Sort.by("problemNumber").ascending().and(Sort.by("title").ascending());
        };

        Problem.Difficulty parsedDifficulty = null;
        if (difficulty != null && !difficulty.isBlank()) {
            try {
                parsedDifficulty = Problem.Difficulty.valueOf(difficulty.trim().toUpperCase());
            } catch (IllegalArgumentException e) {
                throw new BadRequestException("Invalid difficulty: must be one of EASY, MEDIUM, HARD");
            }
        }
        final Problem.Difficulty difficultyFilter = parsedDifficulty;

        Specification<Problem> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();

            if (search != null && !search.isBlank()) {
                String pattern = "%" + escapeLike(search.trim().toLowerCase()) + "%";
                Predicate titleMatch = cb.like(cb.lower(root.get("title")), pattern, LIKE_ESCAPE);
                // Also try matching problem number
                try {
                    int num = Integer.parseInt(search.trim());
                    Predicate numMatch = cb.equal(root.get("problemNumber"), num);
                    predicates.add(cb.or(titleMatch, numMatch));
                } catch (NumberFormatException e) {
                    predicates.add(titleMatch);
                }
            }

            if (platform != null && !platform.isBlank()) {
                predicates.add(cb.equal(cb.upper(root.get("platform")), platform.toUpperCase()));
            }

            if (difficulty != null && !difficulty.isBlank()) {
                predicates.add(cb.equal(root.get("difficulty"), difficultyFilter));
            }

            if (topic != null && !topic.isBlank()) {
                predicates.add(cb.like(cb.lower(root.get("topicTags")),
                        "%" + escapeLike(topic.trim().toLowerCase()) + "%", LIKE_ESCAPE));
            }

            return cb.and(predicates.toArray(new Predicate[0]));
        };

        return problemRepository.findAll(spec, PageRequest.of(Math.max(0, page), clampSize(size), sort))
                .map(problemMapper::toResponse);
    }

    static int clampSize(int size) {
        return Math.min(MAX_PAGE_SIZE, Math.max(1, size));
    }

    /** Escapes LIKE wildcards (%, _) and the escape character itself (\) in user input. */
    static String escapeLike(String input) {
        return escapeLike(input, LIKE_ESCAPE);
    }

    static String escapeLike(String input, char escapeChar) {
        if (input == null) return null;
        StringBuilder sb = new StringBuilder(input.length());
        for (char c : input.toCharArray()) {
            if (c == escapeChar || c == '%' || c == '_') sb.append(escapeChar);
            sb.append(c);
        }
        return sb.toString();
    }
}
