package com.algorecall.ai;

import com.algorecall.exception.BadRequestException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.net.SocketTimeoutException;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class LlmClientTest {

    private RestTemplate restTemplate;
    private MockRestServiceServer server;
    private LlmClient client;

    @BeforeEach
    void setUp() {
        restTemplate = new RestTemplate();
        server = MockRestServiceServer.bindTo(restTemplate).build();
        client = new LlmClient(restTemplate, new ObjectMapper());
    }

    @Test
    void gemini_sendsExpectedRequest_andParsesFencedJson() {
        AiSettings s = AiSettings.of("gemini", "k123", null, null);
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:generateContent"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-goog-api-key", "k123"))
                .andExpect(jsonPath("$.systemInstruction.parts[0].text").value("SYS"))
                .andExpect(jsonPath("$.contents[0].role").value("user"))
                .andExpect(jsonPath("$.contents[0].parts[0].text").value("USER"))
                .andExpect(jsonPath("$.generationConfig.responseMimeType").value("application/json"))
                .andExpect(jsonPath("$.generationConfig.temperature").value(0.4))
                .andExpect(jsonPath("$.generationConfig.thinkingConfig.thinkingLevel").value("low"))
                .andRespond(withSuccess("""
                        {"candidates":[{"content":{"parts":[{"text":"```json\\n{\\"a\\": "},{"text":"1}\\n```"}]}}]}""",
                        MediaType.APPLICATION_JSON));

        JsonNode out = client.completeJson(s, "SYS", "USER");

        assertThat(out.get("a").asInt()).isEqualTo(1);
        server.verify();
    }

    @Test
    void gemini_retriesWithoutThinkingLevel_whenModelRejectsIt() {
        AiSettings s = AiSettings.of("gemini", "k123", "gemini-old", null);
        String url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-old:generateContent";
        server.expect(requestTo(url))
                .andExpect(jsonPath("$.generationConfig.thinkingConfig.thinkingLevel").value("low"))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":{\"code\":400,\"message\":\"Thinking level is not supported for this model.\"}}"));
        server.expect(requestTo(url))
                .andExpect(jsonPath("$.generationConfig.thinkingConfig").doesNotExist())
                .andRespond(withSuccess("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{\\\"ok\\\":true}\"}]}}]}",
                        MediaType.APPLICATION_JSON));

        JsonNode out = client.completeJson(s, "SYS", "USER");

        assertThat(out.get("ok").asBoolean()).isTrue();
        server.verify();
    }

    @Test
    void gemini_usesCustomBaseUrl() {
        AiSettings s = AiSettings.of("gemini", "k123", "gemini-2.5-pro", "http://localhost:8089/v1beta/");
        server.expect(requestTo("http://localhost:8089/v1beta/models/gemini-2.5-pro:generateContent"))
                .andRespond(withSuccess("{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{}\"}]}}]}",
                        MediaType.APPLICATION_JSON));
        client.completeJson(s, "SYS", "USER");
        server.verify();
    }

    @Test
    void openai_retriesWithoutResponseFormatWhenRejected() {
        AiSettings s = AiSettings.of("openai", "any", "llama3", "http://localhost:11434/v1/");
        server.expect(requestTo("http://localhost:11434/v1/chat/completions"))
                .andExpect(header("Authorization", "Bearer any"))
                .andExpect(jsonPath("$.response_format.type").value("json_object"))
                .andExpect(jsonPath("$.messages[0].role").value("system"))
                .andExpect(jsonPath("$.model").value("llama3"))
                .andRespond(withBadRequest().body("{\"error\":{\"message\":\"response_format is not supported\"}}"));
        server.expect(requestTo("http://localhost:11434/v1/chat/completions"))
                .andExpect(jsonPath("$.response_format").doesNotExist())
                .andRespond(withSuccess("{\"choices\":[{\"message\":{\"content\":\"Sure: {\\\"ok\\\": true}\"}}]}",
                        MediaType.APPLICATION_JSON));

        JsonNode out = client.completeJson(s, "SYS", "USER");

        assertThat(out.get("ok").asBoolean()).isTrue();
        server.verify();
    }

    @Test
    void mapsAuthRateLimitAndTimeoutErrors() {
        AiSettings s = AiSettings.of("openai", "bad", null, null);
        server.expect(requestTo("https://api.openai.com/v1/chat/completions"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("{\"error\":{\"message\":\"Incorrect API key\"}}"));
        assertThatThrownBy(() -> client.completeJson(s, "a", "b"))
                .isInstanceOf(BadRequestException.class).hasMessage("The AI provider rejected the API key");

        server.reset();
        server.expect(requestTo("https://api.openai.com/v1/chat/completions"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        assertThatThrownBy(() -> client.completeJson(s, "a", "b"))
                .hasMessage("The AI provider is rate-limiting requests — try again shortly");

        server.reset();
        server.expect(requestTo("https://api.openai.com/v1/chat/completions"))
                .andRespond(req -> {
                    throw new ResourceAccessException("timeout", new SocketTimeoutException("Read timed out"));
                });
        assertThatThrownBy(() -> client.completeJson(s, "a", "b"))
                .hasMessageContaining("took too long");
    }

    @Test
    void geminiInvalidKeyIn400_isReportedAsRejectedKey() {
        AiSettings s = AiSettings.of(null, "bad", null, null);
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:generateContent"))
                .andRespond(withBadRequest().body("{\"error\":{\"message\":\"API key not valid.\",\"status\":\"INVALID_ARGUMENT\"}}"));
        assertThatThrownBy(() -> client.completeJson(s, "a", "b"))
                .hasMessage("The AI provider rejected the API key");
    }

    @Test
    void notConfigured_throws() {
        assertThatThrownBy(() -> client.completeJson(AiSettings.of("gemini", " ", null, null), "a", "b"))
                .hasMessage("Set up an AI provider in Settings first");
    }

    @Test
    void invalidJson_throws() {
        assertThatThrownBy(() -> client.parseJson("not json at all"))
                .isInstanceOf(BadRequestException.class);
        assertThat(LlmClient.stripFences("```json\n{\"x\":1}\n```")).isEqualTo("{\"x\":1}");
    }

    @Test
    void settings_defaultsPerProvider_andValidation() {
        AiSettings c = AiSettings.of("CLAUDE", "sk-ant-abcdWXYZ", null, null);
        assertThat(c.provider()).isEqualTo("claude");
        assertThat(c.model()).isEqualTo("claude-opus-5-5");
        assertThat(c.baseUrl()).isEqualTo("https://api.anthropic.com");
        assertThat(c.customBaseUrl()).isNull();
        assertThat(c.keyHint()).isEqualTo("\u2026WXYZ");
        assertThat(AiSettings.of("gemini", null, null, null).baseUrl())
                .isEqualTo("https://generativelanguage.googleapis.com/v1beta");
        assertThat(AiSettings.of("gemini", null, null, null).keyHint()).isNull();
        assertThat(AiSettings.of("openai", "k", null, "https://api.openai.com/v1/").customBaseUrl()).isNull();
        assertThat(AiSettings.of("claude", "k", null, "http://proxy:8080").customBaseUrl()).isEqualTo("http://proxy:8080");
        assertThat(AiSettings.normalizeProviderInput("Claude")).isEqualTo("claude");
        assertThatThrownBy(() -> AiSettings.normalizeProviderInput("mistral")).isInstanceOf(BadRequestException.class);
    }

    @Test
    void providerCatalog_listsAllProvidersWithDefaultsInModels() {
        assertThat(AiProviderCatalog.PROVIDERS).extracting(AiProviderCatalog.Provider::id)
                .containsExactly("claude", "claude-code", "openai", "gemini");
        for (AiProviderCatalog.Provider p : AiProviderCatalog.PROVIDERS) {
            assertThat(p.models()).extracting(AiProviderCatalog.Model::id).contains(p.defaultModel());
            assertThat(p.defaultModel()).isEqualTo(AiSettings.effectiveModel(p.id(), null));
            assertThat(p.defaultBaseUrl()).isEqualTo(AiSettings.defaultBaseUrl(p.id()));
        }
        assertThat(AiProviderCatalog.PROVIDERS.get(0).models()).extracting(AiProviderCatalog.Model::id)
                .containsExactly("claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-4-5");
        AiProviderCatalog.Provider cc = AiProviderCatalog.PROVIDERS.get(1);
        assertThat(cc.name()).isEqualTo("Claude Code");
        assertThat(cc.requiresKey()).isFalse();
        assertThat(cc.defaultModel()).isEqualTo("sonnet");
        assertThat(cc.models()).extracting(AiProviderCatalog.Model::id).containsExactly("sonnet", "opus", "haiku");
        assertThat(cc.keyPrefix()).isNull();
        assertThat(cc.defaultBaseUrl()).isNull();
        assertThat(AiProviderCatalog.PROVIDERS).filteredOn(p -> !p.id().equals("claude-code"))
                .allMatch(AiProviderCatalog.Provider::requiresKey);
    }

    @Test
    void claudeCodeSettings_noKeyNoBaseUrl_andCliPathValidation() {
        AiSettings s = AiSettings.of("Claude-Code", null, null, "http://ignored", " /opt/homebrew/bin/claude ");
        assertThat(s.isClaudeCode()).isTrue();
        assertThat(s.configured()).isTrue();
        assertThat(s.model()).isEqualTo("sonnet");
        assertThat(s.baseUrl()).isNull();
        assertThat(s.customBaseUrl()).isNull();
        assertThat(s.cliPath()).isEqualTo("/opt/homebrew/bin/claude");
        assertThat(AiSettings.requiresKey("claude-code")).isFalse();
        assertThat(AiSettings.requiresKey(null)).isTrue();
        assertThat(AiSettings.normalizeProviderInput("CLAUDE-CODE")).isEqualTo("claude-code");

        assertThat(AiSettings.normalizeCliPathInput("")).isNull();
        assertThat(AiSettings.normalizeCliPathInput(" /usr/local/bin/claude ")).isEqualTo("/usr/local/bin/claude");
        assertThatThrownBy(() -> AiSettings.normalizeCliPathInput("claude")).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> AiSettings.normalizeCliPathInput("~/bin/claude")).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> AiSettings.normalizeCliPathInput("/a\nb")).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> AiSettings.normalizeCliPathInput("/" + "a".repeat(500)))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void settingsToString_hidesKey() {
        assertThat(AiSettings.of("openai", "sk-secret", null, null).toString()).doesNotContain("sk-secret");
    }
}
