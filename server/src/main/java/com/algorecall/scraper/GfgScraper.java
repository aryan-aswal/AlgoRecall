package com.algorecall.scraper;

import com.algorecall.model.Problem;
import com.algorecall.repository.ProblemRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.List;

/**
 * Imports the GeeksForGeeks problem catalog page by page.
 * <p>
 * Not transactional as a whole: HTTP fetches happen outside any transaction and each page is
 * committed on its own, so progress is visible immediately and a failure only loses one page.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class GfgScraper {

    private static final String GFG_API_URL = "https://practiceapi.geeksforgeeks.org/api/vr/problems/";
    private static final String GFG_PROBLEM_BASE = "https://www.geeksforgeeks.org/problems/";
    private static final String PLATFORM = "GFG";

    // Column lengths on Problem
    private static final int TITLE_MAX = 255;
    private static final int SLUG_MAX = 200;
    private static final int URL_MAX = 500;
    private static final int TOPIC_TAGS_MAX = 500;

    /** Stop once this many consecutive pages contained only problems we already have. */
    static final int MAX_CONSECUTIVE_EXISTING_PAGES = 3;
    /** Stop after this many consecutive page failures. */
    static final int MAX_CONSECUTIVE_FAILURES = 5;
    /** Hard cap used when the API doesn't report a total. */
    static final int MAX_PAGES_WITHOUT_TOTAL = 1000;

    private final ProblemRepository problemRepository;
    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate;
    private final TransactionTemplate transactionTemplate;

    public int scrapeProblems() {
        log.info("Starting GeeksForGeeks problem import via API...");
        int totalImported = 0;
        int totalPages = MAX_PAGES_WITHOUT_TOTAL;
        int consecutiveExistingPages = 0;
        int consecutiveFailures = 0;

        for (int page = 0; page < totalPages; page++) {
            try {
                String url = GFG_API_URL + "?pageMode=explore&page=" + page + "&sortBy=submissions";

                HttpHeaders headers = new HttpHeaders();
                headers.set("User-Agent", "AlgoRecall/1.0");
                headers.set("Accept", "application/json");
                HttpEntity<String> entity = new HttpEntity<>(headers);

                ResponseEntity<String> response = restTemplate.exchange(url, HttpMethod.GET, entity, String.class);
                String json = response.getBody();
                if (json == null) break;

                JsonNode root = objectMapper.readTree(json);

                JsonNode results = root.has("results") ? root.get("results") : null;
                if (results == null || !results.isArray() || results.isEmpty()) {
                    log.info("No more GFG results at page {}", page);
                    break;
                }

                // Use "total" field (not "count" which is per-page size); guard against it missing
                if (page == 0) {
                    int totalProblems = root.has("total") ? root.get("total").asInt(0) : 0;
                    if (totalProblems > 0) {
                        int perPage = root.has("count") ? root.get("count").asInt(0) : 0;
                        if (perPage <= 0) perPage = results.size();
                        totalPages = Math.min(MAX_PAGES_WITHOUT_TOTAL, (totalProblems + perPage - 1) / perPage);
                        log.info("GFG API reports {} total problems, {} per page, ~{} pages", totalProblems, perPage, totalPages);
                    } else {
                        log.info("GFG API did not report a total; paging until empty (max {} pages)", MAX_PAGES_WITHOUT_TOTAL);
                    }
                }

                List<Problem> candidates = parseProblems(results);

                // Each page commits independently
                PageResult result = transactionTemplate.execute(status -> savePage(candidates));
                consecutiveFailures = 0;
                if (result == null) continue;

                if (result.imported() > 0) {
                    totalImported += result.imported();
                    log.info("GFG page {}: imported {} problems", page, result.imported());
                }

                if (result.imported() == 0 && result.existing() > 0) {
                    consecutiveExistingPages++;
                    if (consecutiveExistingPages >= MAX_CONSECUTIVE_EXISTING_PAGES) {
                        log.info("GFG: {} consecutive pages already imported; catalog looks up to date, stopping at page {}",
                                consecutiveExistingPages, page);
                        break;
                    }
                } else {
                    consecutiveExistingPages = 0;
                }
            } catch (Exception e) {
                consecutiveFailures++;
                log.warn("GFG page {} failed ({} consecutive): {}", page, consecutiveFailures, e.getMessage());
                if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                    log.warn("GFG: {} consecutive page failures, aborting import", consecutiveFailures);
                    break;
                }
            }
        }

        log.info("GFG import completed: {} total problems imported", totalImported);
        return totalImported;
    }

    private record PageResult(int imported, int existing) {}

    /** Runs inside a per-page transaction. */
    private PageResult savePage(List<Problem> candidates) {
        List<Problem> batch = new ArrayList<>();
        int existing = 0;
        for (Problem problem : candidates) {
            if (problemRepository.existsByUrl(problem.getUrl())) {
                existing++;
                continue;
            }
            batch.add(problem);
        }
        if (!batch.isEmpty()) {
            problemRepository.saveAll(batch);
        }
        return new PageResult(batch.size(), existing);
    }

    private List<Problem> parseProblems(JsonNode results) {
        List<Problem> problems = new ArrayList<>();
        for (JsonNode item : results) {
            try {
                String title = item.has("problem_name") ? item.get("problem_name").asText() : null;
                String slug = item.has("slug") ? item.get("slug").asText() : null;

                if (title == null || title.isBlank()) continue;

                // problem_url is the full URL from the API
                String problemUrl = item.has("problem_url") ? item.get("problem_url").asText() : null;
                if (problemUrl == null || problemUrl.isBlank()) {
                    // fallback: build from slug
                    if (slug == null || slug.isBlank()) continue;
                    problemUrl = GFG_PROBLEM_BASE + slug + "/1";
                }
                // URL is the de-duplication key; never truncate it, skip oversized ones instead
                if (problemUrl.length() > URL_MAX) continue;

                String diffText = item.has("difficulty") ? item.get("difficulty").asText("").toUpperCase() : "";
                Problem.Difficulty difficulty = switch (diffText) {
                    case "EASY", "BASIC", "SCHOOL" -> Problem.Difficulty.EASY;
                    case "MEDIUM" -> Problem.Difficulty.MEDIUM;
                    case "HARD" -> Problem.Difficulty.HARD;
                    default -> null;
                };

                // tags is an object: { topic_tags: [...], company_tags: [...] }
                String tags = null;
                if (item.has("tags") && item.get("tags").isObject()) {
                    JsonNode tagsObj = item.get("tags");
                    if (tagsObj.has("topic_tags") && tagsObj.get("topic_tags").isArray()) {
                        List<String> tagList = new ArrayList<>();
                        for (JsonNode tag : tagsObj.get("topic_tags")) {
                            String t = tag.asText("").trim();
                            if (!t.isEmpty()) tagList.add(t);
                        }
                        if (!tagList.isEmpty()) tags = joinTagsWithinLimit(tagList, TOPIC_TAGS_MAX);
                    }
                }

                problems.add(Problem.builder()
                        .title(truncate(title, TITLE_MAX))
                        .slug(truncate(slug, SLUG_MAX))
                        .url(problemUrl)
                        .platform(PLATFORM)
                        .difficulty(difficulty)
                        .topicTags(tags)
                        .build());
            } catch (Exception e) {
                log.debug("Skipping GFG problem: {}", e.getMessage());
            }
        }
        return problems;
    }

    private static String truncate(String value, int max) {
        if (value == null || value.length() <= max) return value;
        return value.substring(0, max);
    }

    /** Joins whole tags with "," while staying within {@code max} characters. */
    private static String joinTagsWithinLimit(List<String> tags, int max) {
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
