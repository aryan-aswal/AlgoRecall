package com.algorecall.profiles;

import com.algorecall.model.RevisionSchedule;
import com.algorecall.model.User;
import com.algorecall.model.UserPreference;
import com.algorecall.profiles.ProfileDtos.CompletedRevision;
import com.algorecall.profiles.ProfileDtos.SyncResponse;
import com.algorecall.repository.UserPreferenceRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Auto-completes due revisions from what the linked profiles report as solved (see {@link RevisionMatcher}).
 * <ul>
 *   <li>LeetCode: the 20 most recent accepted submissions (public); timestamps decide.</li>
 *   <li>GfG: the full solved list. Entries with {@code user_subtime} are matched by date like LeetCode;
 *       entries without a time only count when the slug is new since the previous sync (a persisted
 *       per-user baseline), so old solves never complete new revisions. The first sync only records
 *       the baseline.</li>
 * </ul>
 * Remote calls run outside the DB transaction. Completion mirrors {@code RevisionController}: only
 * PENDING → COMPLETED, never revisions scheduled in the future, completedAt in the app zone. (Completing
 * a revision by hand does not touch Google Calendar either, so neither does this.)
 */
@Service
@Slf4j
public class ProfileSyncService {

    private final ProfileService profileService;
    private final UserPreferenceRepository userPreferenceRepository;
    private final ProfileQueryRepository profileQueryRepository;
    private final LeetCodeProfileClient leetCodeClient;
    private final GfgProfileClient gfgClient;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;
    private final Map<Long, Object> userLocks = new ConcurrentHashMap<>();

    public ProfileSyncService(ProfileService profileService, UserPreferenceRepository userPreferenceRepository,
                              ProfileQueryRepository profileQueryRepository, LeetCodeProfileClient leetCodeClient,
                              GfgProfileClient gfgClient, TransactionTemplate transactionTemplate, Clock clock) {
        this.profileService = profileService;
        this.userPreferenceRepository = userPreferenceRepository;
        this.profileQueryRepository = profileQueryRepository;
        this.leetCodeClient = leetCodeClient;
        this.gfgClient = gfgClient;
        this.transactionTemplate = transactionTemplate;
        this.clock = clock;
    }

    public SyncResponse sync(String username) {
        User user = profileService.loadUser(username);
        return syncUser(user.getId());
    }

    /** Syncs every user with a linked profile; failures are logged, never thrown. */
    public void syncAllLinkedUsers() {
        List<Long> userIds;
        try {
            userIds = profileQueryRepository.findUserIdsWithLinkedProfiles();
        } catch (Exception e) {
            log.warn("Profile sync: could not list users: {}", e.getMessage());
            return;
        }
        for (Long userId : userIds) {
            try {
                SyncResponse r = syncUser(userId);
                if (!r.completed().isEmpty() || !r.errors().isEmpty()) {
                    log.info("Profile sync for user {}: {} revision(s) completed, errors: {}",
                            userId, r.completed().size(), r.errors().keySet());
                }
            } catch (Exception e) {
                log.warn("Profile sync failed for user {}: {}", userId, e.getMessage());
            }
        }
    }

    public SyncResponse syncUser(Long userId) {
        synchronized (userLocks.computeIfAbsent(userId, k -> new Object())) {
            return doSync(userId);
        }
    }

