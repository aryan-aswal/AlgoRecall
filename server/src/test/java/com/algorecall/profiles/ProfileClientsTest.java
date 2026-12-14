package com.algorecall.profiles;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Parsers against captured payloads, with RestTemplate mocked (no network). */
class ProfileClientsTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private RestTemplate restTemplate;
    private LeetCodeProfileClient leetCode;
    private GfgProfileClient gfg;

    @BeforeEach
    void setUp() {
        restTemplate = mock(RestTemplate.class);
        leetCode = new LeetCodeProfileClient(restTemplate, objectMapper);
        leetCode.pageDelayMs = 0;
        gfg = new GfgProfileClient(restTemplate, objectMapper);
    }

    @SuppressWarnings("unchecked")
    private void respond(HttpMethod method, String body) {
        when(restTemplate.exchange(any(URI.class), eq(method), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok(body));
    }

    @SuppressWarnings("unchecked")
    private void fail(HttpMethod method, Exception e) {
        when(restTemplate.exchange(any(URI.class), eq(method), any(HttpEntity.class), eq(String.class))).thenThrow(e);
    }

    // ─── LeetCode ───

    @Test
    void leetCode_parsesProfileAndRecentSubmissions() {
        respond(HttpMethod.POST, Fixtures.load("leetcode_user.json"));

        LeetCodeProfileClient.LeetCodeUser u = leetCode.fetchUser("lee215");

        assertThat(u.username()).isEqualTo("lee215");
        assertThat(u.ranking()).isEqualTo(95804);
        assertThat(u.avatarUrl()).startsWith("https://assets.leetcode.com/");
        assertThat(u.solved()).containsEntry("ALL", 719).containsEntry("EASY", 129)
                .containsEntry("MEDIUM", 432).containsEntry("HARD", 158);
        assertThat(u.streak()).isEqualTo(3);
        assertThat(u.totalActiveDays()).isEqualTo(52);
        assertThat(u.recent()).hasSize(4);
        assertThat(u.recent().get(0).slug()).isEqualTo("smallest-balanced-split-queries");
        assertThat(u.recent().get(0).solvedAt()).isEqualTo(Instant.ofEpochSecond(1797134978L));
    }

    @SuppressWarnings("unchecked")
    @Test
    void leetCode_sendsHonestUserAgent_andNoCookieWithoutSession() {
        respond(HttpMethod.POST, Fixtures.load("leetcode_user.json"));
        leetCode.fetchUser("lee215");
        ArgumentCaptor<HttpEntity<String>> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).exchange(eq(LeetCodeProfileClient.GRAPHQL_URI), eq(HttpMethod.POST), captor.capture(), eq(String.class));
        assertThat(captor.getValue().getHeaders().getFirst(HttpHeaders.USER_AGENT)).isEqualTo("AlgoRecall/1.0");
        assertThat(captor.getValue().getHeaders().containsKey(HttpHeaders.COOKIE)).isFalse();
        assertThat(captor.getValue().getBody()).contains("\"u\":\"lee215\"");
    }

    @Test
    void leetCode_unknownUser_returnsNull() {
        respond(HttpMethod.POST, Fixtures.load("leetcode_unknown_user.json"));
        assertThat(leetCode.fetchUser("no_such_user_zz9q81")).isNull();
    }

    @Test
    void leetCode_rateLimited_reportsClearError() {
        fail(HttpMethod.POST, HttpClientErrorException.create(HttpStatus.TOO_MANY_REQUESTS, "Too Many Requests",
                HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8));
        assertThatThrownBy(() -> leetCode.fetchUser("x"))
                .isInstanceOf(ProfileFetchException.class)
                .hasMessageContaining("rate-limiting");
    }

    @Test
    void leetCode_forbidden_reportsClearError() {
        fail(HttpMethod.POST, HttpClientErrorException.create(HttpStatus.FORBIDDEN, "Forbidden",
                HttpHeaders.EMPTY, new byte[0], StandardCharsets.UTF_8));
        assertThatThrownBy(() -> leetCode.fetchUser("x"))
                .isInstanceOf(ProfileFetchException.class)
                .hasMessageContaining("HTTP 403");
    }

    @Test
    void leetCode_networkError_reportsClearError() {
        fail(HttpMethod.POST, new ResourceAccessException("timeout"));
        assertThatThrownBy(() -> leetCode.fetchUser("x"))
                .isInstanceOf(ProfileFetchException.class)
                .hasMessageContaining("could not be reached");
    }

    @SuppressWarnings("unchecked")
    @Test
    void leetCode_sessionHistory_parsesPage_andSendsCookie() {
        respond(HttpMethod.POST, Fixtures.load("leetcode_progress_page.json"));

        List<SolvedProblem> solved = leetCode.fetchSolvedWithSession("abc123");

        assertThat(solved).extracting(SolvedProblem::slug).containsExactly("two-sum", "valid-parentheses", "not-in-catalog");
        assertThat(solved.get(0).frontendId()).isEqualTo(1);
        assertThat(solved.get(0).solvedAt()).isEqualTo(Instant.parse("2024-03-05T10:15:30Z"));
        assertThat(solved.get(1).solvedAt()).isEqualTo(Instant.ofEpochSecond(1709635200L));
        assertThat(solved.get(2).solvedAt()).isNull();
        ArgumentCaptor<HttpEntity<String>> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).exchange(any(URI.class), eq(HttpMethod.POST), captor.capture(), eq(String.class));
        assertThat(captor.getValue().getHeaders().getFirst(HttpHeaders.COOKIE)).isEqualTo("LEETCODE_SESSION=abc123");
    }

    @Test
    void leetCode_sessionRejected_whenListIsNull() {
        respond(HttpMethod.POST, Fixtures.load("leetcode_progress_no_session.json"));
        assertThatThrownBy(() -> leetCode.fetchSolvedWithSession("expired"))
                .isInstanceOf(ProfileFetchException.class)
                .hasMessageContaining("LEETCODE_SESSION");
    }

    @Test
    void leetCode_signedInUsername() {
        respond(HttpMethod.POST, "{\"data\":{\"userStatus\":{\"isSignedIn\":false,\"username\":\"\"}}}");
        assertThat(leetCode.signedInUsername("bad")).isNull();
    }

    // ─── GfG ───

    @Test
    void gfg_parsesProfile() {
        respond(HttpMethod.GET, Fixtures.load("gfg_profile.json"));
        GfgProfileClient.GfgProfile p = gfg.fetchProfile("someone");
        assertThat(p.handle()).isEqualTo("someone");
        assertThat(p.name()).isEqualTo("Sample User");
        assertThat(p.score()).isEqualTo(70);
        assertThat(p.totalSolved()).isEqualTo(46);
        assertThat(p.longestStreak()).isEqualTo(0);
        assertThat(p.avatarUrl()).startsWith("https://media.geeksforgeeks.org/");
    }

    @Test
    void gfg_unknownHandle_returnsNull() {
        fail(HttpMethod.GET, HttpClientErrorException.create(HttpStatus.BAD_REQUEST, "Bad Request", HttpHeaders.EMPTY,
                Fixtures.load("gfg_profile_not_found.json").getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8));
        assertThat(gfg.fetchProfile("no_such_user_zz9q81")).isNull();
    }

    @Test
    void gfg_parsesSolvedList_withDifficultyBuckets_andIstTimes() {
        respond(HttpMethod.POST, Fixtures.load("gfg_submissions.json"));

        GfgProfileClient.GfgSolved solved = gfg.fetchSolved("someone");

        assertThat(solved.problems()).hasSize(8);
        // School + Basic + Easy → EASY
        assertThat(solved.counts()).containsEntry("ALL", 8).containsEntry("EASY", 4)
                .containsEntry("MEDIUM", 4).containsEntry("HARD", 0);
        SolvedProblem kadane = solved.problems().stream()
                .filter(p -> p.slug().equals("kadanes-algorithm-1587115620")).findFirst().orElseThrow();
        assertThat(kadane.title()).isEqualTo("Kadane's Algorithm");
        assertThat(kadane.solvedAt()).isEqualTo(
                LocalDateTime.of(2018, 4, 21, 17, 30, 20).atZone(ZoneId.of("Asia/Kolkata")).toInstant());
        SolvedProblem undated = solved.problems().stream()
                .filter(p -> p.slug().equals("print-gfg-school")).findFirst().orElseThrow();
        assertThat(undated.solvedAt()).isNull();
    }

    @Test
    void gfg_solvedList_invalidHandle_reportsError() {
        fail(HttpMethod.POST, HttpClientErrorException.create(HttpStatus.NOT_ACCEPTABLE, "Not Acceptable", HttpHeaders.EMPTY,
                Fixtures.load("gfg_submissions_invalid.json").getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8));
        assertThatThrownBy(() -> gfg.fetchSolved("nobody"))
                .isInstanceOf(ProfileFetchException.class)
                .hasMessageContaining("no user");
    }

    @Test
    void gfg_solvedList_acceptsArrayShapesDefensively() throws Exception {
        GfgProfileClient.GfgSolved s = GfgProfileClient.parseSolved(objectMapper.readTree(
                "{\"status\":\"success\",\"result\":{\"Hard\":[{\"slug\":\"A-B\",\"pname\":\"AB\"}]}}"));
        assertThat(s.problems()).extracting(SolvedProblem::slug).containsExactly("a-b");
        assertThat(s.counts()).containsEntry("HARD", 1);
    }
}
