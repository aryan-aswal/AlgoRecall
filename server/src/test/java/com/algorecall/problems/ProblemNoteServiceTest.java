package com.algorecall.problems;

import com.algorecall.ai.AiPrompts;
import com.algorecall.ai.AiSettings;
import com.algorecall.ai.AiStudyPlanService;
import com.algorecall.ai.LlmClient;
import com.algorecall.exception.BadRequestException;
import com.algorecall.model.Problem;
import com.algorecall.model.User;
import com.algorecall.problems.ProblemDetailDtos.Content;
import com.algorecall.problems.ProblemDetailDtos.GenerateRequest;
import com.algorecall.problems.ProblemDetailDtos.Snippet;
import com.algorecall.problems.ProblemDetailDtos.Stats;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ProblemNoteServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private ProblemNoteRepository notes;
    private ProblemDetailService detail;
    private AiStudyPlanService ai;
    private LlmClient llm;
    private ProblemNoteService service;
    private final User user = User.builder().id(1L).username("me").build();
    private final Problem problem = Problem.builder().id(7L).title("Two Sum").problemNumber(1).platform("LEETCODE")
            .url("https://leetcode.com/problems/two-sum/").difficulty(Problem.Difficulty.EASY).topicTags("Array,Hash Table").build();

    @BeforeEach
    void setUp() {
        notes = mock(ProblemNoteRepository.class);
        detail = mock(ProblemDetailService.class);
        ai = mock(AiStudyPlanService.class);
        llm = mock(LlmClient.class);
        when(detail.loadUser("me")).thenReturn(user);
        when(detail.loadProblem(7L)).thenReturn(problem);
        service = new ProblemNoteService(notes, detail, ai, llm);
    }

    private static Content content() {
        return new Content("LEETCODE", "1", "Two Sum", "EASY",
                "<p>Given an array <code>nums</code>.</p><pre><strong>Input:</strong> nums = [2,7]\n<strong>Output:</strong> [0,1]</pre>"
                        + "<ul><li><code>2 &lt;= nums.length &lt;= 10<sup>4</sup></code></li></ul>",
                List.of("Array", "Hash Table"), List.of(), List.of(), new Stats(null, null, null, null, null), List.of(),
                List.of(new Snippet("C++", "cpp", "class Solution {\npublic:\n    vector<int> twoSum(vector<int>& nums, int target) {\n    }\n};"),
                        new Snippet("Python3", "python3", "class Solution:\n    def twoSum(self, nums, target):")),
                List.of(), null, null, null, null, null, List.of(), null, false, null);
    }

    @Test
    void getReturnsEmptyNoteWhenNoneSaved() {
        when(notes.findByUserIdAndProblemId(1L, 7L)).thenReturn(Optional.empty());
        assertThat(service.get("me", 7L).content()).isEmpty();
    }

    @Test
    void saveCreatesThenUpdatesTheSameNote() {
        when(notes.findByUserIdAndProblemId(1L, 7L)).thenReturn(Optional.empty());
        when(notes.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));

        service.save("me", 7L, "# Intuition");

        ArgumentCaptor<ProblemNote> saved = ArgumentCaptor.forClass(ProblemNote.class);
        verify(notes).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getUser()).isSameAs(user);
        assertThat(saved.getValue().getProblem()).isSameAs(problem);
        assertThat(saved.getValue().getContent()).isEqualTo("# Intuition");

        ProblemNote existing = ProblemNote.builder().id(5L).user(user).problem(problem).content("old").build();
        when(notes.findByUserIdAndProblemId(1L, 7L)).thenReturn(Optional.of(existing));
        assertThat(service.save("me", 7L, null).content()).isEmpty();
        assertThat(existing.getContent()).isEmpty();
    }

    @Test
    void htmlToTextKeepsLinesAndPowers() {
        String text = ProblemNoteService.htmlToText(content().html());
        assertThat(text).contains("Given an array nums.");
        assertThat(text).contains("Input: nums = [2,7]\nOutput: [0,1]");
        assertThat(text).contains("- 2 <= nums.length <= 10^4");
        assertThat(ProblemNoteService.htmlToText(null)).isNull();
    }

    @Test
    void signaturePicksTheLanguagesStarterCode() {
        assertThat(ProblemNoteService.signature(content().snippets(), "C++")).contains("vector<int> twoSum");
        assertThat(ProblemNoteService.signature(content().snippets(), "Python")).contains("def twoSum");
        assertThat(ProblemNoteService.signature(content().snippets(), "Rust")).isNull();
        assertThat(ProblemNoteService.signature(null, "C++")).isNull();
    }

    @Test
    void generateSendsProblemExplanationAndSignature() throws Exception {
        when(ai.settingsFor("me")).thenReturn(AiSettings.of("gemini", "key", null, null));
        when(detail.contentForPrompt(problem)).thenReturn(content());
        when(llm.completeJson(any(), anyString(), anyString(), any()))
                .thenReturn(objectMapper.readTree("{\"markdown\":\"# Intuition\\nUse a map.\"}"));

        var result = service.generate("me", 7L, new GenerateRequest("one pass with a hashmap", List.of("C++", "Python", "Rust"), "my remark"));

        assertThat(result.markdown()).isEqualTo("# Intuition\nUse a map.");
        ArgumentCaptor<String> system = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(llm).completeJson(any(), system.capture(), prompt.capture(), eq(LlmClient.Effort.MEDIUM));
        assertThat(system.getValue()).isEqualTo(AiPrompts.NOTES_SYSTEM);
        assertThat(prompt.getValue())
                .contains("LeetCode #1 Two Sum (easy)")
                .contains("Topics: Array, Hash Table")
                .contains("Given an array nums.")
                .contains("Languages for the code: C++, Python, Rust")
                .contains("Function signature for C++:")
                .contains("vector<int> twoSum")
                .contains("Function signature for Python:")
                .contains("def twoSum")
                .doesNotContain("Function signature for Rust")
                .contains("one pass with a hashmap")
                .contains("Existing notes:")
                .contains("my remark");
    }

    @Test
    void generateWorksWithoutAStatement() throws Exception {
        when(ai.settingsFor("me")).thenReturn(AiSettings.of("gemini", "key", null, null));
        when(detail.contentForPrompt(problem)).thenReturn(null);
        when(llm.completeJson(any(), anyString(), anyString(), any())).thenReturn(objectMapper.readTree("{\"markdown\":\"x\"}"));

        service.generate("me", 7L, new GenerateRequest("", null, null));

        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(llm).completeJson(any(), anyString(), prompt.capture(), any());
        assertThat(prompt.getValue()).contains("Topics: Array, Hash Table").contains("Languages for the code: C++")
                .contains("standard optimal approach").doesNotContain("Existing notes");
    }

    @Test
    void generateRejectsEmptyReplyAndMissingProvider() throws Exception {
        when(ai.settingsFor("me")).thenReturn(AiSettings.of("gemini", "key", null, null));
        when(llm.completeJson(any(), anyString(), anyString(), any())).thenReturn(objectMapper.readTree("{\"markdown\":\" \"}"));
        assertThatThrownBy(() -> service.generate("me", 7L, new GenerateRequest("x", List.of("Java"), null)))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("no notes");

        when(ai.settingsFor("me")).thenReturn(AiSettings.of("gemini", null, null, null));
        assertThatThrownBy(() -> service.generate("me", 7L, new GenerateRequest("x", List.of("Java"), null)))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("Set up an AI provider");
    }
}
