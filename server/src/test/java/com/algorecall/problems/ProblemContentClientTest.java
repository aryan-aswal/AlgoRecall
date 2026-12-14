package com.algorecall.problems;

import com.algorecall.problems.ProblemDetailDtos.Content;
import com.algorecall.profiles.ProfileFetchException;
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
import org.springframework.web.client.RestTemplate;

import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Parsers against trimmed real payloads (Dec 2026), RestTemplate mocked. */
class ProblemContentClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private RestTemplate restTemplate;
    private ProblemContentClient client;

    static String fixture(String name) {
        try (InputStream in = ProblemContentClientTest.class.getResourceAsStream("/problems/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @BeforeEach
    void setUp() {
        restTemplate = mock(RestTemplate.class);
        client = new ProblemContentClient(restTemplate, objectMapper);
    }

    @Test
    void slugFromUrl_handlesBothSites() {
        assertThat(ProblemContentClient.slugFromUrl("https://leetcode.com/problems/two-sum/description/")).isEqualTo("two-sum");
        assertThat(ProblemContentClient.slugFromUrl("https://www.geeksforgeeks.org/problems/inorder-traversal/1")).isEqualTo("inorder-traversal");
        assertThat(ProblemContentClient.slugFromUrl("https://example.com/x")).isNull();
        assertThat(ProblemContentClient.slugFromUrl(null)).isNull();
    }

    @Test
    @SuppressWarnings("unchecked")
    void leetCode_parsesQuestionWithHonestHeaders() {
        when(restTemplate.exchange(any(URI.class), eq(HttpMethod.POST), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok(fixture("leetcode_question.json")));

        Content c = client.fetchLeetCode("binary-tree-inorder-traversal");

        assertThat(c.source()).isEqualTo("LEETCODE");
        assertThat(c.number()).isEqualTo("94");
        assertThat(c.title()).isEqualTo("Binary Tree Inorder Traversal");
        assertThat(c.difficulty()).isEqualTo("EASY");
        assertThat(c.html()).contains("inorder traversal");
        assertThat(c.topics()).contains("Stack", "Tree");
        assertThat(c.stats().acceptanceRate()).endsWith("%");
        assertThat(c.stats().likes()).isPositive();
        assertThat(c.similar()).isNotEmpty();
        assertThat(c.similar().get(0).url()).startsWith("https://leetcode.com/problems/");
        assertThat(c.snippets()).extracting(ProblemDetailDtos.Snippet::langSlug).contains("cpp", "java", "python3");
        assertThat(c.exampleTestcases()).contains("[1,null,2,3]");

        ArgumentCaptor<HttpEntity<String>> entity = ArgumentCaptor.forClass(HttpEntity.class);
        verify(restTemplate).exchange(eq(ProblemContentClient.LEETCODE_GRAPHQL), eq(HttpMethod.POST), entity.capture(), eq(String.class));
        assertThat(entity.getValue().getHeaders().getFirst(HttpHeaders.USER_AGENT)).isEqualTo("AlgoRecall/1.0");
        assertThat(entity.getValue().getHeaders().containsKey(HttpHeaders.COOKIE)).isFalse();
        assertThat(entity.getValue().getBody()).contains("binary-tree-inorder-traversal");
    }

    @Test
    void leetCode_unknownSlugIsAClearError() throws Exception {
        assertThatThrownBy(() -> client.parseLeetCode(objectMapper.readTree("{\"data\":{\"question\":null}}")))
                .isInstanceOf(ProfileFetchException.class)
                .hasMessageContaining("no such problem");
    }

    @Test
    @SuppressWarnings("unchecked")
    void gfg_parsesProblem() {
        when(restTemplate.exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
                .thenReturn(ResponseEntity.ok(fixture("gfg_problem.json")));

        Content c = client.fetchGfg("inorder-traversal");

        assertThat(c.source()).isEqualTo("GFG");
        assertThat(c.title()).isEqualTo("Inorder Traversal");
        assertThat(c.difficulty()).isEqualTo("BASIC");
        assertThat(c.html()).contains("Inorder");
        assertThat(c.topics()).containsExactly("Tree");
        assertThat(c.companies()).contains("Amazon");
        assertThat(c.stats().acceptanceRate()).isEqualTo("67.15%");
        assertThat(c.stats().submissions()).isEqualTo("227,912");
        assertThat(c.expectedTime()).isEqualTo("O(n)");
        assertThat(c.constraints()).contains("size of binary tree");
        assertThat(c.minutesToSolve()).isEqualTo(15);
        assertThat(c.articles()).isNotEmpty();
        verify(restTemplate).exchange(eq(URI.create(ProblemContentClient.GFG_PROBLEM_API + "inorder-traversal/")),
                eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void gfg_notFoundAndBlockedAreClearErrors() {
        when(restTemplate.exchange(any(URI.class), eq(HttpMethod.GET), any(HttpEntity.class), eq(String.class)))
                .thenThrow(HttpClientErrorException.create(HttpStatus.NOT_FOUND, "nf", null, null, null))
                .thenThrow(HttpClientErrorException.create(HttpStatus.FORBIDDEN, "no", null, null, null));

        assertThatThrownBy(() -> client.fetchGfg("nope")).hasMessageContaining("no problem “nope”");
        assertThatThrownBy(() -> client.fetchGfg("nope")).hasMessageContaining("HTTP 403");
    }
}
