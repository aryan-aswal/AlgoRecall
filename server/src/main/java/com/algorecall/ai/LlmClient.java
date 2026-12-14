package com.algorecall.ai;

import com.algorecall.exception.BadRequestException;
import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.PermissionDeniedException;
import com.anthropic.errors.RateLimitException;
import com.anthropic.errors.UnauthorizedException;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StopReason;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestTemplate;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

/**
 * Minimal JSON-mode chat client for Gemini, OpenAI-compatible endpoints, Anthropic Claude and the
 * locally installed Claude Code CLI ({@link ClaudeCodeCli}).
 * <p>
 * Gemini/OpenAI use their own {@link RestTemplate} (not the shared bean) because LLM calls need a long
 * read timeout; Claude goes through the official Anthropic Java SDK.
 * The API key is only ever placed in request headers — never logged or included in error messages.
 */
@Component
@Slf4j
public class LlmClient {

    static final double TEMPERATURE = 0.4;
    static final long CLAUDE_MAX_TOKENS = 16000L;
    static final Duration CLAUDE_TIMEOUT = Duration.ofSeconds(180);
    static final String CLAUDE_JSON_SUFFIX = "\n\nRespond with the JSON only: no prose before or after it and no markdown code fences.";
    private static final int MAX_ERROR_DETAIL = 300;

    /** How much reasoning the request deserves. Only Claude uses it (mapped to output_config.effort). */
    public enum Effort { LOW, MEDIUM }

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final ClaudeCodeCli claudeCodeCli;
    /** SDK retries (408/409/429/5xx/connection errors). Package-private so tests can disable them. */
    int claudeMaxRetries = 2;

    @Autowired
    public LlmClient(RestTemplateBuilder builder, ObjectMapper objectMapper, ClaudeCodeCli claudeCodeCli) {
        this(builder.connectTimeout(Duration.ofSeconds(10)).readTimeout(Duration.ofSeconds(180)).build(), objectMapper,
                claudeCodeCli);
    }

    LlmClient(RestTemplate restTemplate, ObjectMapper objectMapper) {
        this(restTemplate, objectMapper, new ClaudeCodeCli(objectMapper));
    }

    LlmClient(RestTemplate restTemplate, ObjectMapper objectMapper, ClaudeCodeCli claudeCodeCli) {
        this.restTemplate = restTemplate;
        this.objectMapper = objectMapper;
        this.claudeCodeCli = claudeCodeCli;
    }

    /**
     * Sends a system + user prompt and returns the model's reply parsed as JSON.
     *
     * @throws BadRequestException with a user-presentable message on any failure
     */
    public JsonNode completeJson(AiSettings settings, String systemPrompt, String userPrompt) {
        return completeJson(settings, systemPrompt, userPrompt, Effort.MEDIUM);
    }

    /** As {@link #completeJson(AiSettings, String, String)}, with a reasoning-effort hint. */
    public JsonNode completeJson(AiSettings settings, String systemPrompt, String userPrompt, Effort effort) {
        if (settings == null || !settings.configured()) {
            throw new BadRequestException("Set up an AI provider in Settings first");
        }
        String text = switch (settings.provider()) {
            case AiSettings.PROVIDER_OPENAI -> callOpenAi(settings, systemPrompt, userPrompt);
            case AiSettings.PROVIDER_CLAUDE -> callClaude(settings, systemPrompt, userPrompt,
                    effort == null ? Effort.MEDIUM : effort);
            // Claude Code has its own effort handling; the hint is ignored.
            case AiSettings.PROVIDER_CLAUDE_CODE -> callClaudeCode(settings, systemPrompt, userPrompt);
            default -> callGeminiWithLowThinking(settings, systemPrompt, userPrompt);
        };
        return parseJson(text);
    }

    // ─── Claude Code CLI ────────────────────────────────────────────

    private String callClaudeCode(AiSettings s, String systemPrompt, String userPrompt) {
        ClaudeCodeCli.Status status = claudeCodeCli.detect(s.cliPath());
        if (!status.found()) {
            throw new BadRequestException(status.error() != null ? status.error() : ClaudeCodeCli.NOT_FOUND);
        }
        return claudeCodeCli.complete(status.path(), s.model(), systemPrompt + CLAUDE_JSON_SUFFIX, userPrompt);
    }

    // ─── Anthropic Claude (official SDK) ────────────────────────────

