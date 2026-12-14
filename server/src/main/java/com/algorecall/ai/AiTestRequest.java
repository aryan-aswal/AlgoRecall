package com.algorecall.ai;

import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Optional body for POST /api/ai/test, so a key can be tested before saving. Every field is optional;
 * missing ones fall back to the saved settings (see {@link AiStudyPlanService#testConnection}).
 * {@link #toString()} never includes the key.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AiTestRequest {

    @Size(max = 20, message = "AI provider must be at most 20 characters")
    private String provider;

    @Size(max = 512, message = "AI API key must be at most 512 characters")
    private String apiKey;

    @Size(max = 100, message = "AI model must be at most 100 characters")
    private String model;

    @Size(max = 300, message = "AI base URL must be at most 300 characters")
    private String baseUrl;

    /** Claude Code CLI path override ("claude-code" provider only); "" = auto-detect. */
    @Size(max = 500, message = "Claude Code path must be at most 500 characters")
    private String cliPath;

    boolean isEmpty() {
        return provider == null && apiKey == null && model == null && baseUrl == null && cliPath == null;
    }

    @Override
    public String toString() {
        return "AiTestRequest[provider=" + provider + ", model=" + model + ", baseUrl=" + baseUrl
                + ", cliPath=" + cliPath + ", apiKey=" + (apiKey == null ? "none" : "***") + "]";
    }
}
