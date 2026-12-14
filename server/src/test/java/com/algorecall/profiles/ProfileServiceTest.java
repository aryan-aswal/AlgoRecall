package com.algorecall.profiles;

import com.algorecall.exception.BadRequestException;
import com.algorecall.mapper.ProblemMapper;
import com.algorecall.model.Problem;
import com.algorecall.model.User;
import com.algorecall.model.UserPreference;
import com.algorecall.profiles.ProfileDtos.*;
import com.algorecall.repository.UserPreferenceRepository;
import com.algorecall.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ProfileServiceTest {

    private UserRepository users;
    private UserPreferenceRepository prefsRepo;
    private LeetCodeProfileClient leetCode;
    private GfgProfileClient gfg;
    private ProfileCaches caches;
    private ProfileService service;
    private final User alice = User.builder().id(1L).username("alice").build();
    private UserPreference prefs;

    @BeforeEach
    void setUp() {
        users = mock(UserRepository.class);
        prefsRepo = mock(UserPreferenceRepository.class);
        leetCode = mock(LeetCodeProfileClient.class);
        gfg = mock(GfgProfileClient.class);
        caches = new ProfileCaches(Clock.fixed(Instant.parse("2026-12-14T00:00:00Z"), ZoneOffset.UTC));
        service = new ProfileService(users, prefsRepo, leetCode, gfg, caches);
        prefs = UserPreference.builder().user(alice).build();
        when(users.findByUsername("alice")).thenReturn(Optional.of(alice));
        when(prefsRepo.findByUserId(1L)).thenReturn(Optional.of(prefs));
        when(prefsRepo.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    private static LeetCodeProfileClient.LeetCodeUser lcUser(String name) {
        return new LeetCodeProfileClient.LeetCodeUser(name, 5, null, "a.png",
                Map.of("ALL", 1, "EASY", 1, "MEDIUM", 0, "HARD", 0), 2, 3, List.of());
    }

    @Test
    void get_withoutPreferences_returnsEmptyShape() {
        when(prefsRepo.findByUserId(1L)).thenReturn(Optional.empty());
        ProfilesResponse r = service.get("alice");
        assertThat(r.leetcode().username()).isNull();
        assertThat(r.leetcode().sessionSet()).isFalse();
        assertThat(r.gfg().handle()).isNull();
        assertThat(r.lastSyncAt()).isNull();
    }

    @Test
    void update_unknownLeetCodeUser_isBadRequest() {
        when(leetCode.fetchUser("ghost")).thenReturn(null);
        assertThatThrownBy(() -> service.update("alice", new UpdateProfilesRequest("ghost", null, null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("No LeetCode user named “ghost”");
        verify(prefsRepo, never()).save(any());
    }

    @Test
    void update_unknownGfgHandle_isBadRequest() {
        when(gfg.fetchProfile("ghost")).thenReturn(null);
        assertThatThrownBy(() -> service.update("alice", new UpdateProfilesRequest(null, "ghost", null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("No GeeksforGeeks user “ghost”");
    }

    @Test
    void update_linksProfiles_acceptsUrls_andResetsGfgBaseline() {
        when(leetCode.fetchUser("Lee215")).thenReturn(lcUser("lee215"));
        when(gfg.fetchProfile("geek")).thenReturn(new GfgProfileClient.GfgProfile("geek", null, null, 1, 1, 0));
        prefs.setGfgHandle("old");
        prefs.setGfgKnownSolvedSlugs("a\nb");

        ProfilesResponse r = service.update("alice", new UpdateProfilesRequest(
                "https://leetcode.com/u/Lee215/", "@geek", null));

        assertThat(r.leetcode().username()).isEqualTo("lee215"); // canonical spelling from LeetCode
        assertThat(r.gfg().handle()).isEqualTo("geek");
        assertThat(prefs.getGfgKnownSolvedSlugs()).isNull();
    }

    @Test
    void update_session_isWriteOnly_andMustMatchUsername() {
        prefs.setLeetcodeUsername("lee215");
        when(leetCode.signedInUsername("tok")).thenReturn("lee215");
        ProfilesResponse r = service.update("alice", new UpdateProfilesRequest(null, null, "LEETCODE_SESSION=tok;"));
        assertThat(prefs.getLeetcodeSession()).isEqualTo("tok");
        assertThat(r.leetcode().sessionSet()).isTrue();
        assertThat(r.toString()).doesNotContain("tok");

        when(leetCode.signedInUsername("other")).thenReturn("someone");
        assertThatThrownBy(() -> service.update("alice", new UpdateProfilesRequest(null, null, "other")))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("signed in as “someone”");

        when(leetCode.signedInUsername("bad")).thenReturn(null);
        assertThatThrownBy(() -> service.update("alice", new UpdateProfilesRequest(null, null, "bad")))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("didn't accept the sign-in");
    }

    @Test
    void update_emptyStringsClear() {
        prefs.setLeetcodeUsername("lee215");
        prefs.setLeetcodeSession("tok");
        prefs.setGfgHandle("geek");
        ProfilesResponse r = service.update("alice", new UpdateProfilesRequest("", "", null));
        assertThat(r.leetcode().username()).isNull();
        assertThat(r.leetcode().sessionSet()).isFalse();
        assertThat(r.gfg().handle()).isNull();
        verifyNoInteractions(leetCode, gfg);
    }

    @Test
    void update_invalidHandle_isBadRequest() {
        assertThatThrownBy(() -> service.update("alice", new UpdateProfilesRequest("a b", null, null)))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("not a valid LeetCode username");
    }

    @Test
    void stats_combinesSites_andCachesSuccess() {
        prefs.setLeetcodeUsername("lee215");
        prefs.setGfgHandle("geek");
        when(leetCode.fetchUser("lee215")).thenReturn(lcUser("lee215"));
        when(gfg.fetchProfile("geek")).thenReturn(new GfgProfileClient.GfgProfile("geek", "G", "g.png", 70, 46, 4));
        when(gfg.fetchSolved("geek")).thenReturn(new GfgProfileClient.GfgSolved(List.of(),
                Map.of("ALL", 46, "EASY", 45, "MEDIUM", 1, "HARD", 0)));

        StatsResponse r = service.stats("alice");
        assertThat(r.errors()).isEmpty();
        assertThat(r.leetcode().ranking()).isEqualTo(5);
        assertThat(r.gfg().score()).isEqualTo(70);
        assertThat(r.gfg().solved()).containsEntry("ALL", 46).containsEntry("EASY", 45);
        assertThat(r.gfg().longestStreak()).isEqualTo(4);

        service.stats("alice");
        verify(leetCode, times(1)).fetchUser("lee215"); // cached
    }

    @Test
    void stats_reportsErrorsPerSite_andDoesNotCache() {
        prefs.setLeetcodeUsername("lee215");
        when(leetCode.fetchUser("lee215")).thenThrow(new ProfileFetchException("LeetCode refused the request (HTTP 403)."));
        StatsResponse r = service.stats("alice");
        assertThat(r.leetcode()).isNull();
        assertThat(r.gfg()).isNull();
        assertThat(r.errors()).containsEntry("leetcode", "LeetCode refused the request (HTTP 403).");
        service.stats("alice");
        verify(leetCode, times(2)).fetchUser("lee215");
    }

    // ─── history matching ───

    @Test
    void history_matchesCatalogBySlugNumberAndUrl() {
        ProfileQueryRepository queries = mock(ProfileQueryRepository.class);
        SolvedHistoryService history = new SolvedHistoryService(service, prefsRepo, leetCode, gfg, queries,
                new ProblemMapper(), caches);
        Problem twoSum = Problem.builder().id(1L).title("Two Sum").platform("LEETCODE").slug("two-sum").problemNumber(1).build();
        Problem renamed = Problem.builder().id(20L).title("Valid Parentheses").platform("LEETCODE").slug("old-slug").problemNumber(20).build();
        when(queries.findProblemsBySlugs(eq("LEETCODE"), anyCollection())).thenReturn(List.of(twoSum));
        when(queries.findProblemsByNumbers(eq("LEETCODE"), anyCollection())).thenReturn(List.of(renamed));
        when(queries.findPlannedProblemIds(1L)).thenReturn(List.<Object[]>of(new Object[]{20L, "Plan"}));
        prefs.setLeetcodeUsername("lee215");
        prefs.setLeetcodeSession("tok");
        when(leetCode.fetchSolvedWithSession("tok")).thenReturn(List.of(
                new SolvedProblem("two-sum", "Two Sum", 1, Instant.parse("2024-01-01T00:00:00Z"), null),
                new SolvedProblem("two-sum", "Two Sum", 1, Instant.parse("2023-01-01T00:00:00Z"), null),
                new SolvedProblem("valid-parentheses", "Valid Parentheses", 20, Instant.parse("2025-01-01T00:00:00Z"), null),
                new SolvedProblem("not-in-catalog", "X", 3000, null, null)));

        HistoryResponse r = history.history("alice", "LEETCODE");

        assertThat(r.complete()).isTrue();
        assertThat(r.note()).isNull();
        assertThat(r.unmatched()).isEqualTo(1);
        assertThat(r.problems()).extracting(i -> i.problem().getId()).containsExactly(20L, 1L); // newest first
        assertThat(r.problems().get(0).inPlan()).isTrue();
        assertThat(r.problems().get(1).inPlan()).isFalse();
        assertThat(r.problems().get(1).solvedAt()).isEqualTo(Instant.parse("2023-01-01T00:00:00Z")); // earliest
    }

    @Test
    void history_leetCodeWithoutSession_isIncomplete_andGfgMatchesByUrl() {
        ProfileQueryRepository queries = mock(ProfileQueryRepository.class);
        SolvedHistoryService history = new SolvedHistoryService(service, prefsRepo, leetCode, gfg, queries,
                new ProblemMapper(), caches);
        prefs.setLeetcodeUsername("lee215");
        when(leetCode.fetchUser("lee215")).thenReturn(lcUser("lee215"));
        HistoryResponse r = history.history("alice", "leetcode");
        assertThat(r.complete()).isFalse();
        assertThat(r.note()).contains("20 most recent");

        prefs.setGfgHandle("geek");
        Problem kadane = Problem.builder().id(9L).title("Kadane").platform("GFG")
                .url("https://www.geeksforgeeks.org/problems/kadanes-algorithm-1587115620/1").build();
        when(queries.findProblemsBySlugs(eq("GFG"), anyCollection())).thenReturn(List.of());
        when(queries.findProblemsByUrls(eq("GFG"), anyCollection())).thenReturn(List.of(kadane));
        when(gfg.fetchSolved("geek")).thenReturn(new GfgProfileClient.GfgSolved(List.of(
                new SolvedProblem("kadanes-algorithm-1587115620", "Kadane's Algorithm", null, null, "Medium")), Map.of()));
        HistoryResponse g = history.history("alice", "GFG");
        assertThat(g.complete()).isTrue();
        assertThat(g.problems()).extracting(i -> i.problem().getId()).containsExactly(9L);
        assertThat(g.unmatched()).isZero();
    }
}
