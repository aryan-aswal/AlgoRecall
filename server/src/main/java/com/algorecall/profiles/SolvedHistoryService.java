package com.algorecall.profiles;

import com.algorecall.exception.BadRequestException;
import com.algorecall.mapper.ProblemMapper;
import com.algorecall.model.Problem;
import com.algorecall.model.User;
import com.algorecall.model.UserPreference;
import com.algorecall.profiles.ProfileDtos.HistoryItem;
import com.algorecall.profiles.ProfileDtos.HistoryResponse;
import com.algorecall.repository.UserPreferenceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A user's solved history on a site, matched to the problem catalog. */
@Service
@RequiredArgsConstructor
public class SolvedHistoryService {

    static final int IN_CHUNK = 500;
    static final String NOTE_RECENT_ONLY = "LeetCode only shares your " + LeetCodeProfileClient.RECENT_LIMIT
            + " most recent accepted submissions publicly. Add your LEETCODE_SESSION cookie to see your full solved history.";

    private final ProfileService profileService;
    private final UserPreferenceRepository userPreferenceRepository;
    private final LeetCodeProfileClient leetCodeClient;
    private final GfgProfileClient gfgClient;
    private final ProfileQueryRepository profileQueryRepository;
    private final ProblemMapper problemMapper;
    private final ProfileCaches caches;

    /** What a site reports as solved. {@code complete} = the whole history (not just the recent 20). */
    public record History(String platform, boolean complete, String note, List<SolvedProblem> solved) {
    }

    public record Matched(Problem problem, Instant solvedAt) {
    }

    public record CatalogMatch(List<Matched> matched, int unmatched) {
    }

    public HistoryResponse history(String username, String platformParam) {
        String platform = requirePlatform(platformParam);
        User user = profileService.loadUser(username);
        History history = fetch(user.getId(), platform);
        CatalogMatch match = matchCatalog(platform, history.solved());
        Set<Long> planned = new HashSet<>();
        for (Object[] row : profileQueryRepository.findPlannedProblemIds(user.getId())) planned.add((Long) row[0]);
        List<HistoryItem> items = new ArrayList<>();
        for (Matched m : match.matched()) {
            items.add(new HistoryItem(problemMapper.toResponse(m.problem()), m.solvedAt(),
                    planned.contains(m.problem().getId())));
        }
        return new HistoryResponse(platform, history.complete(), history.note(), items, match.unmatched());
    }

    static String requirePlatform(String platformParam) {
        String platform = ProblemKeys.parsePlatform(platformParam);
        if (platform == null) throw new BadRequestException("platform must be LEETCODE or GFG");
        return platform;
    }

    /** Fetches (or reuses, for 10 minutes) the solved history of the linked profile. */
    public History fetch(Long userId, String platform) {
        History cached = caches.getHistory(userId, platform);
        if (cached != null) return cached;
        UserPreference prefs = userPreferenceRepository.findByUserId(userId).orElse(null);
        History history = ProblemKeys.LEETCODE.equals(platform) ? fetchLeetCode(prefs) : fetchGfg(prefs);
        caches.putHistory(userId, platform, history);
        return history;
    }

    private History fetchLeetCode(UserPreference prefs) {
        String username = prefs == null ? null : ProfileService.blankToNull(prefs.getLeetcodeUsername());
        if (username == null) throw new BadRequestException("Link your LeetCode username first.");
        String session = ProfileService.blankToNull(prefs.getLeetcodeSession());
        String fallbackNote = NOTE_RECENT_ONLY;
        if (session != null) {
            try {
                return new History(ProblemKeys.LEETCODE, true, null, leetCodeClient.fetchSolvedWithSession(session));
            } catch (ProfileFetchException e) {
                fallbackNote = "Couldn't read your full LeetCode history (" + e.userMessage()
                        + ") Showing only your " + LeetCodeProfileClient.RECENT_LIMIT + " most recent accepted submissions.";
            }
        }
        LeetCodeProfileClient.LeetCodeUser user = leetCodeClient.fetchUser(username);
        if (user == null) throw new BadRequestException("No LeetCode user named “" + username + "”");
        return new History(ProblemKeys.LEETCODE, false, fallbackNote, user.recent());
    }

    private History fetchGfg(UserPreference prefs) {
        String handle = prefs == null ? null : ProfileService.blankToNull(prefs.getGfgHandle());
        if (handle == null) throw new BadRequestException("Link your GeeksforGeeks handle first.");
        return new History(ProblemKeys.GFG, true, null, gfgClient.fetchSolved(handle).problems());
    }