    private String callClaude(AiSettings s, String systemPrompt, String userPrompt, Effort effort) {
        MessageCreateParams params = MessageCreateParams.builder()
                .model(s.model())
                .maxTokens(CLAUDE_MAX_TOKENS)
                .system(systemPrompt + CLAUDE_JSON_SUFFIX)
                .addUserMessage(userPrompt)
                .outputConfig(OutputConfig.builder()
                        .effort(effort == Effort.LOW ? OutputConfig.Effort.LOW : OutputConfig.Effort.MEDIUM)
                        .build())
                .build();

        // Built per request: the key/base URL come from user settings and may change at any time.
        AnthropicClient client = AnthropicOkHttpClient.builder()
                .apiKey(s.apiKey())
                .baseUrl(s.baseUrl())
                .timeout(CLAUDE_TIMEOUT)
                .maxRetries(claudeMaxRetries)
                .build();
        Message response;
        try {
            response = client.messages().create(params);
        } catch (RuntimeException e) {
            throw mapClaudeError(e, s);
        } finally {
            client.close();
        }

        StopReason stop = response.stopReason().orElse(null);
        if (StopReason.REFUSAL.equals(stop)) {
            log.info("Claude declined an AI request (model {})", s.model());
            throw new BadRequestException("Claude declined this request — try rephrasing it");
        }
        if (StopReason.MAX_TOKENS.equals(stop)) {
            throw new BadRequestException("The AI response was cut off before it finished — try a smaller plan");
        }
        String text = response.content().stream()
                .flatMap(b -> b.text().stream())
                .map(t -> t.text())
                .collect(java.util.stream.Collectors.joining());
        if (text.isBlank()) {
            throw new BadRequestException("The AI provider returned an empty response");
        }
        return text;
    }

    /** Maps SDK exceptions (most specific first) to user-presentable errors. Never includes the key. */
    BadRequestException mapClaudeError(RuntimeException e, AiSettings s) {
        if (e instanceof BadRequestException bre) return bre;
        if (e instanceof UnauthorizedException || e instanceof PermissionDeniedException) {
            log.warn("AI provider claude rejected the API key (HTTP {})", ((AnthropicServiceException) e).statusCode());
            return new BadRequestException("The AI provider rejected the API key");
        }
        if (e instanceof RateLimitException) {
            log.warn("AI provider claude is rate-limiting requests");
            return new BadRequestException("The AI provider is rate-limiting requests — try again shortly");
        }
        if (e instanceof com.anthropic.errors.NotFoundException) {
            log.warn("AI provider claude returned 404 for model {}", s.model());
            return new BadRequestException("The AI provider doesn't recognize the model \"" + s.model()
                    + "\" (or the endpoint URL is wrong) — pick another model in Settings → AI Planning");
        }
        if (e instanceof AnthropicServiceException se) {
            int status = se.statusCode();
            String detail = claudeErrorDetail(se);
            log.warn("AI provider claude returned HTTP {}: {}", status, detail);
            return new BadRequestException("The AI provider returned an error (HTTP " + status + ")"
                    + (detail.isEmpty() ? "" : ": " + detail));
        }
        if (e instanceof AnthropicIoException) {
            log.warn("AI provider claude request failed: {}", e.getMessage());
            if (hasCause(e, SocketTimeoutException.class) || hasCause(e, java.io.InterruptedIOException.class)) {
                return new BadRequestException("The AI provider took too long to respond — try again, or pick a faster model");
            }
            if (hasCause(e, UnknownHostException.class) || hasCause(e, ConnectException.class)) {
                return new BadRequestException("Couldn't reach the AI provider — check your internet connection"
                        + (s.customBaseUrl() != null ? " and the base URL" : ""));
            }
            return new BadRequestException("Couldn't reach the AI provider — check your connection and try again");
        }
        log.warn("AI provider claude request failed: {}", e.getClass().getSimpleName());
        return new BadRequestException("The AI request failed — try again");
    }

    private String claudeErrorDetail(AnthropicServiceException e) {
        String msg;
        try {
            msg = extractErrorMessage(e.body() == null ? null : objectMapper.writeValueAsString(e.body()));
        } catch (Exception ignored) {
            msg = "";
        }
        return msg == null ? "" : msg;
    }

    // ─── Gemini ─────────────────────────────────────────────────────

