package com.algorecall.service;

import com.algorecall.dto.CalendarMonthResponse;
import com.algorecall.dto.RevisionScheduleResponse;
import com.algorecall.model.*;
import com.algorecall.exception.BadRequestException;
import com.algorecall.repository.RevisionScheduleRepository;
import com.algorecall.repository.StudyPlanProblemRepository;
import com.algorecall.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.util.*;

@Service
@RequiredArgsConstructor
public class RevisionService {

    public static final List<Integer> DEFAULT_INTERVALS = List.of(1, 3, 7, 30);

    private final RevisionScheduleRepository revisionScheduleRepository;
    private final UserRepository userRepository;
    private final StudyPlanProblemRepository studyPlanProblemRepository;
    private final Clock clock;
    private final CalendarSyncCoordinator calendarSyncCoordinator;

    /** Generates revisions starting today (app time zone). */
    @Transactional
    public List<RevisionSchedule> generateRevisions(StudyPlanProblem spp, User user, Problem problem, List<Integer> intervals) {
        return generateRevisions(spp, user, problem, intervals, LocalDate.now(clock));
    }

    /**
     * Generates the full revision schedule from {@code baseDate}: revision #1 on the base date (day 0)
     * and revision #(i+2) at base + intervals[i] days (intervals normalized: positive, distinct, ascending).
     */
    @Transactional
    public List<RevisionSchedule> generateRevisions(StudyPlanProblem spp, User user, Problem problem,
                                                    List<Integer> intervals, LocalDate baseDate) {
        List<LocalDate> dates = scheduleDates(baseDate, intervals);
        List<RevisionSchedule> schedules = new ArrayList<>();
        for (int i = 0; i < dates.size(); i++) {
            schedules.add(newRevision(spp, user, problem, i + 1, dates.get(i)));
        }

        List<RevisionSchedule> saved = revisionScheduleRepository.saveAll(schedules);
        // Keep the owning side's collection in sync (StudyPlanProblem owns its revisions)
        if (spp.getRevisionSchedules() != null) {
            spp.getRevisionSchedules().addAll(saved);
        }
        return saved;
    }

    /**
     * Applies new intervals to an existing study-plan problem without rewriting history.
     * <ul>
     *   <li>PENDING revisions scheduled after today are deleted;</li>
     *   <li>COMPLETED / SKIPPED revisions and PENDING ones due today or earlier are kept untouched;</li>
     *   <li>the target schedule (dateAdded + new intervals) is computed and the slots beyond the
     *       kept count are created, but only those dated after today;</li>
     *   <li>all revisions of the problem are renumbered 1..N in date order.</li>
     * </ul>
     * New revisions start with {@code calendarEventId = null} and {@code notified = false}. The Google
     * Calendar events of the deleted and renumbered revisions are cleaned up / rebuilt after commit.
     *
     * @return the newly created revisions
     */
    @Transactional
    public List<RevisionSchedule> rescheduleFutureRevisions(StudyPlanProblem spp, User user, List<Integer> intervals) {
        LocalDate today = LocalDate.now(clock);
        List<RevisionSchedule> existing = new ArrayList<>(currentRevisions(spp));

        List<RevisionSchedule> toDelete = existing.stream()
                .filter(rs -> rs.getStatus() == RevisionSchedule.Status.PENDING)
                .filter(rs -> rs.getScheduledDate() != null && rs.getScheduledDate().isAfter(today))
                .toList();
        List<RevisionSchedule> kept = new ArrayList<>(existing);
        kept.removeAll(toDelete);
        // Collect before deleting: deleted ones lose their event, kept ones may be renumbered.
        Set<String> affectedEventIds = CalendarSyncCoordinator.eventIdsOf(existing);
        deleteRevisions(spp, toDelete);

        LocalDate base = spp.getDateAdded() != null ? spp.getDateAdded() : today;
        List<LocalDate> targetDates = scheduleDates(base, intervals);
        List<RevisionSchedule> created = new ArrayList<>();
        for (int slot = kept.size(); slot < targetDates.size(); slot++) {
            LocalDate date = targetDates.get(slot);
            if (!date.isAfter(today)) continue; // never create revisions in the past or today
            created.add(newRevision(spp, user, spp.getProblem(), 0, date));
        }

        List<RevisionSchedule> all = new ArrayList<>(kept);
        all.addAll(created);
        renumber(all);

        if (!created.isEmpty()) {
            List<RevisionSchedule> saved = revisionScheduleRepository.saveAll(created);
            if (spp.getRevisionSchedules() != null) {
                spp.getRevisionSchedules().addAll(saved);
            }
            created = saved;
        }
        // Kept revisions are managed entities: renumbering is flushed with the transaction.
        if (!toDelete.isEmpty() || !created.isEmpty()) {
            calendarSyncCoordinator.markEventsAffected(ownerUsername(spp, user), affectedEventIds);
        }
        return created;
    }

