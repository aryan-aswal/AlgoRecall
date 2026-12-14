package com.algorecall.problems;

import com.algorecall.problems.ProblemDetailDtos.Content;
import com.algorecall.problems.ProblemDetailDtos.Similar;
import com.algorecall.problems.ProblemDetailDtos.Snippet;
import com.algorecall.problems.ProblemDetailDtos.Stats;
import com.algorecall.profiles.ProfileFetchException;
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

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads a problem's public statement from LeetCode (GraphQL) or GeeksforGeeks (practice API). */
@Component
@RequiredArgsConstructor
@Slf4j
public class ProblemContentClient {

    static final URI LEETCODE_GRAPHQL = URI.create("https://leetcode.com/graphql");
    static final String GFG_PROBLEM_API = "https://practiceapi.geeksforgeeks.org/api/latest/problems/";
    static final String USER_AGENT = "AlgoRecall/1.0";
    private static final Pattern PROBLEM_SLUG = Pattern.compile("/problems/([A-Za-z0-9_\\-]+)");

    static final String LEETCODE_QUERY = """
            query problem($slug: String!) {
              question(titleSlug: $slug) {
                questionFrontendId title titleSlug content difficulty likes dislikes isPaidOnly
                topicTags { name }
                hints stats similarQuestions exampleTestcaseList
                codeSnippets { lang langSlug code }
              }
            }""";

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;

    /** The slug in a /problems/{slug} URL, or null. */
    static String slugFromUrl(String url) {
        if (url == null) return null;
        Matcher m = PROBLEM_SLUG.matcher(url);
        return m.find() ? m.group(1) : null;
    }

    public Content fetchLeetCode(String slug) {
        try {
            ObjectNode body = objectMapper.createObjectNode();
            body.put("query", LEETCODE_QUERY);
            body.putObject("variables").put("slug", slug);
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.setAccept(List.of(MediaType.APPLICATION_JSON));
            headers.set(HttpHeaders.USER_AGENT, USER_AGENT);
            headers.set(HttpHeaders.REFERER, "https://leetcode.com/problems/" + slug + "/");
            ResponseEntity<String> response = restTemplate.exchange(LEETCODE_GRAPHQL, HttpMethod.POST,
                    new HttpEntity<>(objectMapper.writeValueAsString(body), headers), String.class);
            return parseLeetCode(read(response, "LeetCode"));
        } catch (ProfileFetchException e) {
            throw e;
        } catch (Exception e) {
            log.warn("LeetCode problem request failed: {}", e.getClass().getSimpleName());
            throw ProfileFetchException.from("LeetCode", e);
        }
    }

