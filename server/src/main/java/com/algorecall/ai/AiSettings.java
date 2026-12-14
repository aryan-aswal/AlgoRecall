package com.algorecall.ai;

import com.algorecall.exception.BadRequestException;
import com.algorecall.model.UserPreference;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Effective AI provider configuration for a user (stored values with defaults applied).
 * {@code cliPath} is the Claude Code CLI path override (null = auto-detect); only the "claude-code"
 * provider uses it, and that provider has no API key or base URL.
 * {@link #toString()} never includes the API key.
 */
public record AiSettings(String provider, String apiKey, String model, String baseUrl, String cliPath) {

    public static final String PROVIDER_GEMINI = "gemini";
    public static final String PROVIDER_OPENAI = "openai";
    public static final String PROVIDER_CLAUDE = "claude";
    /** The locally installed Claude Code CLI ({@code claude -p}), using the user's Claude sign-in. No API key. */
    public static final String PROVIDER_CLAUDE_CODE = "claude-code";
    public static final List<String> PROVIDERS = List.of(PROVIDER_GEMINI, PROVIDER_OPENAI, PROVIDER_CLAUDE, PROVIDER_CLAUDE_CODE);
    public static final String DEFAULT_PROVIDER = PROVIDER_GEMINI;
    public static final String DEFAULT_GEMINI_MODEL = "gemini-flash-latest";
    public static final String DEFAULT_OPENAI_MODEL = "gpt-4o-mini";
    public static final String DEFAULT_CLAUDE_MODEL = "claude-opus-5-5";
    /** A Claude Code model alias ("sonnet" | "opus" | "haiku"); full model ids are accepted too. */
    public static final String DEFAULT_CLAUDE_CODE_MODEL = "sonnet";
    public static final int MAX_CLI_PATH_LENGTH = 500;
    public static final String DEFAULT_GEMINI_BASE_URL = "https://generativelanguage.googleapis.com/v1beta";
    public static final String DEFAULT_OPENAI_BASE_URL = "https://api.openai.com/v1";
    public static final String DEFAULT_CLAUDE_BASE_URL = "https://api.anthropic.com";

    /** Resolves the effective settings from a (possibly null) preference row. */
    public static AiSettings from(UserPreference pref) {
        if (pref == null) {
            return of(null, null, null, null, null);
        }
        return of(pref.getAiProvider(), pref.getAiApiKey(), pref.getAiModel(), pref.getAiBaseUrl(), pref.getAiCliPath());
    }

    public static AiSettings of(String provider, String apiKey, String model, String baseUrl) {
        return of(provider, apiKey, model, baseUrl, null);
    }

    public static AiSettings of(String provider, String apiKey, String model, String baseUrl, String cliPath) {
        String p = effectiveProvider(provider);
        return new AiSettings(p, blankToNull(apiKey), effectiveModel(p, model), effectiveBaseUrl(p, baseUrl),
                blankToNull(cliPath));
    }

    /** True for the Claude Code CLI provider (no API key; readiness depends on the CLI being installed). */
    public boolean isClaudeCode() {
        return PROVIDER_CLAUDE_CODE.equals(provider);
    }

    /** Whether the provider needs an API key ({@code false} only for Claude Code). */
    public static boolean requiresKey(String provider) {
        return !PROVIDER_CLAUDE_CODE.equals(effectiveProvider(provider));
    }

    public static String effectiveProvider(String provider) {
        String p = blankToNull(provider);
        return p == null ? DEFAULT_PROVIDER : p.toLowerCase(Locale.ROOT);
    }

    public static String effectiveModel(String provider, String model) {
        String m = blankToNull(model);
        if (m != null) return m;
        return switch (effectiveProvider(provider)) {
            case PROVIDER_OPENAI -> DEFAULT_OPENAI_MODEL;
            case PROVIDER_CLAUDE -> DEFAULT_CLAUDE_MODEL;
            case PROVIDER_CLAUDE_CODE -> DEFAULT_CLAUDE_CODE_MODEL;
            default -> DEFAULT_GEMINI_MODEL;
        };
    }

    /** The provider's standard API base URL (no trailing slash); null for Claude Code, which has none. */
    public static String defaultBaseUrl(String provider) {
        return switch (effectiveProvider(provider)) {
            case PROVIDER_OPENAI -> DEFAULT_OPENAI_BASE_URL;
            case PROVIDER_CLAUDE -> DEFAULT_CLAUDE_BASE_URL;
            case PROVIDER_CLAUDE_CODE -> null;
            default -> DEFAULT_GEMINI_BASE_URL;
        };
    }

    /** Effective base URL (override, else the provider default), without trailing slash. Always null for Claude Code. */
    public static String effectiveBaseUrl(String provider, String baseUrl) {
        if (PROVIDER_CLAUDE_CODE.equals(effectiveProvider(provider))) return null;
        String b = blankToNull(baseUrl);
        if (b == null) b = defaultBaseUrl(provider);
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        return b;
    }

    /** The base URL override, or null when the provider default is in effect. */
    public String customBaseUrl() {
        return baseUrl == null || baseUrl.equals(defaultBaseUrl(provider)) ? null : baseUrl;
    }

    /** "…" + the last 4 characters of the key (just "…" for very short keys), or null when no key is set. */
    public String keyHint() {
        if (apiKey == null) return null;
        return apiKey.length() >= 8 ? "\u2026" + apiKey.substring(apiKey.length() - 4) : "\u2026";
    }

    /**
     * Normalizes a provider value submitted in settings: "" → null (default), otherwise must be
     * "gemini", "openai", "claude" or "claude-code" (case-insensitive).
     */
    public static String normalizeProviderInput(String provider) {
        String p = blankToNull(provider);
        if (p == null) return null;
        p = p.toLowerCase(Locale.ROOT);
        if (!PROVIDERS.contains(p)) {
            throw new BadRequestException("AI provider must be \"gemini\", \"openai\", \"claude\" or \"claude-code\"");
        }
        return p;
    }

    /**
     * Normalizes a Claude Code CLI path submitted in settings: "" → null (auto-detect), otherwise an
     * absolute path of at most {@value #MAX_CLI_PATH_LENGTH} characters without control characters.
     */
    public static String normalizeCliPathInput(String cliPath) {
        String c = blankToNull(cliPath);
        if (c == null) return null;
        if (c.length() > MAX_CLI_PATH_LENGTH) {
            throw new BadRequestException("Claude Code path must be at most " + MAX_CLI_PATH_LENGTH + " characters");
        }
        if (c.chars().anyMatch(ch -> ch < 0x20 || ch == 0x7f)) {
            throw new BadRequestException("Claude Code path contains invalid characters");
        }
        boolean absolute;
        try {
            absolute = c.startsWith("/") && Path.of(c).isAbsolute();
        } catch (RuntimeException e) {
            absolute = false;
        }
        if (!absolute) {
            throw new BadRequestException("Claude Code path must be an absolute path, e.g. /opt/homebrew/bin/claude");
        }
        return c;
    }

    /** Normalizes a base URL submitted in settings: "" → null, otherwise must be http(s). */
    public static String normalizeBaseUrlInput(String baseUrl) {
        String b = blankToNull(baseUrl);
        if (b == null) return null;
        String lower = b.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            throw new BadRequestException("AI base URL must start with http:// or https://");
        }
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        return b;
    }

    /**
     * True when the settings can be used for a call as far as stored values go: an API key is set, or the
     * provider is Claude Code (which needs no key — whether its CLI is installed is checked separately
     * by {@link ClaudeCodeCli}).
     */
    public boolean configured() {
        return isClaudeCode() || apiKey != null;
    }

    static String blankToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    @Override
    public String toString() {
        return "AiSettings[provider=" + provider + ", model=" + model + ", baseUrl=" + baseUrl
                + (cliPath == null ? "" : ", cliPath=" + cliPath)
                + ", apiKey=" + (apiKey == null ? "none" : "***") + "]";
    }
}
