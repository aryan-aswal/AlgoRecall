package com.algorecall.profiles;

import com.algorecall.exception.BadRequestException;
import com.algorecall.mapper.StudyPlanMapper;
import com.algorecall.model.Problem;
import com.algorecall.model.RevisionSchedule;
import com.algorecall.model.StudyPlan;
import com.algorecall.model.StudyPlanProblem;
import com.algorecall.model.User;
import com.algorecall.profiles.ProfileDtos.ImportHistoryRequest;
import com.algorecall.profiles.ProfileDtos.ImportHistoryResponse;
import com.algorecall.profiles.ProfileDtos.Skipped;
import com.algorecall.repository.ProblemRepository;
import com.algorecall.repository.RevisionScheduleRepository;
import com.algorecall.repository.StudyPlanRepository;
import com.algorecall.service.CalendarSyncCoordinator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns already-solved problems into a study plan: revision #1 is the original solve (COMPLETED on the
 * solve date) and later revisions are spread from {@code startDate + floor(i / perDay)} so a long
 * history does not all land on one day.
 */
@Service
@RequiredArgsConstructor
public class HistoryImportService {

    public static final List<Integer> DEFAULT_INTERVALS = List.of(7, 30, 90);
    public static final int DEFAULT_PER_DAY = 3;
    static final int MAX_PROBLEMS = 2000;
    static final int MAX_NAME = 100;

    private final ProfileService profileService;
    private final SolvedHistoryService solvedHistoryService;
    private final ProfileQueryRepository profileQueryRepository;
    private final ProblemRepository problemRepository;
    private final StudyPlanRepository studyPlanRepository;
    private final RevisionScheduleRepository revisionScheduleRepository;
    private final StudyPlanMapper studyPlanMapper;
    private final CalendarSyncCoordinator calendarSyncCoordinator;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    /** Validated import parameters. */
    record Params(String platform, List<Long> problemIds, String name, List<Integer> intervals, int perDay,
                  LocalDate startDate) {
    }

    public ImportHistoryResponse importHistory(String username, ImportHistoryRequest request) {
        LocalDate today = LocalDate.now(clock);
        Params params = validate(request, today);
        User user = profileService.loadUser(username);

        // Remote read outside the transaction (cached for 10 minutes after GET /history).
        SolvedHistoryService.History history = solvedHistoryService.fetch(user.getId(), params.platform());
        SolvedHistoryService.CatalogMatch match = solvedHistoryService.matchCatalog(params.platform(), history.solved());
        Map<Long, SolvedHistoryService.Matched> solvedById = SolvedHistoryService.byId(match);

        return transactionTemplate.execute(status -> createPlan(username, user.getId(), params, solvedById, today));
    }

    static Params validate(ImportHistoryRequest r, LocalDate today) {
        if (r == null) throw new BadRequestException("Request body is required");
        String platform = SolvedHistoryService.requirePlatform(r.platform());
        if (r.problemIds() == null || r.problemIds().isEmpty()) throw new BadRequestException("problemIds is required");
        if (r.problemIds().size() > MAX_PROBLEMS) {
            throw new BadRequestException("At most " + MAX_PROBLEMS + " problems can be imported at once");
        }
        if (r.problemIds().stream().anyMatch(id -> id == null)) throw new BadRequestException("problemIds must not contain null");
        String name = r.name() == null ? "" : r.name().trim();
        if (name.isEmpty()) throw new BadRequestException("name is required");
        if (name.length() > MAX_NAME) throw new BadRequestException("name must be at most " + MAX_NAME + " characters");

        List<Integer> intervals = DEFAULT_INTERVALS;
        if (r.revisionIntervals() != null && !r.revisionIntervals().isEmpty()) {
            for (Integer i : r.revisionIntervals()) {
                if (i == null || i < 1 || i > 365) {
                    throw new BadRequestException("revisionIntervals must be whole days between 1 and 365");
                }
            }
            intervals = r.revisionIntervals().stream().distinct().sorted().toList();
        }
        int perDay = DEFAULT_PER_DAY;
        if (r.perDay() != null) {
            if (r.perDay() < 1 || r.perDay() > 50) throw new BadRequestException("perDay must be between 1 and 50");
            perDay = r.perDay();
        }
        LocalDate start = r.startDate() != null ? r.startDate() : today;
        if (start.isBefore(today)) {
            throw new BadRequestException("startDate " + start + " is in the past; today is " + today);
        }
        return new Params(platform, r.problemIds(), name, intervals, perDay, start);
    }

