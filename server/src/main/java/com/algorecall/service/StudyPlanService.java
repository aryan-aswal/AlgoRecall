package com.algorecall.service;

import com.algorecall.dto.AddProblemToStudyPlanRequest;
import com.algorecall.dto.BatchAddProblemsRequest;
import com.algorecall.dto.BatchAddProblemsResponse;
import com.algorecall.dto.ImportPreviewResponse;
import com.algorecall.dto.ImportStudyPlanRequest;
import com.algorecall.dto.StudyPlanRequest;
import com.algorecall.dto.StudyPlanResponse;
import com.algorecall.dto.UpdateStudyPlanRequest;
import com.algorecall.exception.BadRequestException;
import com.algorecall.exception.ConflictException;
import com.algorecall.exception.NotFoundException;
import com.algorecall.mapper.StudyPlanMapper;
import com.algorecall.model.Problem;
import com.algorecall.model.RevisionSchedule;
import com.algorecall.model.StudyPlan;
import com.algorecall.model.StudyPlanProblem;
import com.algorecall.model.User;
import com.algorecall.repository.ProblemRepository;
import com.algorecall.repository.RevisionScheduleRepository;
import com.algorecall.repository.StudyPlanProblemRepository;
import com.algorecall.repository.StudyPlanRepository;
import com.algorecall.repository.UserRepository;
import com.algorecall.scraper.LeetCodeImporter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

@Service
@RequiredArgsConstructor
@Slf4j
public class StudyPlanService {

    private final StudyPlanRepository studyPlanRepository;
    private final UserRepository userRepository;
    private final ProblemRepository problemRepository;
    private final StudyPlanMapper studyPlanMapper;
    private final RevisionService revisionService;
    private final LeetCodeImporter leetCodeImporter;
    private final CalendarSyncCoordinator calendarSyncCoordinator;
    private final RevisionScheduleRepository revisionScheduleRepository;
    private final StudyPlanProblemRepository studyPlanProblemRepository;
    private final StudyPlanImportResolver importResolver;
    private final Clock clock;

    /** Above this many problems missing tags, the (slow, remote) tag fetch is skipped for bulk operations. */
    static final int MAX_BULK_TAG_FETCH = 50;
    private static final int MAX_LISTED_UNRESOLVED = 20;

    @Transactional(readOnly = true)
    public List<StudyPlanResponse> getPlansByUsername(String username) {
        return studyPlanRepository.findByUserUsername(username).stream()
                .map(studyPlanMapper::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public StudyPlanResponse getPlanById(Long id) {
        StudyPlan plan = studyPlanRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Study plan not found with id: " + id));
        return studyPlanMapper.toResponse(plan);
    }

    @Transactional
    public StudyPlanResponse createPlan(StudyPlanRequest request, String username) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));
        StudyPlan plan = studyPlanMapper.toEntity(request, user);
        plan = studyPlanRepository.save(plan);

        // Add problems if provided
        if (request.getProblemIds() != null && !request.getProblemIds().isEmpty()) {
            List<Integer> intervals = request.getRevisionIntervals();

            // Look up all problems first (de-duplicated, order preserved)
            List<Problem> problems = new ArrayList<>();
            for (Long problemId : new LinkedHashSet<>(request.getProblemIds())) {
                if (problemId == null) continue;
                Problem problem = problemRepository.findById(problemId)
                        .orElseThrow(() -> new NotFoundException("Problem not found with id: " + problemId));
                problems.add(problem);
            }

            fetchMissingTopicTags(problems, Integer.MAX_VALUE);

            int order = 0;
            for (Problem problem : problems) {

                StudyPlanProblem spp = StudyPlanProblem.builder()
                        .studyPlan(plan)
                        .problem(problem)
                        .orderIndex(order++)
                        .completed(false)
                        .dateAdded(LocalDate.now(clock))
                        .build();

                plan.getProblems().add(spp);
            }
            plan = studyPlanRepository.save(plan);

            // Generate revision schedules for each problem
            for (StudyPlanProblem spp : plan.getProblems()) {
                revisionService.generateRevisions(spp, user, spp.getProblem(), intervals);
            }

            syncCalendarAfterCommit(username);
        }

