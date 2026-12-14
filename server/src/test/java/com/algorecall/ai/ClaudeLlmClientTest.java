package com.algorecall.ai;

import com.algorecall.exception.BadRequestException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.*;

/** Exercises the Claude path through the real Anthropic SDK against a local fake server. */
class ClaudeLlmClientTest {

    private HttpServer server;
    private String baseUrl;
    private LlmClient client;
    private final ObjectMapper om = new ObjectMapper();

    private final AtomicReference<Integer> status = new AtomicReference<>(200);
    private final AtomicReference<String> responseBody = new AtomicReference<>("");
    private final AtomicReference<String> lastPath = new AtomicReference<>();
    private final AtomicReference<String> lastApiKey = new AtomicReference<>();
    private final AtomicReference<String> lastRequest = new AtomicReference<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            lastPath.set(exchange.getRequestURI().getPath());
            lastApiKey.set(exchange.getRequestHeaders().getFirst("x-api-key"));
            lastRequest.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = responseBody.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status.get(), out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        client = new LlmClient(new RestTemplate(), om);
        client.claudeMaxRetries = 0;
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    private AiSettings settings(String model) {
        return AiSettings.of("claude", "sk-ant-test-key", model, baseUrl + "/");
    }

    private static String message(String text, String stopReason) {
        return """
                {"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-5",
                 "content":[{"type":"text","text":%s}],
                 "stop_reason":"%s","stop_sequence":null,
                 "usage":{"input_tokens":5,"output_tokens":7}}""".formatted(quote(text), stopReason);
    }

    private static String quote(String s) {
        try {
            return new ObjectMapper().writeValueAsString(s);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String error(String type, String msg) {
        return "{\"type\":\"error\",\"error\":{\"type\":\"" + type + "\",\"message\":\"" + msg + "\"}}";
    }

    @Test
    void sendsExpectedRequest_andParsesFencedJson() throws Exception {
        responseBody.set(message("```json\n{\"a\": 1}\n```", "end_turn"));

        JsonNode out = client.completeJson(settings(null), "SYS", "USER", LlmClient.Effort.LOW);

        assertThat(out.get("a").asInt()).isEqualTo(1);
        assertThat(lastPath.get()).isEqualTo("/v1/messages");
        assertThat(lastApiKey.get()).isEqualTo("sk-ant-test-key");
        JsonNode req = om.readTree(lastRequest.get());
        assertThat(req.get("model").asText()).isEqualTo("claude-opus-5-5");
        assertThat(req.get("max_tokens").asLong()).isEqualTo(16000L);
        assertThat(req.get("output_config").get("effort").asText()).isEqualTo("low");
        assertThat(req.has("temperature")).isFalse();
        assertThat(req.has("thinking")).isFalse();
        String system = req.get("system").isTextual() ? req.get("system").asText() : req.get("system").toString();
        assertThat(system).startsWith("SYS").contains("JSON only");
        assertThat(req.get("messages").get(0).get("role").asText()).isEqualTo("user");
        assertThat(req.get("messages").get(0).toString()).contains("USER");
    }

    @Test
    void defaultEffortIsMedium_andCustomModelIsSent() throws Exception {
        responseBody.set(message("{\"ok\":true}", "end_turn"));

        client.completeJson(settings("claude-haiku-4-5"), "S", "U");

        JsonNode req = om.readTree(lastRequest.get());
        assertThat(req.get("model").asText()).isEqualTo("claude-haiku-4-5");
        assertThat(req.get("output_config").get("effort").asText()).isEqualTo("medium");
    }

    @Test
    void refusal_isReported() {
        responseBody.set(message("", "refusal"));
        assertThatThrownBy(() -> client.completeJson(settings(null), "S", "U"))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Claude declined this request — try rephrasing it");
    }

    @Test
    void maxTokens_isReportedAsCutOff() {
        responseBody.set(message("{\"a\": [1, 2", "max_tokens"));
        assertThatThrownBy(() -> client.completeJson(settings(null), "S", "U"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("cut off");
    }

    @Test
    void mapsSdkErrors() {
        status.set(401);
        responseBody.set(error("authentication_error", "invalid x-api-key"));
        assertThatThrownBy(() -> client.completeJson(settings(null), "S", "U"))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("The AI provider rejected the API key")
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("sk-ant-test-key"));

        status.set(403);
        responseBody.set(error("permission_error", "nope"));
        assertThatThrownBy(() -> client.completeJson(settings(null), "S", "U"))
                .hasMessage("The AI provider rejected the API key");

        status.set(429);
        responseBody.set(error("rate_limit_error", "slow down"));
        assertThatThrownBy(() -> client.completeJson(settings(null), "S", "U"))
                .hasMessage("The AI provider is rate-limiting requests — try again shortly");

        status.set(404);
        responseBody.set(error("not_found_error", "model: claude-nope"));
        assertThatThrownBy(() -> client.completeJson(settings("claude-nope"), "S", "U"))
                .hasMessageContaining("doesn't recognize the model \"claude-nope\"");

        status.set(400);
        responseBody.set(error("invalid_request_error", "bad things"));
        assertThatThrownBy(() -> client.completeJson(settings(null), "S", "U"))
                .hasMessageContaining("HTTP 400")
                .hasMessageContaining("bad things");
    }

    @Test
    void unreachableHost_isReported() {
        server.stop(0);
        assertThatThrownBy(() -> client.completeJson(settings(null), "S", "U"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Couldn't reach the AI provider");
    }
}
