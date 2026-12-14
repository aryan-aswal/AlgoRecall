package com.algorecall.scraper;

import com.algorecall.model.Problem;
import com.algorecall.repository.ProblemRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Imports the LeetCode problem catalog through LeetCode's public GraphQL API.
 * <p>
 * Problems are requested newest-first, 100 per page, and each page is committed in its own
 * transaction so progress survives a restart. HTTP calls happen outside any transaction.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class LeetCodeImporter {

    static final URI GRAPHQL_URI = URI.create("https://leetcode.com/graphql");
    private static final String LEETCODE_BASE_URL = "https://leetcode.com/problems/";
    private static final String PLATFORM = "LEETCODE";
    private static final String USER_AGENT = "AlgoRecall/1.0";

    private static final String QUESTION_LIST_QUERY =
            "query problemsetQuestionList($skip: Int, $limit: Int, $filters: QuestionListFilterInput) {"
            + " problemsetQuestionList: questionList(categorySlug: \"\", skip: $skip, limit: $limit, filters: $filters) {"
            + " total: totalNum"
            + " questions: data { frontendQuestionId: questionFrontendId title titleSlug difficulty"
            + " paidOnly: isPaidOnly topicTags { name } } } }";

    private static final String TOPIC_TAGS_QUERY =
            "query questionTopicTags($titleSlug: String!) { question(titleSlug: $titleSlug) { topicTags { name } } }";

    // Column lengths on Problem
    private static final int TITLE_MAX = 255;
    private static final int SLUG_MAX = 200;
    private static final int URL_MAX = 500;
    private static final int TOPIC_TAGS_MAX = 500;

    static final int PAGE_SIZE = 100;
    /** Stop once this many consecutive pages contained only problems we already have. */
    static final int MAX_CONSECUTIVE_EXISTING_PAGES = 3;
    /** Stop after this many consecutive page failures. */
    static final int MAX_CONSECUTIVE_FAILURES = 5;
    /** Safety cap on the number of pages fetched in one run. */
    static final int MAX_PAGES = 500;

    private final ProblemRepository problemRepository;
    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate;
    private final TransactionTemplate transactionTemplate;

    /** Pause between page requests (package-private so tests can set it to 0). */
    long pageDelayMs = 300;

    /**
     * Imports all free LeetCode problems that are not yet in the database, and fills in topic tags
     * for existing LeetCode rows that have none.
     *
     * @return number of newly imported problems
     */
    public int importProblems() {
        log.info("Starting LeetCode problem import via GraphQL...");

        // Pages come newest-first. Stopping early on "already imported" pages is only safe once a
        // previous run got all the way to the oldest problem; otherwise an interrupted first run
        // would never be resumed past its first few pages.
        boolean catalogPreviouslyCompleted = problemRepository.existsByPlatformAndProblemNumber(PLATFORM, 1);

        int totalImported = 0;
        int totalBackfilled = 0;
        int total = -1;
        int skip = 0;
        int pagesFetched = 0;
        int consecutiveExistingPages = 0;
        int consecutiveFailures = 0;

        while ((total < 0 || skip < total) && pagesFetched < MAX_PAGES) {
            if (pagesFetched > 0 || consecutiveFailures > 0) {
                if (!pause(pageDelayMs * (consecutiveFailures + 1))) break;
            }

            JsonNode list;
            try {
                list = fetchPage(skip);
            } catch (HttpStatusCodeException e) {
                if (isBlockedOrRateLimited(e)) {
                    log.warn("LeetCode returned HTTP {} at skip={}; stopping LeetCode import "
                            + "(imported {} so far, will continue on next run)",
                            e.getStatusCode().value(), skip, totalImported);
                    break;
                }
                if (++consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                    log.warn("LeetCode: {} consecutive page failures (last: HTTP {}), aborting import",
                            consecutiveFailures, e.getStatusCode().value());
                    break;
                }
                log.warn("LeetCode page skip={} failed ({} consecutive): HTTP {}",
                        skip, consecutiveFailures, e.getStatusCode().value());
                continue; // retry same page
            } catch (Exception e) {
                if (++consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                    log.warn("LeetCode: {} consecutive page failures (last: {}), aborting import",
                            consecutiveFailures, e.getMessage());
                    break;
                }
                log.warn("LeetCode page skip={} failed ({} consecutive): {}", skip, consecutiveFailures, e.getMessage());
                continue; // retry same page
            }
            pagesFetched++;

            if (total < 0) {
                total = list.path("total").asInt(0);
                if (total > 0) {
                    log.info("LeetCode reports {} problems (~{} pages)", total, (total + PAGE_SIZE - 1) / PAGE_SIZE);
                } else {
                    total = Integer.MAX_VALUE; // unknown: page until empty
                }
            }

            JsonNode questions = list.path("questions");
            if (!questions.isArray() || questions.isEmpty()) {
                log.info("No more LeetCode questions at skip={}", skip);
                break;
            }

            List<Problem> candidates = parseProblems(questions);
            PageResult result;
            try {
                result = transactionTemplate.execute(status -> savePage(candidates));
            } catch (Exception e) {
                if (++consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                    log.warn("LeetCode: {} consecutive page failures (last: {}), aborting import",
                            consecutiveFailures, e.getMessage());
                    break;
                }
                log.warn("LeetCode page skip={} could not be saved ({} consecutive): {}",
                        skip, consecutiveFailures, e.getMessage());
                continue; // retry same page
            }
            consecutiveFailures = 0;
            skip += PAGE_SIZE;
            if (result == null) continue;

            totalImported += result.imported();
            totalBackfilled += result.backfilled();
            if (result.imported() > 0 || result.backfilled() > 0) {
                log.info("LeetCode page skip={}: imported {}, filled topic tags for {}",
                        skip - PAGE_SIZE, result.imported(), result.backfilled());
            }

            if (result.imported() > 0) {
                consecutiveExistingPages = 0;
            } else if (result.existing() > 0 && catalogPreviouslyCompleted) {
                consecutiveExistingPages++;
                if (consecutiveExistingPages >= MAX_CONSECUTIVE_EXISTING_PAGES) {
                    log.info("LeetCode: {} consecutive pages already imported; catalog is up to date",
                            consecutiveExistingPages);
                    break;
                }
            }
        }

        log.info("LeetCode import finished: {} new problems, topic tags filled for {} existing problems",
                totalImported, totalBackfilled);
        return totalImported;
    }

    record PageResult(int imported, int existing, int backfilled) {}

    /** Runs inside a per-page transaction. */
    private PageResult savePage(List<Problem> candidates) {
        if (candidates.isEmpty()) return new PageResult(0, 0, 0);

        Map<Integer, Problem> byNumber = new LinkedHashMap<>();
        for (Problem p : candidates) byNumber.putIfAbsent(p.getProblemNumber(), p);

        Map<Integer, Problem> existingByNumber = new HashMap<>();
        for (Problem p : problemRepository.findByPlatformAndProblemNumberIn(PLATFORM, byNumber.keySet())) {
            existingByNumber.put(p.getProblemNumber(), p);
        }

        List<Problem> toInsert = new ArrayList<>();
        List<Problem> toUpdate = new ArrayList<>();
        for (Problem candidate : byNumber.values()) {
            Problem existing = existingByNumber.get(candidate.getProblemNumber());
            if (existing == null) {
                toInsert.add(candidate);
            } else if (isBlank(existing.getTopicTags()) && !isBlank(candidate.getTopicTags())) {
                existing.setTopicTags(candidate.getTopicTags());
                toUpdate.add(existing);
            }
        }

        if (!toInsert.isEmpty()) problemRepository.saveAll(toInsert);
        if (!toUpdate.isEmpty()) problemRepository.saveAll(toUpdate);
        return new PageResult(toInsert.size(), byNumber.size() - toInsert.size(), toUpdate.size());
    }

    /** Returns the {@code problemsetQuestionList} node; throws on transport, HTTP or GraphQL errors. */
    private JsonNode fetchPage(int skip) throws Exception {
        ObjectNode variables = objectMapper.createObjectNode();
        variables.put("skip", skip);
        variables.put("limit", PAGE_SIZE);
        ObjectNode filters = variables.putObject("filters");
        filters.put("orderBy", "FRONTEND_ID");
        filters.put("sortOrder", "DESCENDING");

        JsonNode root = postGraphql(QUESTION_LIST_QUERY, variables);
        JsonNode list = root.path("data").path("problemsetQuestionList");
        if (!list.isObject()) {
            JsonNode errors = root.path("errors");
            throw new IllegalStateException("Unexpected GraphQL response"
                    + (errors.isArray() && !errors.isEmpty() ? ": " + errors.get(0).path("message").asText() : ""));
        }
        return list;
    }

    private JsonNode postGraphql(String query, ObjectNode variables) throws Exception {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("query", query);
        body.set("variables", variables);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
        headers.set(HttpHeaders.USER_AGENT, USER_AGENT);

        ResponseEntity<String> response = restTemplate.exchange(GRAPHQL_URI, HttpMethod.POST,
                new HttpEntity<>(objectMapper.writeValueAsString(body), headers), String.class);
        String json = response == null ? null : response.getBody();
        if (json == null || json.isBlank()) throw new IllegalStateException("Empty response from LeetCode");
        return objectMapper.readTree(json);
    }

    private List<Problem> parseProblems(JsonNode questions) {
        List<Problem> problems = new ArrayList<>();
        for (JsonNode q : questions) {
            if (q.path("paidOnly").asBoolean(false)) continue;

            Integer number = parseNumber(q.path("frontendQuestionId").asText(""));
            String title = q.path("title").asText("").trim();
            String slug = q.path("titleSlug").asText("").trim();
            if (number == null || title.isEmpty() || slug.isEmpty()) continue;

            String url = LEETCODE_BASE_URL + slug + "/";
            if (url.length() > URL_MAX) continue;

            problems.add(Problem.builder()
                    .platform(PLATFORM)
                    .problemNumber(number)
                    .title(truncate(title, TITLE_MAX))
                    .slug(truncate(slug, SLUG_MAX))
                    .url(url)
                    .difficulty(parseDifficulty(q.path("difficulty").asText("")))
                    .topicTags(joinTags(q.path("topicTags")))
                    .build());
        }
        return problems;
    }

    private static Integer parseNumber(String raw) {
        try {
            return Integer.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Problem.Difficulty parseDifficulty(String raw) {
        return switch (raw.trim().toUpperCase(Locale.ROOT)) {
            case "EASY" -> Problem.Difficulty.EASY;
            case "MEDIUM" -> Problem.Difficulty.MEDIUM;
            case "HARD" -> Problem.Difficulty.HARD;
            default -> null;
        };
    }

    /** Joins {@code [{name}]} tag nodes, or returns null when there are none. */
    private static String joinTags(JsonNode tags) {
        if (!tags.isArray()) return null;
        List<String> names = new ArrayList<>();
        for (JsonNode tag : tags) {
            String name = tag.path("name").asText("").trim();
            if (!name.isEmpty()) names.add(name);
        }
        return joinTagsWithinLimit(names, TOPIC_TAGS_MAX);
    }

    /**
     * Fetch topic tags from LeetCode's GraphQL API for a given problem slug.
     * Returns comma-separated tags, or null if unavailable. Never throws.
     */
    public String fetchTopicTags(String slug) {
        if (slug == null || slug.isBlank()) return null;
        try {
            ObjectNode variables = objectMapper.createObjectNode();
            variables.put("titleSlug", slug.trim());
            JsonNode root = postGraphql(TOPIC_TAGS_QUERY, variables);
            return joinTags(root.path("data").path("question").path("topicTags"));
        } catch (HttpStatusCodeException e) {
            log.warn("Failed to fetch topic tags for slug '{}': HTTP {}", slug, e.getStatusCode().value());
            return null;
        } catch (Exception e) {
            log.warn("Failed to fetch topic tags for slug '{}': {}", slug, e.getMessage());
            return null;
        }
    }

    /**
     * Ensure a problem has topic tags; if not, try to fetch them from LeetCode.
     */
    @Transactional
    public void ensureTopicTags(Problem problem) {
        if (problem == null || !PLATFORM.equals(problem.getPlatform())) return;
        if (!isBlank(problem.getTopicTags())) return;

        String tags = fetchTopicTags(problem.getSlug());
        if (!isBlank(tags)) {
            problem.setTopicTags(tags);
            problemRepository.save(problem);
            log.info("Updated topic tags for '{}': {}", problem.getTitle(), tags);
        }
    }

    private static boolean isBlockedOrRateLimited(HttpStatusCodeException e) {
        int code = e.getStatusCode().value();
        return code == HttpStatus.FORBIDDEN.value() || code == HttpStatus.TOO_MANY_REQUESTS.value();
    }

    /** Sleeps; returns false if the thread was interrupted (caller should stop). */
    private static boolean pause(long millis) {
        if (millis <= 0) return true;
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.info("LeetCode import interrupted; stopping");
            return false;
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String truncate(String value, int max) {
        if (value == null || value.length() <= max) return value;
        return value.substring(0, max);
    }

    /** Joins whole tags with "," while staying within {@code max} characters. */
    static String joinTagsWithinLimit(List<String> tags, int max) {
        StringBuilder sb = new StringBuilder();
        for (String tag : tags) {
            String t = truncate(tag, max);
            int needed = (sb.length() == 0 ? 0 : 1) + t.length();
            if (sb.length() + needed > max) break;
            if (sb.length() > 0) sb.append(',');
            sb.append(t);
        }
        return sb.length() == 0 ? null : sb.toString();
    }
}