        return studyPlanMapper.toResponse(plan);
    }

    /**
     * Partial update. When the (normalized) revision intervals change, every problem's future
     * PENDING revisions are rescheduled from its dateAdded (history and today's/overdue work untouched).
     */
    @Transactional
    public StudyPlanResponse updatePlan(Long id, UpdateStudyPlanRequest request, String username) {
        StudyPlan plan = loadOwnedPlan(id, username);
        List<Integer> oldIntervals = RevisionService.normalizeIntervals(
                StudyPlanMapper.parseIntervals(plan.getRevisionIntervals()));

        studyPlanMapper.updateEntity(plan, request);

        boolean rescheduled = false;
        if (request.getRevisionIntervals() != null && !request.getRevisionIntervals().isEmpty()) {
            List<Integer> newIntervals = RevisionService.normalizeIntervals(request.getRevisionIntervals());
            if (!newIntervals.equals(oldIntervals)) {
                for (StudyPlanProblem spp : plan.getProblems()) {
                    revisionService.rescheduleFutureRevisions(spp, plan.getUser(), newIntervals);
                }
                rescheduled = true;
            }
        }

        plan = studyPlanRepository.save(plan);
        if (rescheduled) {
            // Stale events were marked by rescheduleFutureRevisions; cleanup + sync run after commit.
            syncCalendarAfterCommit(username);
        }
        return studyPlanMapper.toResponse(plan);
    }

    @Transactional
    public void deletePlan(Long id) {
        if (!studyPlanRepository.existsById(id)) {
            throw new NotFoundException("Study plan not found with id: " + id);
        }
        // All of the plan's revisions go away: every plan-day event it had is deleted after commit.
        Map<String, Set<String>> eventIdsByUser = new LinkedHashMap<>();
        for (Object[] row : revisionScheduleRepository.findCalendarEventRefsByStudyPlanId(id)) {
            eventIdsByUser.computeIfAbsent((String) row[0], k -> new LinkedHashSet<>()).add((String) row[1]);
        }
        // Cascades StudyPlan -> StudyPlanProblem -> RevisionSchedule, so no FK violation.
        studyPlanRepository.deleteById(id);
        eventIdsByUser.forEach(calendarSyncCoordinator::markEventsAffected);
    }

    @Transactional
    public StudyPlanResponse addProblemToPlan(Long planId, AddProblemToStudyPlanRequest request, String username) {
        StudyPlan plan = studyPlanRepository.findById(planId)
                .orElseThrow(() -> new NotFoundException("Study plan not found"));

        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));

        if (plan.getUser() == null || !Objects.equals(plan.getUser().getId(), user.getId())) {
            throw new AccessDeniedException("You do not have access to this study plan");
        }

        // Look up the problem by platform + problemNumber
        Problem problem = problemRepository.findByPlatformAndProblemNumber(
                        request.getPlatform().toUpperCase(), request.getProblemNumber())
                .orElseThrow(() -> new NotFoundException(
                        "Problem not found for platform: " + request.getPlatform()
                                + ", number: " + request.getProblemNumber()));

        boolean alreadyInPlan = plan.getProblems().stream()
                .anyMatch(existing -> Objects.equals(existing.getProblem().getId(), problem.getId()));
        if (alreadyInPlan) {
            throw new ConflictException("Problem already in plan");
        }

        // Auto-fetch topic tags if missing
        leetCodeImporter.ensureTopicTags(problem);

        int nextOrder = plan.getProblems().size();

        StudyPlanProblem spp = StudyPlanProblem.builder()
                .studyPlan(plan)
                .problem(problem)
                .orderIndex(nextOrder)
                .completed(false)
                .dateAdded(LocalDate.now(clock))
                .build();

        plan.getProblems().add(spp);
        plan = studyPlanRepository.save(plan);

        // Get the persisted StudyPlanProblem (with generated ID)
        StudyPlanProblem savedSpp = plan.getProblems().get(plan.getProblems().size() - 1);

        // Generate revision schedule entries
        // Fall back to the plan's stored intervals when the request has none
        List<Integer> intervals = request.getRevisionIntervals();
        if (intervals == null || intervals.isEmpty()) {
            intervals = StudyPlanMapper.parseIntervals(plan.getRevisionIntervals());
        }
        revisionService.generateRevisions(savedSpp, user, problem, intervals);

        syncCalendarAfterCommit(username);

        return studyPlanMapper.toResponse(plan);
    }

    @Transactional
    public StudyPlanResponse removeProblemFromPlan(Long planId, Long problemId) {
        StudyPlan plan = studyPlanRepository.findById(planId)
                .orElseThrow(() -> new NotFoundException("Study plan not found"));

        // Their plan-day events are deleted, or rebuilt without this problem, after commit.
        Set<String> affectedEventIds = new LinkedHashSet<>();
        for (StudyPlanProblem spp : plan.getProblems()) {
            if (spp.getProblem().getId().equals(problemId)) {
                affectedEventIds.addAll(CalendarSyncCoordinator.eventIdsOf(spp.getRevisionSchedules()));
            }
        }

        // orphanRemoval on StudyPlan.problems deletes the StudyPlanProblem, which cascades
        // the removal to its RevisionSchedules (no FK violation).
        boolean removed = plan.getProblems().removeIf(spp -> spp.getProblem().getId().equals(problemId));
        plan = studyPlanRepository.save(plan);
        if (removed && !affectedEventIds.isEmpty() && plan.getUser() != null) {
            calendarSyncCoordinator.markEventsAffected(plan.getUser().getUsername(), affectedEventIds);
        }
        return studyPlanMapper.toResponse(plan);
    }

    /**
     * Moves a not-yet-started problem to a new start date and regenerates all its revisions from it.
     *
     * @throws ConflictException when the first attempt is already completed/skipped or the date is in the past
     */
    @Transactional
    public StudyPlanResponse moveProblem(Long planId, Long studyPlanProblemId, LocalDate newDate, String username) {
        StudyPlan plan = loadOwnedPlan(planId, username);
        StudyPlanProblem spp = plan.getProblems().stream()
                .filter(p -> Objects.equals(p.getId(), studyPlanProblemId))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Problem not found in this study plan"));

        LocalDate today = LocalDate.now(clock);
        if (newDate == null) {
            throw new BadRequestException("Date is required");
        }
        if (newDate.isBefore(today)) {
            throw new ConflictException("Cannot move a problem to a past date (" + newDate + "); today is " + today);
        }
        RevisionSchedule first = spp.getRevisionSchedules() == null ? null : spp.getRevisionSchedules().stream()
                .filter(rs -> rs.getRevisionNumber() != null)
                .min(Comparator.comparingInt(RevisionSchedule::getRevisionNumber))
                .orElse(null);
        if (first != null && first.getStatus() != RevisionSchedule.Status.PENDING) {
            throw new ConflictException("This problem has already been started (first attempt is "
                    + first.getStatus().name().toLowerCase() + "), so its date can no longer be changed");
        }

        List<Integer> intervals = StudyPlanMapper.parseIntervals(plan.getRevisionIntervals());
        revisionService.regenerateAllRevisions(spp, plan.getUser(), intervals, newDate);
        plan = studyPlanRepository.save(plan);
        // Old events were marked by regenerateAllRevisions; cleanup + sync of the new dates run after commit.
        syncCalendarAfterCommit(username);
        return studyPlanMapper.toResponse(plan);
    }

    /**
     * Adds several catalog problems, each starting on its own date (default today), using the plan's
     * stored intervals. Problems already in the plan (or repeated in the request) and unknown ids are skipped.
     */
    @Transactional
    public BatchAddProblemsResponse addProblemsBatch(Long planId, BatchAddProblemsRequest request, String username) {
        StudyPlan plan = loadOwnedPlan(planId, username);
        LocalDate today = LocalDate.now(clock);
        List<BatchAddProblemsRequest.Item> items = request.getProblems() != null ? request.getProblems() : List.of();

        for (int i = 0; i < items.size(); i++) {
            BatchAddProblemsRequest.Item item = items.get(i);
            if (item == null || item.getProblemId() == null) {
                throw new BadRequestException("problems[" + i + "]: problemId is required");
            }
            if (item.getDate() != null && item.getDate().isBefore(today)) {
                throw new BadRequestException("problems[" + i + "]: date " + item.getDate()
                        + " is in the past; today is " + today);
            }
        }

        Set<Long> requestedIds = new LinkedHashSet<>();
        for (BatchAddProblemsRequest.Item item : items) requestedIds.add(item.getProblemId());
        Map<Long, Problem> problemsById = new HashMap<>();
        for (Problem p : problemRepository.findAllById(requestedIds)) problemsById.put(p.getId(), p);

        Set<Long> inPlan = new HashSet<>();
        for (StudyPlanProblem existing : plan.getProblems()) inPlan.add(existing.getProblem().getId());

        List<BatchAddProblemsResponse.Skipped> skipped = new ArrayList<>();
        List<StudyPlanProblem> toAdd = new ArrayList<>();
        int nextOrder = plan.getProblems().size();
        for (BatchAddProblemsRequest.Item item : items) {
            Problem problem = problemsById.get(item.getProblemId());
            if (problem == null) {
                skipped.add(new BatchAddProblemsResponse.Skipped(item.getProblemId(), "Problem not found"));
                continue;
            }
            if (!inPlan.add(problem.getId())) {
                skipped.add(new BatchAddProblemsResponse.Skipped(item.getProblemId(), "Already in plan"));
                continue;
            }
            toAdd.add(StudyPlanProblem.builder()
                    .studyPlan(plan)
                    .problem(problem)
                    .orderIndex(nextOrder++)
                    .completed(false)
                    .dateAdded(item.getDate() != null ? item.getDate() : today)
                    .build());
        }

        if (!toAdd.isEmpty()) {
            fetchMissingTopicTags(toAdd.stream().map(StudyPlanProblem::getProblem).toList(), MAX_BULK_TAG_FETCH);
            List<Integer> intervals = StudyPlanMapper.parseIntervals(plan.getRevisionIntervals());
            for (StudyPlanProblem spp : toAdd) {
                StudyPlanProblem saved = studyPlanProblemRepository.save(spp);
                plan.getProblems().add(saved);
                revisionService.generateRevisions(saved, plan.getUser(), saved.getProblem(), intervals,
                        saved.getDateAdded());
            }
            syncCalendarAfterCommit(username);
        }

        return BatchAddProblemsResponse.builder()
                .plan(studyPlanMapper.toResponse(plan))
                .skipped(skipped)
                .build();
    }

    /** Validates and resolves a JSON plan without writing anything. */
    @Transactional(readOnly = true)
    public ImportPreviewResponse previewImport(ImportStudyPlanRequest request) {
        return importResolver.resolve(request).preview();
    }

    /**
     * Creates a plan from a JSON import in one transaction. Each resolved problem starts on its
     * schedule date and gets revisions generated from that date with the plan's intervals.
     *
     * @param skipUnresolved when false, any unresolved reference rejects the whole import
     */
    @Transactional
    public StudyPlanResponse importPlan(ImportStudyPlanRequest request, boolean skipUnresolved, String username) {
        StudyPlanImportResolver.Resolution resolution = importResolver.resolve(request);
        ImportPreviewResponse preview = resolution.preview();
        if (resolution.hasErrors()) {
            throw new BadRequestException("Invalid study plan: " + String.join("; ", preview.getErrors()));
        }
        if (!resolution.unresolved().isEmpty() && !skipUnresolved) {
            List<String> listed = resolution.unresolved().stream().limit(MAX_LISTED_UNRESOLVED).toList();
            int more = resolution.unresolved().size() - listed.size();
            throw new BadRequestException(resolution.unresolved().size()
                    + " problem reference(s) could not be resolved: " + String.join("; ", listed)
                    + (more > 0 ? "; ... and " + more + " more" : "")
                    + ". Fix them or import with skipUnresolved=true");
        }
        if (resolution.entries().isEmpty()) {
            throw new BadRequestException("No problems to import");
        }

        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));

        StudyPlan plan = StudyPlan.builder()
                .name(preview.getName())
                .description(preview.getDescription())
                .user(user)
                .revisionIntervals(StudyPlanMapper.formatIntervals(resolution.intervals()))
                .reminderTime(resolution.reminderTime())
                .build();

        int order = 0;
        for (StudyPlanImportResolver.Entry entry : resolution.entries()) {
            plan.getProblems().add(StudyPlanProblem.builder()
                    .studyPlan(plan)
                    .problem(entry.problem())
                    .orderIndex(order++)
                    .completed(false)
                    .dateAdded(entry.date())
                    .build());
        }
        fetchMissingTopicTags(resolution.entries().stream().map(StudyPlanImportResolver.Entry::problem).toList(),
                MAX_BULK_TAG_FETCH);

        plan = studyPlanRepository.save(plan);
        for (StudyPlanProblem spp : plan.getProblems()) {
            revisionService.generateRevisions(spp, user, spp.getProblem(), resolution.intervals(), spp.getDateAdded());
        }
        syncCalendarAfterCommit(username);
        return studyPlanMapper.toResponse(plan);
    }

    // ─────────────────────────────── Helpers ───────────────────────────────

    /** Loads a plan and enforces that it belongs to {@code username}. */
    private StudyPlan loadOwnedPlan(Long planId, String username) {
        StudyPlan plan = studyPlanRepository.findById(planId)
                .orElseThrow(() -> new NotFoundException("Study plan not found with id: " + planId));
        if (plan.getUser() == null || username == null || !username.equals(plan.getUser().getUsername())) {
            throw new AccessDeniedException("You do not have access to this study plan");
        }
        return plan;
    }

    /**
     * Fetches missing LeetCode topic tags in parallel (HTTP only on worker threads), applying the DB
     * updates on the calling thread. Skipped when more than {@code maxFetches} problems need tags.
     */
    private void fetchMissingTopicTags(List<Problem> problems, int maxFetches) {
        List<Problem> missing = problems.stream()
                .filter(p -> "LEETCODE".equals(p.getPlatform())
                        && (p.getTopicTags() == null || p.getTopicTags().isBlank()))
                .distinct()
                .toList();
        if (missing.isEmpty()) return;
        if (missing.size() > maxFetches) {
            log.info("Skipping topic-tag fetch for {} problems (limit {})", missing.size(), maxFetches);
            return;
        }
        Map<Problem, CompletableFuture<String>> tagFutures = new LinkedHashMap<>();
        for (Problem p : missing) {
            tagFutures.put(p, CompletableFuture.supplyAsync(() -> leetCodeImporter.fetchTopicTags(p.getSlug())));
        }
        for (var entry : tagFutures.entrySet()) {
            try {
                String tags = entry.getValue().join();
                if (tags != null && !tags.isBlank()) {
                    entry.getKey().setTopicTags(tags);
                    problemRepository.save(entry.getKey());
                }
            } catch (Exception e) {
                log.warn("Failed to fetch topic tags for '{}': {}", entry.getKey().getTitle(), e.getMessage());
            }
        }
    }

    /**
     * Pushes unsynced revisions to Google Calendar after the current transaction commits (merged with
     * any event cleanup marked in the same transaction; asynchronous, failures only logged).
     */
    private void syncCalendarAfterCommit(String username) {
        calendarSyncCoordinator.requestSync(username);
    }
}
