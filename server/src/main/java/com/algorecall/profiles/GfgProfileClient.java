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
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads public GeeksforGeeks profile data (honest User-Agent, no browser spoofing).
 * <p>
 * Observed payloads (Dec 2026):
 * <ul>
 *   <li>profile: {@code {"message":"data retrieved successfully","data":{name, profile_image_url, score,
 *       total_problems_solved, pod_solved_longest_streak, ...}}}; unknown handle → HTTP 400
 *       {@code {"message":"User not found!"}}.</li>
 *   <li>solved list: {@code {"status":"success","result":{"<Difficulty>":{"<problemId>":{slug, pname, lang,
 *       user_subtime:"yyyy-MM-dd HH:mm:ss"}}},"count":n}} with difficulties School/Basic/Easy/Medium/Hard;
 *       unknown handle → HTTP 406 {@code {"status":"failed","message":"Please send valid User Details"}}.
 *       {@code count} equals the profile's total_problems_solved. {@code user_subtime} has no zone; it is
 *       read as India time (GfG's own zone).</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class GfgProfileClient {

    static final String SITE = "GeeksforGeeks";
    static final String USER_AGENT = "AlgoRecall/1.0";
    static final String PROFILE_URL = "https://authapi.geeksforgeeks.org/api-get/user-profile-info/";
    static final URI SUBMISSIONS_URI = URI.create("https://practiceapi.geeksforgeeks.org/api/v1/user/problems/submissions/");
    /** {@code user_subtime} carries no zone; GfG reports times in India Standard Time. */
    static final ZoneId GFG_ZONE = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter SUBTIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    /** Public profile; null when the handle does not exist. */
    public GfgProfile fetchProfile(String handle) {
        URI uri = UriComponentsBuilder.fromUriString(PROFILE_URL)
                .queryParam("handle", handle)
                .queryParam("article_count", "false")
                .queryParam("redirect", "true")
                .encode().build().toUri();
        try {
            ResponseEntity<String> response = restTemplate.exchange(uri, HttpMethod.GET,
                    new HttpEntity<>(headers()), String.class);
            return parseProfile(handle, readBody(response));
        } catch (HttpClientErrorException e) {
            if ((e.getStatusCode().value() == 400 || e.getStatusCode().value() == 404)
                    && e.getResponseBodyAsString().toLowerCase().contains("not found")) {
                return null;
            }
            throw ProfileFetchException.from(SITE, e);
        } catch (ProfileFetchException e) {
            throw e;
        } catch (Exception e) {
            log.warn("GfG profile request failed: {}", e.getClass().getSimpleName());
            throw ProfileFetchException.from(SITE, e);
        }
    }

    /** Every solved problem of the handle. */
    public GfgSolved fetchSolved(String handle) {
        try {
            ObjectNode body = objectMapper.createObjectNode();
            body.put("handle", handle);
            body.put("requestType", "");
            body.put("year", "");
            body.put("month", "");
            HttpHeaders headers = headers();
            headers.setContentType(MediaType.APPLICATION_JSON);
            ResponseEntity<String> response = restTemplate.exchange(SUBMISSIONS_URI, HttpMethod.POST,
                    new HttpEntity<>(objectMapper.writeValueAsString(body), headers), String.class);
            return parseSolved(readBody(response));
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode().value() == 406 || e.getStatusCode().value() == 400) {
                throw new ProfileFetchException("GeeksforGeeks has no user “" + handle + "”.");
            }
            throw ProfileFetchException.from(SITE, e);
        } catch (ProfileFetchException e) {
            throw e;
        } catch (Exception e) {
            log.warn("GfG solved-list request failed: {}", e.getClass().getSimpleName());
            throw ProfileFetchException.from(SITE, e);
        }
    }

    private static HttpHeaders headers() {
        HttpHeaders headers = new HttpHeaders();
        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
        headers.set(HttpHeaders.USER_AGENT, USER_AGENT);
        return headers;
    }

    private JsonNode readBody(ResponseEntity<String> response) throws Exception {
        String json = response == null ? null : response.getBody();
        if (json == null || json.isBlank()) throw new ProfileFetchException("Empty response from GeeksforGeeks.");
        return objectMapper.readTree(json);
    }

    // ───────────────────────────── parsing (package-private for tests) ─────────────────────────────

    static GfgProfile parseProfile(String handle, JsonNode root) {
        JsonNode data = root.path("data");
        if (!data.isObject()) {
            String msg = root.path("message").asText("");
            if (msg.toLowerCase().contains("not found")) return null;
            throw new ProfileFetchException("Unexpected response from GeeksforGeeks.");
        }
        return new GfgProfile(
                handle,
                LeetCodeProfileClient.textOrNull(data.path("name")),
                LeetCodeProfileClient.textOrNull(data.path("profile_image_url")),
                LeetCodeProfileClient.intOrNull(data.path("score")),
                LeetCodeProfileClient.intOrNull(data.path("total_problems_solved")),
                LeetCodeProfileClient.intOrNull(data.path("pod_solved_longest_streak")));
    }

    /**
     * Parses the solved list. Accepts the observed shape (difficulty → id → problem) and, defensively,
     * difficulty → array of problems, or a flat array/object of problems.
     */
    static GfgSolved parseSolved(JsonNode root) {
        String status = root.path("status").asText("");
        if (!status.isEmpty() && !"success".equalsIgnoreCase(status)) {
            String msg = root.path("message").asText("");
            throw new ProfileFetchException("GeeksforGeeks error" + (msg.isBlank() ? "." : ": " + msg));
        }
        JsonNode result = root.path("result");
        Map<String, SolvedProblem> bySlug = new LinkedHashMap<>();
        if (result.isArray()) {
            for (JsonNode item : result) addItem(bySlug, item, item.path("difficulty").asText(null));
        } else if (result.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> groups = result.fields();
            while (groups.hasNext()) {
                Map.Entry<String, JsonNode> group = groups.next();
                JsonNode value = group.getValue();
                if (value.has("slug")) { // flat object of problems keyed by id
                    addItem(bySlug, value, value.path("difficulty").asText(null));
                } else if (value.isArray()) {
                    for (JsonNode item : value) addItem(bySlug, item, group.getKey());
                } else if (value.isObject()) {
                    for (JsonNode item : value) addItem(bySlug, item, group.getKey());
                }
            }
        }
        List<SolvedProblem> problems = new ArrayList<>(bySlug.values());
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put("ALL", problems.size());
        counts.put("EASY", 0);
        counts.put("MEDIUM", 0);
        counts.put("HARD", 0);
        for (SolvedProblem p : problems) {
            String bucket = difficultyBucket(p.difficulty());
            if (bucket != null) counts.merge(bucket, 1, Integer::sum);
        }
        return new GfgSolved(problems, counts);
    }

    private static void addItem(Map<String, SolvedProblem> bySlug, JsonNode item, String difficulty) {
        if (item == null || !item.isObject()) return;
        String slug = ProblemKeys.normalizeSlug(item.path("slug").asText(null));
        if (slug == null) slug = ProblemKeys.slugFromUrl(item.path("problem_url").asText(null));
        if (slug == null) return;
        String title = LeetCodeProfileClient.textOrNull(item.path("pname"));
        if (title == null) title = LeetCodeProfileClient.textOrNull(item.path("problem_name"));
        bySlug.putIfAbsent(slug, new SolvedProblem(slug, title, null, parseSubtime(item.path("user_subtime")),
                difficulty));
    }

    /**
     * GfG difficulty → app bucket, consistent with the catalog import (GfgScraper):
     * School, Basic and Easy → EASY; Medium → MEDIUM; Hard → HARD; anything else → null (only in ALL).
     */
    static String difficultyBucket(String difficulty) {
        if (difficulty == null) return null;
        return switch (difficulty.trim().toUpperCase()) {
            case "SCHOOL", "BASIC", "EASY" -> "EASY";
            case "MEDIUM" -> "MEDIUM";
            case "HARD" -> "HARD";
            default -> null;
        };
    }

    static Instant parseSubtime(JsonNode node) {
        String text = LeetCodeProfileClient.textOrNull(node);
        if (text == null) return null;
        try {
            return LocalDateTime.parse(text, SUBTIME).atZone(GFG_ZONE).toInstant();
        } catch (Exception e) {
            return LeetCodeProfileClient.parseInstant(node);
        }
    }

    public record GfgProfile(String handle, String name, String avatarUrl, Integer score, Integer totalSolved,
                             Integer longestStreak) {
    }

    /** @param counts ALL / EASY / MEDIUM / HARD solved counts */
    public record GfgSolved(List<SolvedProblem> problems, Map<String, Integer> counts) {
    }
}