    /**
     * Current Gemini models think at length by default (over a minute for a scheduling prompt), so ask
     * for low thinking; older models that don't support thinkingLevel reject it, so retry without.
     */
    private String callGeminiWithLowThinking(AiSettings s, String systemPrompt, String userPrompt) {
        try {
            return callGemini(s, systemPrompt, userPrompt, true);
        } catch (BadRequestException e) {
            String msg = e.getMessage() == null ? "" : e.getMessage().toLowerCase(Locale.ROOT);
            if (msg.contains("http 400") && msg.contains("think")) {
                log.info("Gemini model {} doesn't accept thinkingLevel; retrying without it", s.model());
                return callGemini(s, systemPrompt, userPrompt, false);
            }
            throw e;
        }
    }

    private String callGemini(AiSettings s, String systemPrompt, String userPrompt, boolean lowThinking) {
        ObjectNode body = objectMapper.createObjectNode();
        body.putObject("systemInstruction").putArray("parts").addObject().put("text", systemPrompt);
        ObjectNode content = body.putArray("contents").addObject();
        content.put("role", "user");
        content.putArray("parts").addObject().put("text", userPrompt);
        ObjectNode gen = body.putObject("generationConfig");
        gen.put("responseMimeType", "application/json");
        gen.put("temperature", TEMPERATURE);
        if (lowThinking) gen.putObject("thinkingConfig").put("thinkingLevel", "low");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("x-goog-api-key", s.apiKey());

        URI uri = URI.create(s.baseUrl() + "/models/" + encodePathSegment(s.model()) + ":generateContent");
        JsonNode response = post(uri, headers, body, s);

        JsonNode candidates = response.path("candidates");
        if (!candidates.isArray() || candidates.isEmpty()) {
            String block = response.path("promptFeedback").path("blockReason").asText("");
            throw new BadRequestException(block.isEmpty()
                    ? "The AI provider returned an empty response"
                    : "The AI provider blocked the request (" + block + ")");
        }
        StringBuilder sb = new StringBuilder();
        for (JsonNode part : candidates.get(0).path("content").path("parts")) {
            if (part.path("thought").asBoolean(false)) continue;
            sb.append(part.path("text").asText(""));
        }
        if (sb.toString().isBlank()) {
            String finish = candidates.get(0).path("finishReason").asText("");
            throw new BadRequestException("The AI provider returned an empty response"
                    + (finish.isEmpty() ? "" : " (" + finish + ")"));
        }
        return sb.toString();
    }

    // ─── OpenAI-compatible ──────────────────────────────────────────

    private String callOpenAi(AiSettings s, String systemPrompt, String userPrompt) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", s.model());
        ArrayNode messages = body.putArray("messages");
        messages.addObject().put("role", "system").put("content", systemPrompt);
        messages.addObject().put("role", "user").put("content", userPrompt);
        body.put("temperature", TEMPERATURE);
        body.putObject("response_format").put("type", "json_object");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(s.apiKey());

        URI uri = URI.create(s.baseUrl() + "/chat/completions");
        JsonNode response;
        try {
            response = postRaw(uri, headers, body);
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            String err = e.getResponseBodyAsString(StandardCharsets.UTF_8);
            if ((status == 400 || status == 422) && err != null && err.toLowerCase(Locale.ROOT).contains("response_format")) {
                log.info("AI endpoint rejected response_format; retrying without it");
                body.remove("response_format");
                response = post(uri, headers, body, s);
            } else {
                throw mapHttpError(e, s);
            }
        } catch (RestClientException e) {
            throw mapTransportError(e, s);
        }

