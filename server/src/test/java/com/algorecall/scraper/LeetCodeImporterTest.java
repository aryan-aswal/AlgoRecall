package com.algorecall.scraper;

import com.algorecall.model.Problem;
import com.algorecall.repository.ProblemRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.IntFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LeetCodeImporterTest {

    @Mock private ProblemRepository problemRepository;
    @Mock private RestTemplate restTemplate;
    @Mock private PlatformTransactionManager transactionManager;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private LeetCodeImporter importer;
    private final List<Integer> requestedSkips = new ArrayList<>();
    private final List<HttpEntity<?>> requests = new ArrayList<>();

    @BeforeEach
    void setUp() {
        importer = new LeetCodeImporter(problemRepository, objectMapper, restTemplate,
                new TransactionTemplate(transactionManager));
        importer.pageDelayMs = 0;
        when(problemRepository.findByPlatformAndProblemNumberIn(eq("LEETCODE"), anyCollection()))
                .thenReturn(List.of());
    }

    // ---- helpers ----

    private static String question(String id, String title, String slug, String difficulty,
                                   boolean paid, String... tags) {
        StringBuilder t = new StringBuilder("[");
        for (int i = 0; i < tags.length; i++) {
            if (i > 0) t.append(',');
            t.append("{\"name\":\"").append(tags[i]).append("\"}");
        }
        t.append(']');
        return "{\"frontendQuestionId\":\"" + id + "\",\"title\":\"" + title + "\",\"titleSlug\":\"" + slug
                + "\",\"difficulty\":\"" + difficulty + "\",\"paidOnly\":" + paid + ",\"topicTags\":" + t + "}";
    }

    private static String page(int total, List<String> questions) {
        return "{\"data\":{\"problemsetQuestionList\":{\"total\":" + total + ",\"questions\":["
                + String.join(",", questions) + "]}}}";
    }

    /** A full page of free problems numbered from {@code start} downward. */
    private static String fullPage(int total, int start) {
        List<String> qs = new ArrayList<>();
        for (int n = start; n > start - LeetCodeImporter.PAGE_SIZE && n > 0; n--) {
            qs.add(question(String.valueOf(n), "Problem " + n, "problem-" + n, "Medium", false, "Array"));
        }
        return page(total, qs);
    }

    /** Stubs the GraphQL POST; the responder maps the requested skip to a response body. */
    @SuppressWarnings("unchecked")
    private void respond(IntFunction<Object> responder) {
        when(restTemplate.exchange(eq(LeetCodeImporter.GRAPHQL_URI), eq(HttpMethod.POST),
                any(HttpEntity.class), eq(String.class)))
                .thenAnswer(inv -> {
                    HttpEntity<String> entity = inv.getArgument(2);
                    requests.add(entity);
                    JsonNode vars = objectMapper.readTree(entity.getBody()).path("variables");
                    int skip = vars.path("skip").asInt();
                    requestedSkips.add(skip);
                    Object result = responder.apply(skip);
                    if (result instanceof RuntimeException ex) throw ex;
                    return ResponseEntity.ok((String) result);
                });
    }

    @SuppressWarnings("unchecked")
    private List<Problem> allSaved() {
        ArgumentCaptor<Iterable<Problem>> captor = ArgumentCaptor.forClass(Iterable.class);
        verify(problemRepository, atLeast(0)).saveAll(captor.capture());
        List<Problem> all = new ArrayList<>();
        captor.getAllValues().forEach(it -> it.forEach(all::add));
        return all;
    }

    // ---- importProblems ----

    @Test
    void firstRun_importsAllPagesMapsFieldsAndSkipsPaidAndNonNumeric() throws Exception {
        String page0 = page(150, List.of(
                question("2", "Add Two Numbers", "add-two-numbers", "Medium", false, "Linked List", "Math"),
                question("1", "Two Sum", "two-sum", "Easy", false, "Array", "Hash Table"),
                question("3", "Premium One", "premium-one", "Hard", true, "Array"),
                question("LCP 01", "Weird Id", "weird-id", "Easy", false)));
        String page1 = page(150, List.of(
                question("4", "Median of Two Sorted Arrays", "median-of-two-sorted-arrays", "Hard", false)));
        respond(skip -> skip == 0 ? page0 : page1);

        int imported = importer.importProblems();

        assertThat(imported).isEqualTo(3);
        assertThat(requestedSkips).containsExactly(0, 100);

        List<Problem> saved = allSaved();
        assertThat(saved).extracting(Problem::getProblemNumber).containsExactly(2, 1, 4);
        Problem twoSum = saved.get(1);
        assertThat(twoSum.getPlatform()).isEqualTo("LEETCODE");
        assertThat(twoSum.getTitle()).isEqualTo("Two Sum");
        assertThat(twoSum.getSlug()).isEqualTo("two-sum");
        assertThat(twoSum.getUrl()).isEqualTo("https://leetcode.com/problems/two-sum/");
        assertThat(twoSum.getDifficulty()).isEqualTo(Problem.Difficulty.EASY);
        assertThat(twoSum.getTopicTags()).isEqualTo("Array,Hash Table");
        assertThat(saved.get(2).getDifficulty()).isEqualTo(Problem.Difficulty.HARD);
        assertThat(saved.get(2).getTopicTags()).isNull();

        // Honest request: JSON body with GraphQL query + descriptive user agent
        HttpEntity<?> req = requests.get(0);
        assertThat(req.getHeaders().getFirst(HttpHeaders.USER_AGENT)).isEqualTo("AlgoRecall/1.0");
        assertThat(req.getHeaders().getContentType().toString()).startsWith("application/json");
        JsonNode body = objectMapper.readTree((String) req.getBody());
        assertThat(body.path("query").asText()).contains("questionList");
        assertThat(body.path("variables").path("limit").asInt()).isEqualTo(100);
    }

    @Test
    void stopsGracefullyOn403() {
        respond(skip -> new HttpClientErrorException(HttpStatus.FORBIDDEN));

        assertThat(importer.importProblems()).isZero();
        assertThat(requestedSkips).containsExactly(0);
        verify(problemRepository, never()).saveAll(any());
    }

    @Test
    void stopsGracefullyOn429AfterEarlierPages() {
        respond(skip -> skip == 0 ? fullPage(500, 500) : new HttpClientErrorException(HttpStatus.TOO_MANY_REQUESTS));

        assertThat(importer.importProblems()).isEqualTo(100);
        assertThat(requestedSkips).containsExactly(0, 100);
    }

    @Test
    void abortsAfterFiveConsecutiveFailures() {
        respond(skip -> new ResourceAccessException("timeout"));

        assertThat(importer.importProblems()).isZero();
        assertThat(requestedSkips).hasSize(LeetCodeImporter.MAX_CONSECUTIVE_FAILURES).containsOnly(0);
    }

    @Test
    void retriesSamePageAfterTransientFailure() {
        int[] calls = {0};
        respond(skip -> {
            calls[0]++;
            if (calls[0] == 2) return new HttpClientErrorException(HttpStatus.BAD_GATEWAY);
            return fullPage(200, 200 - skip);
        });

        assertThat(importer.importProblems()).isEqualTo(200);
        assertThat(requestedSkips).containsExactly(0, 100, 100);
    }

    @Test
    void laterRun_backfillsEmptyTagsAndStopsAfterThreeExistingPages() {
        when(problemRepository.existsByPlatformAndProblemNumber("LEETCODE", 1)).thenReturn(true);
        Problem untagged = Problem.builder().id(7L).platform("LEETCODE").problemNumber(1000)
                .title("Problem 1000").slug("problem-1000").topicTags("").build();
        // Every requested number already exists; #1000 has no tags yet.
        when(problemRepository.findByPlatformAndProblemNumberIn(eq("LEETCODE"), anyCollection()))
                .thenAnswer(inv -> {
                    Collection<Integer> nums = inv.getArgument(1);
                    List<Problem> rows = new ArrayList<>();
                    for (Integer n : nums) {
                        rows.add(n == 1000 ? untagged : Problem.builder().platform("LEETCODE")
                                .problemNumber(n).topicTags("Array").build());
                    }
                    return rows;
                });
        respond(skip -> fullPage(1000, 1000 - skip));

        assertThat(importer.importProblems()).isZero();
        assertThat(requestedSkips).containsExactly(0, 100, 200);
        assertThat(untagged.getTopicTags()).isEqualTo("Array");
        List<Problem> saved = allSaved();
        assertThat(saved).containsExactly(untagged);
    }

    @Test
    void interruptedFirstRun_doesNotStopEarlyBeforeCatalogCompleted() {
        when(problemRepository.existsByPlatformAndProblemNumber("LEETCODE", 1)).thenReturn(false);
        // Newest 400 problems (601..1000) already imported by an earlier, interrupted run.
        when(problemRepository.findByPlatformAndProblemNumberIn(eq("LEETCODE"), anyCollection()))
                .thenAnswer(inv -> {
                    Collection<Integer> nums = inv.getArgument(1);
                    List<Problem> rows = new ArrayList<>();
                    for (Integer n : nums) {
                        if (n > 600) rows.add(Problem.builder().platform("LEETCODE").problemNumber(n)
                                .topicTags("Array").build());
                    }
                    return rows;
                });
        respond(skip -> fullPage(1000, 1000 - skip));

        assertThat(importer.importProblems()).isEqualTo(600);
        assertThat(requestedSkips).containsExactly(0, 100, 200, 300, 400, 500, 600, 700, 800, 900);
    }

    @Test
    void graphqlErrorCountsAsFailure() {
        respond(skip -> "{\"errors\":[{\"message\":\"boom\"}]}");

        assertThat(importer.importProblems()).isZero();
        assertThat(requestedSkips).hasSize(LeetCodeImporter.MAX_CONSECUTIVE_FAILURES);
    }

    @Test
    void truncatesLongTitleAndTagsAtBoundary() {
        String longTitle = "T".repeat(300);
        String[] tags = new String[60];
        for (int i = 0; i < tags.length; i++) tags[i] = "Tag" + String.format("%05d", i); // 8 chars each
        respond(skip -> page(1, List.of(question("9", longTitle, "slug-9", "Easy", false, tags))));

        assertThat(importer.importProblems()).isEqualTo(1);
        Problem p = allSaved().get(0);
        assertThat(p.getTitle()).hasSize(255);
        assertThat(p.getTopicTags().length()).isLessThanOrEqualTo(500);
        assertThat(p.getTopicTags()).endsWith("Tag00054"); // 55 tags * 8 + 54 commas = 494
        assertThat(p.getTopicTags().split(",")).allMatch(t -> t.length() == 8);
    }

    // ---- fetchTopicTags ----

    @Test
    @SuppressWarnings("unchecked")
    void fetchTopicTags_usesGraphqlAndJoinsNames() throws Exception {
        when(restTemplate.exchange(any(URI.class), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok(
                        "{\"data\":{\"question\":{\"topicTags\":[{\"name\":\"Array\"},{\"name\":\"Hash Table\"}]}}}"));

        assertThat(importer.fetchTopicTags("two-sum")).isEqualTo("Array,Hash Table");

        ArgumentCaptor<HttpEntity<String>> captor = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).exchange(eq(LeetCodeImporter.GRAPHQL_URI), eq(HttpMethod.POST), captor.capture(), eq(String.class));
        JsonNode body = objectMapper.readTree(captor.getValue().getBody());
        assertThat(body.path("query").asText()).contains("question(titleSlug: $titleSlug)");
        assertThat(body.path("variables").path("titleSlug").asText()).isEqualTo("two-sum");
    }

    @Test
    void fetchTopicTags_failsSoft() {
        when(restTemplate.exchange(any(URI.class), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenThrow(new HttpClientErrorException(HttpStatus.FORBIDDEN));

        assertThat(importer.fetchTopicTags("two-sum")).isNull();
        assertThat(importer.fetchTopicTags(" ")).isNull();
        assertThat(importer.fetchTopicTags(null)).isNull();
    }

    @Test
    void fetchTopicTags_returnsNullWhenNoTags() {
        when(restTemplate.exchange(any(URI.class), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok("{\"data\":{\"question\":null}}"));

        assertThat(importer.fetchTopicTags("unknown")).isNull();
    }
}
