package com.algorecall.ai;

import com.algorecall.exception.BadRequestException;
import com.algorecall.model.Problem;
import com.algorecall.model.User;
import com.algorecall.model.UserPreference;
import com.algorecall.repository.ProblemRepository;
import com.algorecall.repository.UserPreferenceRepository;
import com.algorecall.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.*;
import java.util.*;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AiStudyPlanServiceTest {

    @Mock private LlmClient llmClient;
    @Mock private ClaudeCodeCli claudeCodeCli;
    @Mock private UserRepository userRepository;
    @Mock private UserPreferenceRepository userPreferenceRepository;
    @Mock private ProblemRepository problemRepository;

    private final ObjectMapper om = new ObjectMapper();
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-14T10:00:00Z"), ZoneOffset.UTC);
    private AiStudyPlanService service;
    private UserPreference pref;

    @BeforeEach
    void setUp() {
        service = new AiStudyPlanService(llmClient, claudeCodeCli, userRepository, userPreferenceRepository, problemRepository, clock);
        User user = User.builder().id(1L).username("alice").build();
        pref = UserPreference.builder().user(user).aiApiKey("secret-key").build();
        when(userRepository.findByUsername("alice")).thenReturn(Optional.of(user));
        when(userPreferenceRepository.findByUserId(1L)).thenReturn(Optional.of(pref));
        when(problemRepository.findDistinctTopics()).thenReturn(List.of("Array", "Graph"));
        List<Problem> catalog = LongStream.rangeClosed(1, 40).mapToObj(i -> Problem.builder()
                .id(i).title("P" + i).platform(i % 4 == 0 ? "GFG" : "LEETCODE")
                .difficulty(i % 2 == 0 ? Problem.Difficulty.MEDIUM : Problem.Difficulty.EASY)
                .topicTags(i <= 20 ? "Array, Hash Table" : "Graph")
                .build()).toList();
        when(problemRepository.findAll()).thenReturn(catalog);
    }

    @Test
    void generate_buildsImportPlanFromValidatedAiSchedule() throws Exception {
        when(llmClient.completeJson(any(), eq(AiPrompts.EXTRACT_SYSTEM), anyString(), eq(LlmClient.Effort.LOW))).thenReturn(om.readTree("""
                {"name":"Arrays week","description":"Arrays","endDate":"2026-12-16","problemsPerDay":2,
                 "topics":["array"],"platforms":[],"restDays":[],"reminderTime":"08:00","revisionIntervals":[2,4]}"""));
        when(llmClient.completeJson(any(), eq(AiPrompts.SCHEDULE_SYSTEM), anyString(), eq(LlmClient.Effort.MEDIUM))).thenReturn(om.readTree("""
                {"summary":"Arrays basics.","schedule":[
                  {"date":"2026-12-14","problemIds":[1,3]},
                  {"date":"2026-12-15","problemIds":[25,5]},
                  {"date":"2026-12-16","problemIds":[3]}]}"""));

        AiStudyPlanResponse resp = service.generate("alice", new AiStudyPlanRequest("arrays for 3 days", null));

        ImportPlan plan = resp.plan();
        assertThat(plan.version()).isEqualTo(1);
        assertThat(plan.name()).isEqualTo("Arrays week");
        assertThat(plan.reminderTime()).isEqualTo("08:00");
        assertThat(plan.revisionIntervals()).containsExactly(2, 4);
        assertThat(plan.schedule()).extracting(ImportPlan.Day::date)
                .containsExactly("2026-12-14", "2026-12-15", "2026-12-16");
        List<Long> ids = plan.schedule().stream().flatMap(d -> d.problems().stream()).map(ImportPlan.ProblemRef::id).toList();
        assertThat(ids).hasSize(6).doesNotHaveDuplicates().allMatch(id -> id <= 20); // only on-topic candidates
        assertThat(ids).contains(1L, 3L, 5L).doesNotContain(25L);
        assertThat(resp.summary()).isEqualTo("Arrays basics.");
        assertThat(resp.warnings()).isNotEmpty();
    }

    @Test
    void generate_fallsBackToAutomaticScheduleWhenSecondCallFails() throws Exception {
        when(llmClient.completeJson(any(), eq(AiPrompts.EXTRACT_SYSTEM), anyString(), eq(LlmClient.Effort.LOW)))
                .thenReturn(om.readTree("{\"totalProblems\":4,\"problemsPerDay\":2}"));
        when(llmClient.completeJson(any(), eq(AiPrompts.SCHEDULE_SYSTEM), anyString(), eq(LlmClient.Effort.MEDIUM)))
                .thenThrow(new BadRequestException("The AI provider took too long to respond"));

        AiStudyPlanResponse resp = service.generate("alice", new AiStudyPlanRequest("4 problems", LocalDate.of(2026, 12, 20)));

        assertThat(resp.plan().schedule()).extracting(ImportPlan.Day::date).containsExactly("2026-12-20", "2026-12-21");
        assertThat(resp.plan().schedule()).allSatisfy(d -> assertThat(d.problems()).hasSize(2));
        assertThat(resp.warnings()).anyMatch(w -> w.contains("scheduled automatically"));
        assertThat(resp.summary()).contains("4 problems");
    }

    @Test
    void generate_requiresConfiguredProvider() {
        pref.setAiApiKey(null);
        assertThatThrownBy(() -> service.generate("alice", new AiStudyPlanRequest("x", null)))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Set up an AI provider in Settings first");
        verifyNoInteractions(llmClient);
    }

    @Test
    void generate_rejectsPastStartDate() {
        assertThatThrownBy(() -> service.generate("alice", new AiStudyPlanRequest("x", LocalDate.of(2026, 12, 13))))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void testConnection_returnsProviderAndModel() throws Exception {
        when(llmClient.completeJson(any(), anyString(), anyString(), any())).thenReturn(om.readTree("{\"ok\":true}"));
        Map<String, Object> out = service.testConnection("alice");
        assertThat(out).containsEntry("ok", true).containsEntry("provider", "gemini")
                .containsEntry("model", "gemini-flash-latest");
    }

    @Test
    void testConnection_withUnsavedValues_usesThemAndFallsBackForSameProvider() throws Exception {
        when(llmClient.completeJson(any(), anyString(), anyString(), any())).thenReturn(om.readTree("{\"ok\":true}"));

        // Different provider: the given key, provider defaults for model/base URL
        Map<String, Object> out = service.testConnection("alice",
                AiTestRequest.builder().provider("claude").apiKey("sk-ant-new").build());
        assertThat(out).containsEntry("provider", "claude").containsEntry("model", "claude-opus-5-5");
        verify(llmClient).completeJson(argThat(s -> s.apiKey().equals("sk-ant-new")
                        && s.baseUrl().equals("https://api.anthropic.com")),
                eq(AiPrompts.TEST_SYSTEM), eq(AiPrompts.TEST_USER), eq(LlmClient.Effort.LOW));

        // Same provider, only a model given: the saved key is reused
        out = service.testConnection("alice", AiTestRequest.builder().model("gemini-2.5-pro").build());
        assertThat(out).containsEntry("provider", "gemini").containsEntry("model", "gemini-2.5-pro");
        verify(llmClient).completeJson(argThat(s -> "secret-key".equals(s.apiKey()) && s.model().equals("gemini-2.5-pro")),
                anyString(), anyString(), any());
    }

    @Test
    void testConnection_otherProviderWithoutKey_isRejected() {
        assertThatThrownBy(() -> service.testConnection("alice", AiTestRequest.builder().provider("openai").build()))
                .isInstanceOf(BadRequestException.class).hasMessage("Enter an API key to test");
        assertThatThrownBy(() -> service.testConnection("alice", AiTestRequest.builder().provider("bogus").build()))
                .isInstanceOf(BadRequestException.class);
        verifyNoInteractions(llmClient);
    }

    @Test
    void testConnection_claudeCode_needsNoKey_andPassesCliPath() throws Exception {
        when(llmClient.completeJson(any(), anyString(), anyString(), any())).thenReturn(om.readTree("{\"ok\":true}"));

        Map<String, Object> out = service.testConnection("alice",
                AiTestRequest.builder().provider("claude-code").cliPath("/custom/bin/claude").build());

        assertThat(out).containsEntry("provider", "claude-code").containsEntry("model", "sonnet");
        verify(llmClient).completeJson(argThat(s -> s.isClaudeCode() && s.apiKey() == null
                        && "/custom/bin/claude".equals(s.cliPath()) && s.baseUrl() == null),
                eq(AiPrompts.TEST_SYSTEM), eq(AiPrompts.TEST_USER), eq(LlmClient.Effort.LOW));

        assertThatThrownBy(() -> service.testConnection("alice",
                AiTestRequest.builder().provider("claude-code").cliPath("relative/claude").build()))
                .isInstanceOf(BadRequestException.class).hasMessageContaining("absolute path");
    }

    @Test
    void generate_claudeCodeProvider_isConfiguredWithoutKey() throws Exception {
        pref.setAiApiKey(null);
        pref.setAiProvider("claude-code");
        when(llmClient.completeJson(any(), eq(AiPrompts.EXTRACT_SYSTEM), anyString(), any()))
                .thenReturn(om.readTree("{\"totalProblems\":2,\"problemsPerDay\":2}"));
        when(llmClient.completeJson(any(), eq(AiPrompts.SCHEDULE_SYSTEM), anyString(), any()))
                .thenThrow(new BadRequestException("Claude Code took too long"));

        AiStudyPlanResponse resp = service.generate("alice", new AiStudyPlanRequest("2 problems", null));

        assertThat(resp.plan().schedule()).isNotEmpty();
        verify(llmClient, times(2)).completeJson(argThat(AiSettings::isClaudeCode), anyString(), anyString(), any());
    }

    @Test
    void claudeCodeStatus_usesSavedPathUnlessOverridden() {
        pref.setAiCliPath("/saved/claude");
        ClaudeCodeCli.Status st = new ClaudeCodeCli.Status(true, "/saved/claude", "2.1.288 (Claude Code)", null);
        when(claudeCodeCli.detect("/saved/claude", false)).thenReturn(st);
        assertThat(service.claudeCodeStatus("alice", null, false)).isSameAs(st);

        service.claudeCodeStatus("alice", "/other/claude", true);
        verify(claudeCodeCli).detect("/other/claude", true);
        service.claudeCodeStatus("alice", "", false); // "" = auto-detect
        verify(claudeCodeCli).detect(null, false);
    }

    @Test
    void candidateSelection_isReproducibleAndRespectsSampleCap() {
        List<Candidate> catalog = LongStream.rangeClosed(1, 2000)
                .mapToObj(i -> new Candidate(i, "P" + i, Problem.Difficulty.values()[(int) (i % 3)], "LEETCODE", "Array"))
                .toList();
        Map<Problem.Difficulty, Integer> targets = new EnumMap<>(Problem.Difficulty.class);
        targets.put(Problem.Difficulty.EASY, 10);
        targets.put(Problem.Difficulty.HARD, 30);
        PlanParameters p = new PlanParameters("n", "d", LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 23), 4, 40,
                targets, List.of(), List.of(), List.of(1), "09:00", List.of(), List.of(LocalDate.of(2026, 12, 14)));

        List<Candidate> a = CandidateSelector.select(catalog, p, 42L, new ArrayList<>());
        List<Candidate> b = CandidateSelector.select(catalog, p, 42L, new ArrayList<>());

        assertThat(a).hasSize(150).isEqualTo(b);
        assertThat(a).noneMatch(c -> c.difficulty() == Problem.Difficulty.MEDIUM);
        long hard = a.stream().filter(c -> c.difficulty() == Problem.Difficulty.HARD).count();
        assertThat(hard).isBetween(110L, 115L);
    }
}
