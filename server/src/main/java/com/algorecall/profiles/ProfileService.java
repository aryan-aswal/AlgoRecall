package com.algorecall.profiles;

import com.algorecall.exception.BadRequestException;
import com.algorecall.model.User;
import com.algorecall.model.UserPreference;
import com.algorecall.profiles.ProfileDtos.*;
import com.algorecall.repository.UserPreferenceRepository;
import com.algorecall.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Linking LeetCode / GeeksforGeeks profiles and reading their public stats. */
@Service
@RequiredArgsConstructor
@Slf4j
public class ProfileService {

    static final int MAX_RECENT = 10;
    private static final Pattern HANDLE = Pattern.compile("[A-Za-z0-9_.\\-]{1,50}");
    private static final Pattern LEETCODE_URL = Pattern.compile("leetcode\\.(?:com|cn)/(?:u/)?([^/?#\\s]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern GFG_URL = Pattern.compile("geeksforgeeks\\.org/(?:user|profile)/([^/?#\\s]+)", Pattern.CASE_INSENSITIVE);

    private final UserRepository userRepository;
    private final UserPreferenceRepository userPreferenceRepository;
    private final LeetCodeProfileClient leetCodeClient;
    private final GfgProfileClient gfgClient;
    private final ProfileCaches caches;

    // ─────────────────────────────── links ───────────────────────────────

    public ProfilesResponse get(String username) {
        User user = loadUser(username);
        return toResponse(userPreferenceRepository.findByUserId(user.getId()).orElse(null));
    }

    /**
     * Applies the non-null fields ("" clears). New usernames / handles are checked against the site
     * first; a session cookie must be accepted by LeetCode (and belong to the linked username).
     */
    public ProfilesResponse update(String username, UpdateProfilesRequest request) {
        if (request == null) throw new BadRequestException("Request body is required");
        User user = loadUser(username);
        UserPreference prefs = userPreferenceRepository.findByUserId(user.getId())
                .orElseGet(() -> UserPreference.builder().user(user).build());

        if (request.leetcodeUsername() != null) {
            if (request.leetcodeUsername().isBlank()) {
                prefs.setLeetcodeUsername(null);
                prefs.setLeetcodeSession(null); // a session without a username is meaningless
            } else {
                String name = normalizeHandle(request.leetcodeUsername(), LEETCODE_URL, "LeetCode username");
                if (!name.equalsIgnoreCase(nullToEmpty(prefs.getLeetcodeUsername()))) {
                    LeetCodeProfileClient.LeetCodeUser lc = leetCodeClient.fetchUser(name);
                    if (lc == null) throw new BadRequestException("No LeetCode user named “" + name + "”");
                    String canonical = lc.username() != null ? lc.username() : name;
                    if (prefs.getLeetcodeSession() != null && request.leetcodeSession() == null) {
                        prefs.setLeetcodeSession(null); // the stored session belonged to the old username
                    }
                    prefs.setLeetcodeUsername(canonical);
                }
            }
        }

        if (request.gfgHandle() != null) {
            if (request.gfgHandle().isBlank()) {
                prefs.setGfgHandle(null);
                prefs.setGfgKnownSolvedSlugs(null);
            } else {
                String handle = normalizeHandle(request.gfgHandle(), GFG_URL, "GeeksforGeeks handle");
                if (!handle.equalsIgnoreCase(nullToEmpty(prefs.getGfgHandle()))) {
                    if (gfgClient.fetchProfile(handle) == null) {
                        throw new BadRequestException("No GeeksforGeeks user “" + handle + "”");
                    }
                    prefs.setGfgHandle(handle);
                    prefs.setGfgKnownSolvedSlugs(null); // new handle: next sync records a fresh baseline
                }
            }
        }

        if (request.leetcodeSession() != null) {
            if (request.leetcodeSession().isBlank()) {
                prefs.setLeetcodeSession(null);
            } else {
                String session = normalizeSession(request.leetcodeSession());
                String signedInAs = leetCodeClient.signedInUsername(session);
                if (signedInAs == null) {
                    throw new BadRequestException("LeetCode didn't accept the sign-in (it may have expired). "
                            + "Use “Sign In to LeetCode…” again.");
                }
                if (prefs.getLeetcodeUsername() == null) {
                    prefs.setLeetcodeUsername(signedInAs);
                } else if (!signedInAs.equalsIgnoreCase(prefs.getLeetcodeUsername())) {
                    throw new BadRequestException("That LEETCODE_SESSION cookie is signed in as “" + signedInAs
                            + "”, not “" + prefs.getLeetcodeUsername() + "”.");
                }
                prefs.setLeetcodeSession(session);
            }
        }

        UserPreference saved = userPreferenceRepository.save(prefs);
        caches.invalidate(user.getId());
        return toResponse(saved);
    }

    static ProfilesResponse toResponse(UserPreference prefs) {
        if (prefs == null) {
            return new ProfilesResponse(new LeetCodeLink(null, false), new GfgLink(null), null, null);
        }
        return new ProfilesResponse(
                new LeetCodeLink(prefs.getLeetcodeUsername(),
                        prefs.getLeetcodeSession() != null && !prefs.getLeetcodeSession().isBlank()),
                new GfgLink(prefs.getGfgHandle()),
                prefs.getProfilesLastSyncAt(),
                prefs.getProfilesLastSyncError());
    }

    /** Accepts a bare handle, "@handle" or a profile URL. */
    static String normalizeHandle(String raw, Pattern urlPattern, String label) {
        String s = raw.trim();
        Matcher m = urlPattern.matcher(s);
        if (m.find()) s = m.group(1);
        if (s.startsWith("@")) s = s.substring(1);
        if (!HANDLE.matcher(s).matches()) {
            throw new BadRequestException("“" + raw.trim() + "” is not a valid " + label);
        }
        return s;
    }

    /** Accepts the bare cookie value or "LEETCODE_SESSION=value;". */
    /**
     * Accepts a bare LEETCODE_SESSION value, "LEETCODE_SESSION=…", or a whole Cookie header copied from the
     * browser, and returns either the bare session value or "LEETCODE_SESSION=…; csrftoken=…" when a CSRF token
     * is present (LeetCode's signed-in API needs both).
     */
    static String normalizeSession(String raw) {
        String s = raw.trim();
        if (s.regionMatches(true, 0, "cookie:", 0, 7)) s = s.substring(7).trim();
        String session = null;
        String csrf = null;
        if (s.contains("=")) {
            for (String part : s.split(";")) {
                int eq = part.indexOf('=');
                if (eq <= 0) continue;
                String name = part.substring(0, eq).trim();
                String value = part.substring(eq + 1).trim();
                if (name.equalsIgnoreCase("LEETCODE_SESSION")) session = value;
                else if (name.equalsIgnoreCase("csrftoken")) csrf = value;
            }
        } else {
            session = s;
        }
        if (session != null) {
            while (session.endsWith(";")) session = session.substring(0, session.length() - 1).trim();
        }
        if (session == null || session.isEmpty() || session.length() > 1800 || !session.matches("[\\x21-\\x7E]+")) {
            throw new BadRequestException("That does not look like a LEETCODE_SESSION cookie value.");
        }
        if (csrf != null && (csrf.isEmpty() || csrf.length() > 200 || !csrf.matches("[A-Za-z0-9]+"))) csrf = null;
        return csrf == null ? session : "LEETCODE_SESSION=" + session + "; csrftoken=" + csrf;
    }

    // ─────────────────────────────── stats ───────────────────────────────

    public StatsResponse stats(String username) {
        User user = loadUser(username);
        StatsResponse cached = caches.getStats(user.getId());
        if (cached != null) return cached;

        UserPreference prefs = userPreferenceRepository.findByUserId(user.getId()).orElse(null);
        String lcName = prefs == null ? null : blankToNull(prefs.getLeetcodeUsername());
        String gfgHandle = prefs == null ? null : blankToNull(prefs.getGfgHandle());

        CompletableFuture<LeetCodeProfileClient.LeetCodeUser> lcFuture = lcName == null ? null
                : CompletableFuture.supplyAsync(() -> leetCodeClient.fetchUser(lcName));
        CompletableFuture<GfgProfileClient.GfgProfile> gfgProfileFuture = gfgHandle == null ? null
                : CompletableFuture.supplyAsync(() -> gfgClient.fetchProfile(gfgHandle));
        CompletableFuture<GfgProfileClient.GfgSolved> gfgSolvedFuture = gfgHandle == null ? null
                : CompletableFuture.supplyAsync(() -> gfgClient.fetchSolved(gfgHandle));

        Map<String, String> errors = new LinkedHashMap<>();
        LeetCodeStats lcStats = null;
        if (lcFuture != null) {
            try {
                LeetCodeProfileClient.LeetCodeUser u = lcFuture.join();
                if (u == null) errors.put("leetcode", "No LeetCode user named “" + lcName + "”");
                else lcStats = toStats(u);
            } catch (CompletionException e) {
                errors.put("leetcode", errorMessage(e, LeetCodeProfileClient.SITE));
            }
        }
        GfgStats gfgStats = null;
        if (gfgHandle != null) {
            try {
                GfgProfileClient.GfgProfile profile = gfgProfileFuture.join();
                GfgProfileClient.GfgSolved solved = gfgSolvedFuture.join();
                if (profile == null) errors.put("gfg", "No GeeksforGeeks user “" + gfgHandle + "”");
                else gfgStats = toStats(profile, solved);
            } catch (CompletionException e) {
                errors.put("gfg", errorMessage(e, GfgProfileClient.SITE));
            }
        }
        StatsResponse response = new StatsResponse(lcStats, gfgStats, errors);
        if (errors.isEmpty()) caches.putStats(user.getId(), response);
        return response;
    }

    static LeetCodeStats toStats(LeetCodeProfileClient.LeetCodeUser u) {
        List<RecentSolve> recent = new ArrayList<>();
        for (SolvedProblem p : u.recent()) {
            if (recent.size() >= MAX_RECENT) break;
            recent.add(new RecentSolve(p.title(), p.slug(), p.solvedAt()));
        }
        return new LeetCodeStats(u.username(), u.ranking(), u.avatarUrl(), u.solved(), u.streak(),
                u.totalActiveDays(), recent);
    }

    static GfgStats toStats(GfgProfileClient.GfgProfile profile, GfgProfileClient.GfgSolved solved) {
        Map<String, Integer> counts = new LinkedHashMap<>(solved.counts());
        if (profile.totalSolved() != null) counts.put("ALL", Math.max(profile.totalSolved(), counts.get("ALL")));
        return new GfgStats(profile.handle(), profile.name(), profile.avatarUrl(), profile.score(), counts,
                profile.longestStreak());
    }

    static String errorMessage(Throwable e, String site) {
        Throwable cause = e instanceof CompletionException && e.getCause() != null ? e.getCause() : e;
        if (cause instanceof ProfileFetchException pfe) return pfe.userMessage();
        log.warn("Reading {} failed: {}", site, cause.getClass().getSimpleName());
        return "Could not read " + site + ".";
    }

    // ─────────────────────────────── helpers ───────────────────────────────

    User loadUser(String username) {
        return userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));
    }

    static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