    /** Scheduled dates of revisions #2.. for the i-th imported problem (0-based). */
    static List<LocalDate> laterRevisionDates(LocalDate startDate, int index, int perDay, List<Integer> intervals) {
        LocalDate base = startDate.plusDays(index / perDay);
        List<LocalDate> dates = new ArrayList<>();
        for (Integer interval : intervals) dates.add(base.plusDays(interval));
        return dates;
    }

    private ImportHistoryResponse createPlan(String username, Long userId, Params params,
                                             Map<Long, SolvedHistoryService.Matched> solvedById, LocalDate today) {
        ZoneId zone = clock.getZone();
        Map<Long, String> planOf = new HashMap<>();
        for (Object[] row : profileQueryRepository.findPlannedProblemIds(userId)) {
            planOf.putIfAbsent((Long) row[0], (String) row[1]);
        }
        Map<Long, Problem> problems = new HashMap<>();
        for (Problem p : problemRepository.findAllById(new LinkedHashSet<>(params.problemIds()))) problems.put(p.getId(), p);

        String siteName = ProblemKeys.LEETCODE.equals(params.platform()) ? "LeetCode" : "GeeksforGeeks";
        List<Skipped> skipped = new ArrayList<>();
        List<Problem> toImport = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (Long id : params.problemIds()) {
            Problem p = problems.get(id);
            if (p == null) {
                skipped.add(new Skipped(id, "Problem not found"));
            } else if (!params.platform().equals(ProblemKeys.platformOf(p))) {
                skipped.add(new Skipped(id, "Not a " + siteName + " problem"));
            } else if (!seen.add(id)) {
                skipped.add(new Skipped(id, "Listed more than once"));
            } else if (planOf.containsKey(id)) {
                skipped.add(new Skipped(id, "Already in plan “" + planOf.get(id) + "”"));
            } else if (!solvedById.containsKey(id)) {
                skipped.add(new Skipped(id, "Not in your solved " + siteName + " history"));
            } else {
                toImport.add(p);
            }
        }
        if (toImport.isEmpty()) {
            throw new BadRequestException("Nothing to import: none of the selected problems can be added"
                    + (skipped.isEmpty() ? "" : " (" + skipped.get(0).reason() + ")"));
        }

        User user = profileService.loadUser(username);
        StudyPlan plan = StudyPlan.builder()
                .name(params.name())
                .description("Imported from your " + siteName + " solved history")
                .user(user)
                .revisionIntervals(StudyPlanMapper.formatIntervals(params.intervals()))
                .build();
        for (int i = 0; i < toImport.size(); i++) {
            Problem p = toImport.get(i);
            var solvedAt = solvedById.get(p.getId()).solvedAt();
            LocalDate solveDate = solvedAt != null ? solvedAt.atZone(zone).toLocalDate() : today;
            if (solveDate.isAfter(today)) solveDate = today;
            plan.getProblems().add(StudyPlanProblem.builder()
                    .studyPlan(plan)
                    .problem(p)
                    .orderIndex(i)
                    .completed(false)
                    .dateAdded(solveDate)
                    .build());
        }
        plan = studyPlanRepository.save(plan);

        List<RevisionSchedule> revisions = new ArrayList<>();
        for (int i = 0; i < plan.getProblems().size(); i++) {
            StudyPlanProblem spp = plan.getProblems().get(i);
            List<RevisionSchedule> own = new ArrayList<>();
            own.add(RevisionSchedule.builder()
                    .studyPlanProblem(spp).user(user).problem(spp.getProblem())
                    .revisionNumber(1).scheduledDate(spp.getDateAdded())
                    .status(RevisionSchedule.Status.COMPLETED).completedAt(spp.getDateAdded())
                    .notified(true)
                    .build());
            List<LocalDate> later = laterRevisionDates(params.startDate(), i, params.perDay(), params.intervals());
            for (int k = 0; k < later.size(); k++) {
                own.add(RevisionSchedule.builder()
                        .studyPlanProblem(spp).user(user).problem(spp.getProblem())
                        .revisionNumber(k + 2).scheduledDate(later.get(k))
                        .status(RevisionSchedule.Status.PENDING)
                        .notified(false)
                        .build());
            }
            spp.getRevisionSchedules().addAll(own);
            revisions.addAll(own);
        }
        revisionScheduleRepository.saveAll(revisions);
        // Pushes the new PENDING revisions to Google Calendar once this transaction commits.
        calendarSyncCoordinator.requestSync(user.getUsername());
        return new ImportHistoryResponse(studyPlanMapper.toResponse(plan), skipped);
    }
}