    /**
     * Deletes ALL revisions of the study-plan problem, moves its start date to {@code newBaseDate}
     * and regenerates the full schedule from there.
     */
    @Transactional
    public List<RevisionSchedule> regenerateAllRevisions(StudyPlanProblem spp, User user, List<Integer> intervals,
                                                         LocalDate newBaseDate) {
        List<RevisionSchedule> old = new ArrayList<>(currentRevisions(spp));
        // Their plan-day events are deleted (or rebuilt for the other problems) after commit.
        calendarSyncCoordinator.markEventsAffected(ownerUsername(spp, user), CalendarSyncCoordinator.eventIdsOf(old));
        deleteRevisions(spp, old);
        spp.setDateAdded(newBaseDate);
        return generateRevisions(spp, user, spp.getProblem(), intervals, newBaseDate);
    }

    private static String ownerUsername(StudyPlanProblem spp, User user) {
        if (user != null && user.getUsername() != null) return user.getUsername();
        if (spp.getStudyPlan() != null && spp.getStudyPlan().getUser() != null) {
            return spp.getStudyPlan().getUser().getUsername();
        }
        return null;
    }

    /** Day-0 date followed by base + each normalized interval. */
    static List<LocalDate> scheduleDates(LocalDate baseDate, List<Integer> intervals) {
        List<LocalDate> dates = new ArrayList<>();
        dates.add(baseDate);
        for (Integer interval : normalizeIntervals(intervals)) {
            dates.add(baseDate.plusDays(interval));
        }
        return dates;
    }

    private List<RevisionSchedule> currentRevisions(StudyPlanProblem spp) {
        if (spp.getRevisionSchedules() != null && !spp.getRevisionSchedules().isEmpty()) {
            return spp.getRevisionSchedules();
        }
        if (spp.getId() == null) return Collections.emptyList();
        List<RevisionSchedule> fromDb = revisionScheduleRepository.findByStudyPlanProblemId(spp.getId());
        return fromDb != null ? fromDb : Collections.emptyList();
    }

    private void deleteRevisions(StudyPlanProblem spp, List<RevisionSchedule> toDelete) {
        if (toDelete.isEmpty()) return;
        if (spp.getRevisionSchedules() != null) {
            spp.getRevisionSchedules().removeAll(toDelete);
        }
        revisionScheduleRepository.deleteAll(toDelete);
    }

