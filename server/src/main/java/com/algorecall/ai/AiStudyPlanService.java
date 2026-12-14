package com.algorecall.ai;

import com.algorecall.exception.BadRequestException;
import com.algorecall.model.Problem;
import com.algorecall.model.User;
import com.algorecall.model.UserPreference;
import com.algorecall.repository.ProblemRepository;
import com.algorecall.repository.UserPreferenceRepository;
import com.algorecall.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.*;

/**
 * Generates study-plan JSON (import format) from a free-text request using the user's AI provider.
 * Read-only: never writes to the database. Deliberately not transactional so no DB connection is held
 * while waiting on the LLM.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AiStudyPlanService {

    private static final int MAX_SUMMARY = 600;

    private final LlmClient llmClient;
    private final ClaudeCodeCli claudeCodeCli;
    private final UserRepository userRepository;
    private final UserPreferenceRepository userPreferenceRepository;
    private final ProblemRepository problemRepository;
    private final Clock clock;

    /** Loads the user's effective AI settings. */
    public AiSettings settingsFor(String username) {
        User user = userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));
        UserPreference pref = userPreferenceRepository.findByUserId(user.getId()).orElse(null);
        return AiSettings.from(pref);
    }

    /** Makes a tiny call to verify the configured provider/key/model. */
    public Map<String, Object> testConnection(String username) {
        return testConnection(username, null);
    }

    /**
     * Makes a tiny call to verify provider/key/model/base URL. Fields missing from {@code request}
     * fall back to the saved settings — but only when testing the saved provider; for a different
     * provider the saved key/model/base URL belong to another service, so provider defaults are used
     * (and a key must be supplied).
     */
    public Map<String, Object> testConnection(String username, AiTestRequest request) {
        AiSettings saved = settingsFor(username);
        AiSettings settings = saved;
        if (request != null && !request.isEmpty()) {
            String provider = request.getProvider() != null
                    ? AiSettings.normalizeProviderInput(request.getProvider()) : null;
            String baseUrl = request.getBaseUrl() != null
                    ? AiSettings.normalizeBaseUrlInput(request.getBaseUrl()) : null;
            String effectiveProvider = provider != null ? provider : saved.provider();
            boolean sameProvider = effectiveProvider.equals(saved.provider());
            String key = AiSettings.blankToNull(request.getApiKey());
            if (key == null && sameProvider) key = saved.apiKey();
            String model = AiSettings.blankToNull(request.getModel());
            if (model == null && sameProvider) model = saved.model();
            if (baseUrl == null && request.getBaseUrl() == null && sameProvider) baseUrl = saved.baseUrl();
            // The CLI path isn't tied to a provider's account, so the saved one is a fine fallback.
            String cliPath = request.getCliPath() != null
                    ? AiSettings.normalizeCliPathInput(request.getCliPath()) : saved.cliPath();
            settings = AiSettings.of(effectiveProvider, key, model, baseUrl, cliPath);
        }
        if (!settings.configured()) {
            throw new BadRequestException(settings == saved
                    ? "Set up an AI provider in Settings first"
                    : "Enter an API key to test");
        }
        JsonNode reply = llmClient.completeJson(settings, AiPrompts.TEST_SYSTEM, AiPrompts.TEST_USER, LlmClient.Effort.LOW);
        if (reply == null || !reply.isContainerNode()) {
            throw new BadRequestException("The AI provider replied, but not with JSON — try a different model");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("provider", settings.provider());
        out.put("model", settings.model());
        return out;
    }

    /**
     * Claude Code CLI status for the user's saved path override (or {@code pathOverride} when given,
     * to check a path before saving it).
     */
    public ClaudeCodeCli.Status claudeCodeStatus(String username, String pathOverride, boolean refresh) {
        String path = pathOverride != null
                ? AiSettings.normalizeCliPathInput(pathOverride)
                : settingsFor(username).cliPath();
        return claudeCodeCli.detect(path, refresh);
    }

    public AiStudyPlanResponse generate(String username, AiStudyPlanRequest request) {
        String prompt = request.getPrompt() == null ? "" : request.getPrompt().trim();
        if (prompt.isEmpty()) throw new BadRequestException("Describe the plan you want");
        if (prompt.length() > 4000) throw new BadRequestException("Prompt must be at most 4000 characters");
        LocalDate today = LocalDate.now(clock);
        if (request.getStartDate() != null && request.getStartDate().isBefore(today)) {
            throw new BadRequestException("Start date can't be in the past");
        }
        AiSettings settings = requireConfigured(username);
        List<String> warnings = new ArrayList<>();

        // 1. Extract parameters
        List<String> topics = problemRepository.findDistinctTopics();
        LocalDate promptStart = request.getStartDate() != null ? request.getStartDate() : today;
        JsonNode extracted = llmClient.completeJson(settings, AiPrompts.EXTRACT_SYSTEM,
                AiPrompts.extractUser(prompt, today, promptStart, topics), LlmClient.Effort.LOW);
        PlanParameters params = PlanParameterNormalizer.normalize(extracted, today, request.getStartDate(), topics, warnings);

        // 2. Candidate selection (read-only)
        List<Candidate> catalog = problemRepository.findAll().stream().map(Candidate::of).toList();
        long seed = Objects.hash(prompt, params.startDate());
        List<Candidate> candidates = CandidateSelector.select(catalog, params, seed, warnings);
        if (candidates.isEmpty()) {
            throw new BadRequestException("No problems in the catalog match this request — try broader topics or platforms");
        }
        if (candidates.size() < params.totalProblems()) {
            warnings.add("Only " + candidates.size() + " matching problems are available, so the plan has "
                    + candidates.size() + " instead of " + params.totalProblems() + ".");
            params = params.withTotalProblems(candidates.size(),
                    rescaleTargets(params.difficultyTargets(), candidates.size()));
        }

        // 3. Schedule with the LLM, then validate/top up
        JsonNode scheduleJson = null;
        try {
            scheduleJson = llmClient.completeJson(settings, AiPrompts.SCHEDULE_SYSTEM, AiPrompts.scheduleUser(
                    prompt,
                    candidates.stream().map(Candidate::toPromptLine).toList(),
                    params.totalProblems(),
                    params.problemsPerDay(),
                    params.startDate(),
                    params.endDate(),
                    params.studyDates(),
                    params.restDays(),
                    targetsByName(params.difficultyTargets()),
                    params.topics()), LlmClient.Effort.MEDIUM);
        } catch (BadRequestException e) {
            log.warn("AI scheduling step failed, falling back to automatic scheduling: {}", e.getMessage());
            warnings.add("The AI couldn't build the day-by-day schedule (" + e.getMessage()
                    + "), so problems were scheduled automatically.");
        }
        SortedMap<LocalDate, List<Long>> schedule = ScheduleValidator.validate(scheduleJson, candidates, params, warnings);

        String summary = scheduleJson == null ? null : textOrNull(scheduleJson.get("summary"));
        if (summary == null) summary = defaultSummary(params, schedule);
        if (summary.length() > MAX_SUMMARY) summary = summary.substring(0, MAX_SUMMARY).trim() + "…";

        return new AiStudyPlanResponse(toImportPlan(params, schedule), summary, List.copyOf(new LinkedHashSet<>(warnings)));
    }

    static ImportPlan toImportPlan(PlanParameters p, SortedMap<LocalDate, List<Long>> schedule) {
        List<ImportPlan.Day> days = new ArrayList<>();
        schedule.forEach((date, ids) -> {
            if (!ids.isEmpty()) {
                days.add(new ImportPlan.Day(date.toString(), ids.stream().map(ImportPlan.ProblemRef::new).toList()));
            }
        });
        return new ImportPlan(ImportPlan.FORMAT_VERSION, p.name(), p.description(), p.reminderTime(),
                p.revisionIntervals(), days);
    }

    private AiSettings requireConfigured(String username) {
        AiSettings settings = settingsFor(username);
        if (!settings.configured()) {
            throw new BadRequestException("Set up an AI provider in Settings first");
        }
        return settings;
    }

    private static Map<Problem.Difficulty, Integer> rescaleTargets(Map<Problem.Difficulty, Integer> targets, int total) {
        Map<Problem.Difficulty, Double> weights = new EnumMap<>(Problem.Difficulty.class);
        targets.forEach((k, v) -> weights.put(k, v.doubleValue()));
        return PlanParameterNormalizer.difficultyTargets(weights, total);
    }

    private static Map<String, Integer> targetsByName(Map<Problem.Difficulty, Integer> targets) {
        Map<String, Integer> out = new LinkedHashMap<>();
        targets.forEach((k, v) -> out.put(k.name(), v));
        return out;
    }

    private static String defaultSummary(PlanParameters p, SortedMap<LocalDate, List<Long>> schedule) {
        int count = schedule.values().stream().mapToInt(List::size).sum();
        String topicPart = p.topics().isEmpty() ? "mixed topics" : String.join(", ", p.topics());
        return count + " problems on " + topicPart + " from " + p.startDate() + " to " + p.endDate()
                + ", about " + p.problemsPerDay() + " per study day.";
    }

    private static String textOrNull(JsonNode n) {
        if (n == null || !n.isTextual()) return null;
        String s = n.asText().trim();
        return s.isEmpty() ? null : s;
    }
}