    private SyncResponse doSync(Long userId) {
        UserPreference prefs = userPreferenceRepository.findByUserId(userId).orElse(null);
        String lcName = prefs == null ? null : ProfileService.blankToNull(prefs.getLeetcodeUsername());
        String gfgHandle = prefs == null ? null : ProfileService.blankToNull(prefs.getGfgHandle());
        Set<String> baseline = prefs == null ? null : parseBaseline(prefs.getGfgKnownSolvedSlugs());
        ZoneId zone = clock.getZone();
        Instant checkedAt = clock.instant();
        Map<String, String> errors = new LinkedHashMap<>();

        // ── remote reads (no transaction open) ──
        List<SolvedProblem> lcSolved = null;
        if (lcName != null) {
            try {
                LeetCodeProfileClient.LeetCodeUser u = leetCodeClient.fetchUser(lcName);
                if (u == null) errors.put("leetcode", "No LeetCode user named “" + lcName + "”");
                else lcSolved = u.recent();
            } catch (Exception e) {
                errors.put("leetcode", ProfileService.errorMessage(e, LeetCodeProfileClient.SITE));
            }
        }
        List<SolvedProblem> gfgSolved = null;
        if (gfgHandle != null) {
            try {
                gfgSolved = gfgClient.fetchSolved(gfgHandle).problems();
            } catch (Exception e) {
                errors.put("gfg", ProfileService.errorMessage(e, GfgProfileClient.SITE));
            }
        }
        final List<SolvedProblem> lc = lcSolved;
        final List<SolvedProblem> gfg = gfgSolved;

        // ── DB writes ──
        List<CompletedRevision> completed = transactionTemplate.execute(status -> {
            LocalDate today = LocalDate.now(clock);
            List<RevisionMatcher.Completion> completions = new ArrayList<>();
            if (lc != null || gfg != null) {
                List<RevisionSchedule> due = profileQueryRepository.findDueByStatus(userId,
                        RevisionSchedule.Status.PENDING, today);
                Map<Long, LocalDate> lastCompleted = lastCompletedBySpp(due);
                if (lc != null) {
                    completions.addAll(RevisionMatcher.match(due, ProblemKeys.LEETCODE, solveDates(lc, zone),
                            Set.of(), lastCompleted, today));
                }
                if (gfg != null) {
                    completions.addAll(RevisionMatcher.match(due, ProblemKeys.GFG, solveDates(gfg, zone),
                            undatedNewSolves(gfg, baseline), lastCompleted, today));
                }
            }
            List<CompletedRevision> done = new ArrayList<>();
            for (RevisionMatcher.Completion c : completions) {
                RevisionSchedule rs = c.revision();
                if (rs.getStatus() != RevisionSchedule.Status.PENDING || rs.getScheduledDate().isAfter(today)) continue;
                rs.setStatus(RevisionSchedule.Status.COMPLETED);
                rs.setCompletedAt(c.completedAt());
                rs.setCompletedVia(ProblemKeys.platformOf(rs.getProblem()));
                done.add(new CompletedRevision(rs.getId(), rs.getProblem().getTitle(),
                        ProblemKeys.platformOf(rs.getProblem()), rs.getRevisionNumber()));
            }
            if (gfg != null) {
                profileQueryRepository.updateGfgBaseline(userId, gfgHandle, formatBaseline(gfg));
            }
            profileQueryRepository.updateSyncState(userId, LocalDateTime.now(clock), summarize(errors));
            return done;
        });
        return new SyncResponse(completed == null ? List.of() : completed, checkedAt, errors);
    }

    private Map<Long, LocalDate> lastCompletedBySpp(List<RevisionSchedule> due) {
        Set<Long> sppIds = new LinkedHashSet<>();
        for (RevisionSchedule rs : due) {
            if (rs.getStudyPlanProblem() != null && rs.getStudyPlanProblem().getId() != null) {
                sppIds.add(rs.getStudyPlanProblem().getId());
            }
        }
        Map<Long, LocalDate> map = new HashMap<>();
        if (sppIds.isEmpty()) return map;
        for (List<Long> chunk : SolvedHistoryService.chunks(sppIds)) {
            for (Object[] row : profileQueryRepository.findLastCompletedAt(chunk, RevisionSchedule.Status.COMPLETED)) {
                if (row[0] != null && row[1] != null) map.put((Long) row[0], (LocalDate) row[1]);
            }
        }
        return map;
    }

    /** slug → solve dates in the app zone (entries with a known time only). */
    static Map<String, List<LocalDate>> solveDates(List<SolvedProblem> solved, ZoneId zone) {
        Map<String, List<LocalDate>> map = new HashMap<>();
        for (SolvedProblem s : solved) {
            if (s.slug() == null || s.solvedAt() == null) continue;
            map.computeIfAbsent(s.slug(), k -> new ArrayList<>()).add(s.solvedAt().atZone(zone).toLocalDate());
        }
        return map;
    }

    /** Slugs without a solve time that were not in the previous sync's list (none on the first sync). */
    static Set<String> undatedNewSolves(List<SolvedProblem> solved, Set<String> baseline) {
        if (baseline == null) return Set.of();
        Set<String> fresh = new LinkedHashSet<>();
        for (SolvedProblem s : solved) {
            if (s.slug() != null && s.solvedAt() == null && !baseline.contains(s.slug())) fresh.add(s.slug());
        }
        return fresh;
    }

    static Set<String> parseBaseline(String stored) {
        if (stored == null) return null;
        Set<String> set = new LinkedHashSet<>();
        Arrays.stream(stored.split("\n")).map(String::trim).filter(s -> !s.isEmpty()).forEach(set::add);
        return set;
    }

    static String formatBaseline(List<SolvedProblem> solved) {
        Set<String> slugs = new TreeSet<>();
        for (SolvedProblem s : solved) if (s.slug() != null) slugs.add(s.slug());
        return String.join("\n", slugs);
    }

    static String summarize(Map<String, String> errors) {
        if (errors.isEmpty()) return null;
        List<String> parts = new ArrayList<>();
        errors.forEach((k, v) -> parts.add(("leetcode".equals(k) ? "LeetCode" : "GeeksforGeeks") + ": " + v));
        String s = String.join(" | ", parts);
        return s.length() > 500 ? s.substring(0, 497) + "..." : s;
    }
}