    /**
     * Matches solved problems to catalog problems: by slug, then (LeetCode) by question number, or
     * (GfG) by problem URL. Each catalog problem appears once, with its earliest known solve time;
     * sorted by solve time, newest first (unknown last).
     */
    public CatalogMatch matchCatalog(String platform, List<SolvedProblem> solved) {
        Map<String, SolvedProblem> bySlug = dedupe(solved);
        Map<String, Problem> found = new HashMap<>();
        for (List<String> chunk : chunks(bySlug.keySet())) {
            for (Problem p : profileQueryRepository.findProblemsBySlugs(platform, chunk)) {
                String key = ProblemKeys.normalizeSlug(p.getSlug());
                if (key != null) found.putIfAbsent(key, p);
            }
        }
        List<SolvedProblem> missing = bySlug.values().stream().filter(s -> !found.containsKey(s.slug())).toList();
        if (!missing.isEmpty()) {
            if (ProblemKeys.LEETCODE.equals(platform)) {
                Map<Integer, String> slugByNumber = new HashMap<>();
                for (SolvedProblem s : missing) if (s.frontendId() != null) slugByNumber.put(s.frontendId(), s.slug());
                for (List<Integer> chunk : chunks(slugByNumber.keySet())) {
                    for (Problem p : profileQueryRepository.findProblemsByNumbers(platform, chunk)) {
                        String slug = slugByNumber.get(p.getProblemNumber());
                        if (slug != null) found.putIfAbsent(slug, p);
                    }
                }
            } else {
                List<String> urls = new ArrayList<>();
                for (SolvedProblem s : missing) urls.addAll(gfgUrlCandidates(s.slug()));
                for (List<String> chunk : chunks(urls)) {
                    for (Problem p : profileQueryRepository.findProblemsByUrls(platform, chunk)) {
                        String slug = ProblemKeys.slugFromUrl(p.getUrl());
                        if (slug != null) found.putIfAbsent(slug, p);
                    }
                }
            }
        }

        Map<Long, Matched> byProblem = new LinkedHashMap<>();
        int unmatched = 0;
        for (SolvedProblem s : bySlug.values()) {
            Problem p = found.get(s.slug());
            if (p == null) {
                unmatched++;
                continue;
            }
            byProblem.merge(p.getId(), new Matched(p, s.solvedAt()),
                    (a, b) -> earlier(a.solvedAt(), b.solvedAt()) == a.solvedAt() ? a : b);
        }
        List<Matched> matched = new ArrayList<>(byProblem.values());
        matched.sort(Comparator.comparing(Matched::solvedAt, Comparator.nullsLast(Comparator.reverseOrder())));
        return new CatalogMatch(matched, unmatched);
    }

    /** One entry per slug, keeping the earliest known solve time. */
    static Map<String, SolvedProblem> dedupe(List<SolvedProblem> solved) {
        Map<String, SolvedProblem> bySlug = new LinkedHashMap<>();
        for (SolvedProblem s : solved) {
            if (s == null || s.slug() == null) continue;
            bySlug.merge(s.slug(), s, (a, b) -> earlier(a.solvedAt(), b.solvedAt()) == a.solvedAt() ? a : b);
        }
        return bySlug;
    }

    private static Instant earlier(Instant a, Instant b) {
        if (a == null) return b;
        if (b == null) return a;
        return b.isBefore(a) ? b : a;
    }

    static List<String> gfgUrlCandidates(String slug) {
        List<String> urls = new ArrayList<>();
        for (String host : List.of("https://www.geeksforgeeks.org/problems/", "https://practice.geeksforgeeks.org/problems/")) {
            urls.add(host + slug + "/1");
            urls.add(host + slug + "/1/");
            urls.add(host + slug);
            urls.add(host + slug + "/");
        }
        return urls;
    }

    static <T> List<List<T>> chunks(Collection<T> values) {
        List<T> list = new ArrayList<>(values);
        List<List<T>> out = new ArrayList<>();
        for (int i = 0; i < list.size(); i += IN_CHUNK) out.add(list.subList(i, Math.min(list.size(), i + IN_CHUNK)));
        return out;
    }

    /** Index of matched problems by id. */
    static Map<Long, Matched> byId(CatalogMatch match) {
        Map<Long, Matched> map = new HashMap<>();
        for (Matched m : match.matched()) map.put(m.problem().getId(), m);
        return map;
    }
}