    /** Assigns revisionNumber 1..N in (scheduledDate, previous revisionNumber) order. */
    private static void renumber(List<RevisionSchedule> revisions) {
        revisions.sort(Comparator
                .comparing(RevisionSchedule::getScheduledDate, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(rs -> rs.getRevisionNumber() == null || rs.getRevisionNumber() == 0
                        ? Integer.MAX_VALUE : rs.getRevisionNumber()));
        for (int i = 0; i < revisions.size(); i++) {
            revisions.get(i).setRevisionNumber(i + 1);
        }
    }

    private static RevisionSchedule newRevision(StudyPlanProblem spp, User user, Problem problem,
                                                int number, LocalDate date) {
        return RevisionSchedule.builder()
                .studyPlanProblem(spp)
                .user(user)
                .problem(problem)
                .revisionNumber(number)
                .scheduledDate(date)
                .status(RevisionSchedule.Status.PENDING)
                .calendarEventId(null)
                .notified(false)
                .build();
    }

    /**
     * Distinct, ascending, positive intervals; falls back to the defaults when nothing usable is given.
     */
    public static List<Integer> normalizeIntervals(List<Integer> intervals) {
        if (intervals == null || intervals.isEmpty()) return DEFAULT_INTERVALS;
        List<Integer> normalized = intervals.stream()
                .filter(Objects::nonNull)
                .filter(i -> i > 0)
                .distinct()
                .sorted()
                .toList();
        return normalized.isEmpty() ? DEFAULT_INTERVALS : normalized;
    }

    @Transactional(readOnly = true)
    public List<RevisionScheduleResponse> getTodaysRevisions(String username) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));
        LocalDate today = LocalDate.now(clock);

        List<RevisionSchedule> revisions = revisionScheduleRepository
                .findByUserIdAndScheduledDateAndStatus(user.getId(), today, RevisionSchedule.Status.PENDING);

        return revisions.stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public List<RevisionScheduleResponse> getAllTodaysRevisions(String username) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));
        LocalDate today = LocalDate.now(clock);

        List<RevisionSchedule> revisions = revisionScheduleRepository
                .findByUserIdAndScheduledDate(user.getId(), today);

        return revisions.stream().map(this::toResponse).toList();
    }

    private RevisionScheduleResponse toResponse(RevisionSchedule rs) {
        Problem problem = rs.getProblem();
        StudyPlanProblem spp = rs.getStudyPlanProblem();
        return RevisionScheduleResponse.builder()
                .id(rs.getId())
                .problemTitle(problem.getTitle())
                .problemUrl(problem.getUrl())
                .platform(problem.getPlatform())
                .revisionNumber(rs.getRevisionNumber())
                .scheduledDate(rs.getScheduledDate())
                .status(rs.getStatus().name())
                .studyPlanName(spp.getStudyPlan().getName())
                .build();
    }

    @Transactional(readOnly = true)
    public CalendarMonthResponse getRevisionsByMonth(String username, int month, int year) {
        if (month < 1 || month > 12) {
            throw new BadRequestException("Month must be between 1 and 12");
        }
        if (year < 1 || year > 9999) {
            throw new BadRequestException("Year must be between 1 and 9999");
        }
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));

        LocalDate startDate = LocalDate.of(year, month, 1);
        LocalDate endDate = startDate.plusMonths(1).minusDays(1);

        // Only this month's data, with associations fetched up-front (no per-row queries).
        List<StudyPlanProblem> addedThisMonth = studyPlanProblemRepository
                .findByUserIdAndDateAddedBetween(user.getId(), startDate, endDate);
        List<RevisionSchedule> monthRevisions = revisionScheduleRepository
                .findByUserIdAndScheduledDateBetweenFetched(user.getId(), startDate, endDate);

        // Revision #1 status for the new problems (single query)
        Map<Long, String> firstRevisionStatus = new HashMap<>();
        if (!addedThisMonth.isEmpty()) {
            List<Long> sppIds = addedThisMonth.stream().map(StudyPlanProblem::getId).toList();
            for (RevisionSchedule rs : revisionScheduleRepository.findFirstRevisionsByStudyPlanProblemIds(sppIds)) {
                firstRevisionStatus.putIfAbsent(rs.getStudyPlanProblem().getId(), rs.getStatus().name());
            }
        }

        // Total revisions per study-plan problem (single grouped query)
        Map<Long, Long> totalsBySpp = new HashMap<>();
        if (!monthRevisions.isEmpty()) {
            Set<Long> sppIds = new HashSet<>();
            for (RevisionSchedule rs : monthRevisions) sppIds.add(rs.getStudyPlanProblem().getId());
            for (Object[] row : revisionScheduleRepository.countByStudyPlanProblemIds(sppIds)) {
                totalsBySpp.put((Long) row[0], ((Number) row[1]).longValue());
            }
        }

        Map<String, List<CalendarMonthResponse.CalendarEvent>> eventsMap = new LinkedHashMap<>();

        // Track study plan problem IDs added as new problems per date to avoid duplicates with revision #1
        Map<String, Set<Long>> sppIdsPerDate = new HashMap<>();

        // Add study plan problems (new problems added on their dateAdded)
        for (StudyPlanProblem spp : addedThisMonth) {
            LocalDate dateAdded = spp.getDateAdded();
            if (dateAdded == null) continue;

            Problem p = spp.getProblem();
            String dateKey = dateAdded.toString();

            // Check if revision #1 is completed or skipped
            String status = firstRevisionStatus.getOrDefault(spp.getId(), "PENDING");

            CalendarMonthResponse.CalendarEvent event = CalendarMonthResponse.CalendarEvent.builder()
                    .id(p.getId())
                    .name(p.getTitle())
                    .platform(formatPlatform(p.getPlatform()))
                    .difficulty(formatDifficulty(p.getDifficulty()))
                    .time("9:00 AM")
                    .revision(0)
                    .totalRevisions(0)
                    .url(p.getUrl())
                    .status(status)
                    .type("problem")
                    .build();

            eventsMap.computeIfAbsent(dateKey, k -> new ArrayList<>()).add(event);
            sppIdsPerDate.computeIfAbsent(dateKey, k -> new HashSet<>()).add(spp.getId());
        }

        // Add revision schedules (skip revision #1 only if its own study plan problem was added on the same date)
        for (RevisionSchedule rs : monthRevisions) {
            LocalDate date = rs.getScheduledDate();
            String dateKey = date.toString();
            Long sppId = rs.getStudyPlanProblem().getId();

            // Skip revision #1 only if this specific study plan problem is already shown as a new problem on this date
            if (rs.getRevisionNumber() == 1) {
                Set<Long> sppIds = sppIdsPerDate.getOrDefault(dateKey, Collections.emptySet());
                if (sppIds.contains(sppId)) continue;
            }

            long totalForProblem = totalsBySpp.getOrDefault(sppId, 0L);

            CalendarMonthResponse.CalendarEvent event = CalendarMonthResponse.CalendarEvent.builder()
                    .id(rs.getId())
                    .name(rs.getProblem().getTitle())
                    .platform(formatPlatform(rs.getProblem().getPlatform()))
                    .difficulty(formatDifficulty(rs.getProblem().getDifficulty()))
                    .time("9:00 AM")
                    .revision(rs.getRevisionNumber())
                    .totalRevisions((int) totalForProblem)
                    .url(rs.getProblem().getUrl())
                    .status(rs.getStatus().name())
                    .type("revision")
                    .build();

            eventsMap.computeIfAbsent(dateKey, k -> new ArrayList<>()).add(event);
        }

        return CalendarMonthResponse.builder()
                .month(month)
                .year(year)
                .events(eventsMap)
                .build();
    }

    private String formatPlatform(String platform) {
        if (platform == null) return "Unknown";
        return switch (platform.toUpperCase()) {
            case "LEETCODE" -> "LeetCode";
            case "GFG" -> "GFG";
            case "CODEFORCES" -> "Codeforces";
            case "HACKERRANK" -> "HackerRank";
            case "CODECHEF" -> "CodeChef";
            default -> platform;
        };
    }

    private String formatDifficulty(Problem.Difficulty difficulty) {
        if (difficulty == null) return "Medium";
        return switch (difficulty) {
            case EASY -> "Easy";
            case MEDIUM -> "Medium";
            case HARD -> "Hard";
        };
    }

}