    public Content fetchGfg(String slug) {
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setAccept(List.of(MediaType.APPLICATION_JSON));
            headers.set(HttpHeaders.USER_AGENT, USER_AGENT);
            ResponseEntity<String> response = restTemplate.exchange(URI.create(GFG_PROBLEM_API + slug + "/"),
                    HttpMethod.GET, new HttpEntity<>(headers), String.class);
            return parseGfg(read(response, "GeeksforGeeks"));
        } catch (HttpClientErrorException.NotFound e) {
            throw new ProfileFetchException("GeeksforGeeks has no problem “" + slug + "”.");
        } catch (ProfileFetchException e) {
            throw e;
        } catch (Exception e) {
            log.warn("GfG problem request failed: {}", e.getClass().getSimpleName());
            throw ProfileFetchException.from("GeeksforGeeks", e);
        }
    }

    private JsonNode read(ResponseEntity<String> response, String site) throws Exception {
        String json = response == null ? null : response.getBody();
        if (json == null || json.isBlank()) throw new ProfileFetchException("Empty response from " + site + ".");
        return objectMapper.readTree(json);
    }

    // ───────────────────────────── parsing (package-private for tests) ─────────────────────────────

    Content parseLeetCode(JsonNode root) {
        JsonNode q = root.path("data").path("question");
        if (q.isMissingNode() || q.isNull()) {
            throw new ProfileFetchException("LeetCode has no such problem.");
        }
        List<String> topics = new ArrayList<>();
        q.path("topicTags").forEach(t -> topics.add(t.path("name").asText()));
        List<String> hints = new ArrayList<>();
        q.path("hints").forEach(h -> hints.add(h.asText()));
        List<String> examples = new ArrayList<>();
        q.path("exampleTestcaseList").forEach(e -> examples.add(e.asText()));
        List<Snippet> snippets = new ArrayList<>();
        q.path("codeSnippets").forEach(s -> snippets.add(
                new Snippet(s.path("lang").asText(), s.path("langSlug").asText(), s.path("code").asText())));

        JsonNode stats = parseEmbedded(q.path("stats"));
        List<Similar> similar = new ArrayList<>();
        parseEmbedded(q.path("similarQuestions")).forEach(s -> {
            String slug = s.path("titleSlug").asText(null);
            similar.add(new Similar(s.path("title").asText(), slug, upper(s.path("difficulty").asText(null)),
                    slug == null ? null : "https://leetcode.com/problems/" + slug + "/", null));
        });

        return new Content("LEETCODE",
                text(q, "questionFrontendId"),
                text(q, "title"),
                upper(text(q, "difficulty")),
                text(q, "content"),
                topics, List.of(), hints,
                new Stats(longOrNull(q.path("likes")), longOrNull(q.path("dislikes")),
                        text(stats, "totalAccepted"), text(stats, "totalSubmission"), text(stats, "acRate")),
                similar, snippets, examples,
                null, null, null, null, null, List.of(), null,
                q.path("isPaidOnly").asBoolean(false), null);
    }

    Content parseGfg(JsonNode root) {
        JsonNode r = root.path("results");
        if (r.isMissingNode() || r.isNull() || !r.isObject()) {
            throw new ProfileFetchException("GeeksforGeeks has no such problem.");
        }
        List<String> topics = new ArrayList<>();
        r.path("tags").path("topic_tags").forEach(t -> topics.add(t.asText()));
        List<String> companies = new ArrayList<>();
        r.path("tags").path("company_tags").forEach(t -> companies.add(t.asText()));
        List<String> articles = new ArrayList<>();
        r.path("article_list").forEach(a -> articles.add(a.asText()));
        String submissions = r.path("all_submissions").isNumber()
                ? String.format("%,d", r.path("all_submissions").asLong()) : text(r, "all_submissions");

        return new Content("GFG",
                r.hasNonNull("id") ? r.path("id").asText() : null,
                text(r, "problem_name"),
                upper(text(r, "difficulty")),
                text(r, "problem_question"),
                topics, companies, List.of(),
                new Stats(null, null, null, submissions, text(r, "accuracy")),
                List.of(), List.of(), List.of(),
                text(r, "custom_input_format"),
                text(r, "constraints_display"),
                text(r, "expected_time_complexity"),
                text(r, "expected_auxiliary_space"),
                r.path("time_to_solve").isNumber() ? r.path("time_to_solve").asInt() : null,
                articles,
                text(r, "problem_type_text"),
                false,
                text(r, "author"));
    }

    /** LeetCode returns some fields as JSON inside a string. */
    private JsonNode parseEmbedded(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) return objectMapper.createObjectNode();
        if (!node.isTextual()) return node;
        try {
            return objectMapper.readTree(node.asText());
        } catch (Exception e) {
            return objectMapper.createObjectNode();
        }
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.path(field);
        if (v.isNull() || v.isMissingNode()) return null;
        String s = v.asText();
        return s.isBlank() ? null : s;
    }

    private static Long longOrNull(JsonNode n) {
        return n.canConvertToLong() ? n.asLong() : null;
    }

    private static String upper(String s) {
        return s == null ? null : s.toUpperCase(java.util.Locale.ROOT);
    }
}
