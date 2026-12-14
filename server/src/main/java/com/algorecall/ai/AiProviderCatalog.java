package com.algorecall.ai;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * Static catalog of supported AI providers and suggested models, served by GET /api/ai/providers
 * so the settings UI can render provider/model pickers. Any model id is still accepted in settings.
 */
public final class AiProviderCatalog {

    private AiProviderCatalog() {
    }

    public record Model(String id, String label, String description) {
    }

    /** {@code requiresKey} is false only for Claude Code, which uses the local CLI's sign-in. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Provider(String id, String name, String defaultModel, List<Model> models,
                           String keyUrl, String keyPrefix, String defaultBaseUrl, String note, boolean requiresKey) {
    }

    public static final List<Provider> PROVIDERS = List.of(
            new Provider(AiSettings.PROVIDER_CLAUDE, "Anthropic Claude", AiSettings.DEFAULT_CLAUDE_MODEL,
                    List.of(
                            new Model("claude-opus-5-5", "Claude Opus 5.5", "Most capable"),
                            new Model("claude-sonnet-5-5", "Claude Sonnet 5.5", "Fast and capable"),
                            new Model("claude-haiku-4-5", "Claude Haiku 4.5", "Fastest, lowest cost")),
                    "https://console.anthropic.com/settings/keys", "sk-ant-",
                    AiSettings.DEFAULT_CLAUDE_BASE_URL, null, true),
            new Provider(AiSettings.PROVIDER_CLAUDE_CODE, "Claude Code", AiSettings.DEFAULT_CLAUDE_CODE_MODEL,
                    // Aliases accepted by `claude --model`; they track the latest model of each tier.
                    List.of(
                            new Model("sonnet", "Sonnet", "Balanced speed and quality"),
                            new Model("opus", "Opus", "Most capable, slower"),
                            new Model("haiku", "Haiku", "Fastest")),
                    "https://docs.claude.com/en/docs/claude-code/overview", null, null,
                    "Uses your Claude Code sign-in (Claude subscription) \u2014 no API key needed", false),
            new Provider(AiSettings.PROVIDER_OPENAI, "OpenAI", AiSettings.DEFAULT_OPENAI_MODEL,
                    List.of(
                            new Model("gpt-4o-mini", "GPT-4o mini", "Fast and affordable"),
                            new Model("gpt-4o", "GPT-4o", "More capable"),
                            new Model("gpt-4.1-mini", "GPT-4.1 mini", "Fast, long context")),
                    "https://platform.openai.com/api-keys", "sk-",
                    AiSettings.DEFAULT_OPENAI_BASE_URL,
                    "Also works with OpenAI-compatible services (OpenRouter, Groq, local Ollama) via a custom base URL", true),
            new Provider(AiSettings.PROVIDER_GEMINI, "Google Gemini", AiSettings.DEFAULT_GEMINI_MODEL,
                    List.of(
                            new Model("gemini-flash-latest", "Gemini Flash (latest)", "Fast and affordable; always the current Flash model"),
                            new Model("gemini-pro-latest", "Gemini Pro (latest)", "Most capable; always the current Pro model"),
                            new Model("gemini-3.5-flash", "Gemini 3.5 Flash", "Pinned version"),
                            new Model("gemini-3.5-flash-lite", "Gemini 3.5 Flash-Lite", "Fastest, lowest cost")),
                    // Google issues keys in more than one format (AIza…, AQ.…), so don't hint a prefix.
                    "https://aistudio.google.com/apikey", null,
                    AiSettings.DEFAULT_GEMINI_BASE_URL, null, true));
}