        JsonNode choices = response.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            throw new BadRequestException("The AI provider returned an empty response");
        }
        String content = choices.get(0).path("message").path("content").asText("");
        if (content.isBlank()) {
            throw new BadRequestException("The AI provider returned an empty response");
        }
        return content;
    }

    // ─── HTTP plumbing ──────────────────────────────────────────────

    private JsonNode post(URI uri, HttpHeaders headers, JsonNode body, AiSettings s) {
        try {
            return postRaw(uri, headers, body);
        } catch (RestClientResponseException e) {
            throw mapHttpError(e, s);
        } catch (RestClientException e) {
            throw mapTransportError(e, s);
        }
    }

    private JsonNode postRaw(URI uri, HttpHeaders headers, JsonNode body) {
        ResponseEntity<String> response = restTemplate.exchange(uri, HttpMethod.POST,
                new HttpEntity<>(body.toString(), headers), String.class);
        String raw = response.getBody();
        if (raw == null || raw.isBlank()) {
            throw new BadRequestException("The AI provider returned an empty response");
        }
        try {
            return objectMapper.readTree(raw);
        } catch (Exception e) {
            throw new BadRequestException("The AI provider returned an unreadable response");
        }
    }

    BadRequestException mapHttpError(RestClientResponseException e, AiSettings s) {
        int status = e.getStatusCode().value();
        String body = e.getResponseBodyAsString(StandardCharsets.UTF_8);
        String detail = extractErrorMessage(body);
        log.warn("AI provider {} returned HTTP {}: {}", s.provider(), status, detail);
        String lower = body == null ? "" : body.toLowerCase(Locale.ROOT);
        if (status == 401 || status == 403 || lower.contains("api_key_invalid") || lower.contains("api key not valid")) {
            return new BadRequestException("The AI provider rejected the API key");
        }
        if (status == 429) {
            return new BadRequestException("The AI provider is rate-limiting requests — try again shortly");
        }
        if (status == 404) {
            // Pass on the provider's explanation, e.g. "This model ... is no longer available to new users".
            return new BadRequestException("The model \"" + s.model() + "\" isn't available"
                    + (detail.isEmpty() ? " (or the endpoint URL is wrong)" : ": " + detail)
                    + " — pick another model in Settings → AI Planning");
        }
        return new BadRequestException("The AI provider returned an error (HTTP " + status + ")"
                + (detail.isEmpty() ? "" : ": " + detail));
    }

    BadRequestException mapTransportError(RestClientException e, AiSettings s) {
        // URLs never carry the key (it is sent in a header), so the message is safe to log.
        log.warn("AI provider {} request failed: {}", s.provider(), e.getMessage());
        if (e instanceof ResourceAccessException) {
            if (hasCause(e, SocketTimeoutException.class) || hasCause(e, HttpTimeoutException.class)) {
                return new BadRequestException("The AI provider took too long to respond — try again, or pick a faster model");
            }
            if (hasCause(e, UnknownHostException.class) || hasCause(e, ConnectException.class)) {
                return new BadRequestException("Couldn't reach the AI provider — check your internet connection"
                        + (s.customBaseUrl() != null || AiSettings.PROVIDER_OPENAI.equals(s.provider()) ? " and the base URL" : ""));
            }
            return new BadRequestException("Couldn't reach the AI provider — check your connection and try again");
        }
        return new BadRequestException("The AI request failed — try again");
    }

    private static boolean hasCause(Throwable t, Class<? extends Throwable> type) {
        for (Throwable c = t; c != null; c = c.getCause() == c ? null : c.getCause()) {
            if (type.isInstance(c)) return true;
        }
        return false;
    }

    private String extractErrorMessage(String body) {
        if (body == null || body.isBlank()) return "";
        String msg;
        try {
            JsonNode node = objectMapper.readTree(body);
            JsonNode err = node.path("error");
            if (err.isTextual()) msg = err.asText();
            else if (err.has("message")) msg = err.path("message").asText();
            else if (node.has("message")) msg = node.path("message").asText();
            else msg = body;
        } catch (Exception ex) {
            msg = body;
        }
        msg = msg.replaceAll("\\s+", " ").trim();
        return msg.length() > MAX_ERROR_DETAIL ? msg.substring(0, MAX_ERROR_DETAIL) + "…" : msg;
    }

    private static String encodePathSegment(String s) {
        return java.net.URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    // ─── JSON extraction ────────────────────────────────────────────

    /** Parses model output as JSON, stripping ```json fences and surrounding prose if present. */
    JsonNode parseJson(String text) {
        String t = stripFences(text);
        try {
            return objectMapper.readTree(t);
        } catch (Exception ignored) {
            // fall through
        }
        for (String[] pair : List.of(new String[]{"{", "}"}, new String[]{"[", "]"})) {
            int start = t.indexOf(pair[0]);
            int end = t.lastIndexOf(pair[1]);
            if (start >= 0 && end > start) {
                try {
                    return objectMapper.readTree(t.substring(start, end + 1));
                } catch (Exception ignored) {
                    // try next
                }
            }
        }
        throw new BadRequestException("The AI returned a response that wasn't valid JSON — try again");
    }

    static String stripFences(String text) {
        String t = text == null ? "" : text.trim();
        if (t.startsWith("```")) {
            int nl = t.indexOf('\n');
            t = nl >= 0 ? t.substring(nl + 1) : t.substring(3);
            int close = t.lastIndexOf("```");
            if (close >= 0) t = t.substring(0, close);
        }
        return t.trim();
    }
}
