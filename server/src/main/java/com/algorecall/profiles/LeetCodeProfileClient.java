package com.algorecall.profiles;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads public LeetCode profile data through its GraphQL endpoint (honest User-Agent, no browser spoofing).
 * <ul>
 *   <li>{@code recentAcSubmissionList} is capped by LeetCode at the 20 most recent accepted submissions.</li>
 *   <li>The full solved list ({@code userProgressQuestionList}) needs the user's own LEETCODE_SESSION
 *       cookie; without a valid session LeetCode answers {@code null}. The cookie is never logged.</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class LeetCodeProfileClient {

    static final URI GRAPHQL_URI = URI.create("https://leetcode.com/graphql");
    static final String SITE = "LeetCode";
    static final String USER_AGENT = "AlgoRecall/1.0";
    /** LeetCode never returns more than this many recent accepted submissions. */
    public static final int RECENT_LIMIT = 20;
    static final int PAGE_SIZE = 50;
    static final int MAX_PAGES = 100; // 5000 solved problems

    static final String USER_QUERY = "query($u:String!){ matchedUser(username:$u){ username "
            + "profile{ ranking realName userAvatar } submitStatsGlobal{ acSubmissionNum{ difficulty count } } "
            + "userCalendar{ streak totalActiveDays } } "
            + "recentAcSubmissionList(username:$u, limit:50){ titleSlug title timestamp } }";

    static final String STATUS_QUERY = "query{ userStatus{ isSignedIn username } }";

    static final String PROGRESS_QUERY = "query($skip:Int,$limit:Int){ userProgressQuestionList("
            + "filters:{skip:$skip, limit:$limit, questionStatus: SOLVED}){ totalNum "
            + "questions{ frontendId title titleSlug lastSubmittedAt } } }";

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    /** Delay between history pages (politeness); tests set it to 0. */
    long pageDelayMs = 250;

    /** Public profile + up to 20 recent accepted submissions; null when the user does not exist. */
    public LeetCodeUser fetchUser(String username) {
        ObjectNode vars = objectMapper.createObjectNode();
        vars.put("u", username);
        return parseUser(post(USER_QUERY, vars, null));
    }

    /**
     * Username the session cookie is signed in as; null when LeetCode does not accept the cookie.
     */
    public String signedInUsername(String session) {
        JsonNode status = post(STATUS_QUERY, objectMapper.createObjectNode(), session).path("data").path("userStatus");
        if (!status.path("isSignedIn").asBoolean(false)) return null;
        String name = status.path("username").asText("").trim();
        return name.isEmpty() ? null : name;
    }

    /**
     * Every solved problem, read with the user's session cookie.
     *
     * @throws ProfileFetchException when the cookie is not accepted or LeetCode cannot be read
     */
    public List<SolvedProblem> fetchSolvedWithSession(String session) {
        List<SolvedProblem> all = new ArrayList<>();
        int skip = 0;
        for (int page = 0; page < MAX_PAGES; page++) {
            ObjectNode vars = objectMapper.createObjectNode();
            vars.put("skip", skip);
            vars.put("limit", PAGE_SIZE);
            ProgressPage result = parseProgressPage(post(PROGRESS_QUERY, vars, session));
            if (result == null) {
                throw new ProfileFetchException("LeetCode did not accept your LEETCODE_SESSION cookie "
                        + "(it may have expired). Update it in your linked profiles.");
            }
            all.addAll(result.questions());
            skip += PAGE_SIZE;
            if (result.questions().isEmpty() || (result.totalNum() != null && skip >= result.totalNum())) break;
            pause();
        }
        return all;
    }

    private void pause() {
        if (pageDelayMs <= 0) return;
        try {
            Thread.sleep(pageDelayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private JsonNode post(String query, ObjectNode variables, String session) {
        try {
            ObjectNode body = objectMapper.createObjectNode();
            body.put("query", query);
            body.set("variables", variables);
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.setAccept(List.of(MediaType.APPLICATION_JSON));
            headers.set(HttpHeaders.USER_AGENT, USER_AGENT);
            if (session != null && !session.isBlank()) {
                // Stored either as a bare session value or as "LEETCODE_SESSION=…; csrftoken=…".
                String cookie = session.contains("LEETCODE_SESSION=") ? session.trim() : "LEETCODE_SESSION=" + session.trim();
                headers.set(HttpHeaders.COOKIE, cookie);
                String csrf = csrfToken(cookie);
                if (csrf != null) {
                    // LeetCode's signed-in API uses Django CSRF protection: the token must also be sent as a header
                    // with a same-site Referer, as leetcode.com itself does.
                    headers.set("x-csrftoken", csrf);
                    headers.set(HttpHeaders.REFERER, "https://leetcode.com/");
                    headers.set(HttpHeaders.ORIGIN, "https://leetcode.com");
                }
            }
            ResponseEntity<String> response = restTemplate.exchange(GRAPHQL_URI, HttpMethod.POST,
                    new HttpEntity<>(objectMapper.writeValueAsString(body), headers), String.class);
            String json = response == null ? null : response.getBody();
            if (json == null || json.isBlank()) throw new ProfileFetchException("Empty response from LeetCode.");
            return objectMapper.readTree(json);
        } catch (ProfileFetchException e) {
            throw e;
        } catch (Exception e) {
            // Message only: exceptions never carry request headers, so the cookie is never logged.
            log.warn("LeetCode request failed: {}", e.getClass().getSimpleName());
            throw ProfileFetchException.from(SITE, e);
        }
    }

    static String csrfToken(String cookie) {
        for (String part : cookie.split(";")) {
            String p = part.trim();
            if (p.regionMatches(true, 0, "csrftoken=", 0, 10)) return p.substring(10).trim();
        }
        return null;
    }

    // ───────────────────────────── parsing (package-private for tests) ─────────────────────────────

    static LeetCodeUser parseUser(JsonNode root) {
        JsonNode data = root.path("data");
        JsonNode user = data.path("matchedUser");
        if (user.isMissingNode() || user.isNull()) {
            if (data.isMissingNode() || data.isNull()) throw graphqlError(root);
            return null; // "That user does not exist."
        }
        JsonNode profile = user.path("profile");
        Map<String, Integer> solved = new LinkedHashMap<>();
        solved.put("ALL", 0);
        solved.put("EASY", 0);
        solved.put("MEDIUM", 0);
        solved.put("HARD", 0);
        for (JsonNode n : user.path("submitStatsGlobal").path("acSubmissionNum")) {
            String key = n.path("difficulty").asText("").trim().toUpperCase();
            if (solved.containsKey(key)) solved.put(key, n.path("count").asInt(0));
        }
        List<SolvedProblem> recent = new ArrayList<>();
        for (JsonNode n : data.path("recentAcSubmissionList")) {
            String slug = ProblemKeys.normalizeSlug(n.path("titleSlug").asText(null));
            if (slug == null) continue;
            recent.add(new SolvedProblem(slug, textOrNull(n.path("title")), null, parseInstant(n.path("timestamp")), null));
        }
        JsonNode calendar = user.path("userCalendar");
        return new LeetCodeUser(
                textOrNull(user.path("username")),
                intOrNull(profile.path("ranking")),
                textOrNull(profile.path("realName")),
                textOrNull(profile.path("userAvatar")),
                solved,
                intOrNull(calendar.path("streak")),
                intOrNull(calendar.path("totalActiveDays")),
                recent);
    }

    /** null when LeetCode answered {@code userProgressQuestionList: null} (no / invalid session). */
    static ProgressPage parseProgressPage(JsonNode root) {
        JsonNode data = root.path("data");
        if (data.isMissingNode() || data.isNull()) throw graphqlError(root);
        JsonNode list = data.path("userProgressQuestionList");
        if (list.isMissingNode() || list.isNull()) return null;
        List<SolvedProblem> questions = new ArrayList<>();
        for (JsonNode q : list.path("questions")) {
            String slug = ProblemKeys.normalizeSlug(q.path("titleSlug").asText(null));
            if (slug == null) continue;
            questions.add(new SolvedProblem(slug, textOrNull(q.path("title")), intOrNull(q.path("frontendId")),
                    parseInstant(q.path("lastSubmittedAt")), null));
        }
        return new ProgressPage(intOrNull(list.path("totalNum")), questions);
    }

    private static ProfileFetchException graphqlError(JsonNode root) {
        String msg = root.path("errors").path(0).path("message").asText("");
        return new ProfileFetchException(msg.isBlank() ? "Unexpected response from LeetCode."
                : "LeetCode error: " + msg);
    }

    /** Epoch seconds / millis (number or numeric string) or an ISO date-time; null when unparseable. */
    static Instant parseInstant(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) return null;
        String text = node.asText("").trim();
        if (text.isEmpty()) return null;
        try {
            if (text.matches("\\d+(\\.\\d+)?")) {
                long value = (long) Double.parseDouble(text);
                return value > 100_000_000_000L ? Instant.ofEpochMilli(value) : Instant.ofEpochSecond(value);
            }
        } catch (NumberFormatException ignored) {
            return null;
        }
        try {
            return OffsetDateTime.parse(text).toInstant();
        } catch (Exception ignored) {
            // try the next format
        }
        try {
            return LocalDateTime.parse(text).toInstant(ZoneOffset.UTC);
        } catch (Exception ignored) {
            return null;
        }
    }

    static String textOrNull(JsonNode n) {
        if (n == null || n.isMissingNode() || n.isNull()) return null;
        String t = n.asText("").trim();
        return t.isEmpty() ? null : t;
    }

    static Integer intOrNull(JsonNode n) {
        if (n == null || n.isMissingNode() || n.isNull()) return null;
        if (n.isNumber()) return n.asInt();
        String t = n.asText("").trim();
        try {
            return t.isEmpty() ? null : Integer.parseInt(t);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public record LeetCodeUser(String username, Integer ranking, String realName, String avatarUrl,
                               Map<String, Integer> solved, Integer streak, Integer totalActiveDays,
                               List<SolvedProblem> recent) {
    }

    record ProgressPage(Integer totalNum, List<SolvedProblem> questions) {
    }
}
