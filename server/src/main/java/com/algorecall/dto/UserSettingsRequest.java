package com.algorecall.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UserSettingsRequest {

    private Boolean pushNotifications;
    private Boolean calendarSync;
    private Boolean darkMode;

    @Min(value = 5, message = "New problem duration must be between 5 and 240 minutes")
    @Max(value = 240, message = "New problem duration must be between 5 and 240 minutes")
    private Integer newProblemDuration;

    @Min(value = 5, message = "Revision duration must be between 5 and 240 minutes")
    @Max(value = 240, message = "Revision duration must be between 5 and 240 minutes")
    private Integer revisionDuration;

    @Size(max = 20, message = "Phone number must be at most 20 characters")
    private String phoneNumber;

    /** "gemini" | "openai" | "claude"; "" resets to the default; null = unchanged. */
    @Size(max = 20, message = "AI provider must be at most 20 characters")
    private String aiProvider;

    /** Write-only. "" clears the stored key; null = unchanged. */
    @Size(max = 512, message = "AI API key must be at most 512 characters")
    private String aiApiKey;

    /** "" resets to the provider default; null = unchanged. */
    @Size(max = 100, message = "AI model must be at most 100 characters")
    private String aiModel;

    /** Base URL override for any provider (proxies, mocks, OpenAI-compatible services); "" resets to the default; null = unchanged. */
    @Size(max = 300, message = "AI base URL must be at most 300 characters")
    private String aiBaseUrl;

    /** Claude Code CLI path override (absolute); "" clears it (auto-detect); null = unchanged. */
    @Size(max = 500, message = "Claude Code path must be at most 500 characters")
    private String aiCliPath;
}
