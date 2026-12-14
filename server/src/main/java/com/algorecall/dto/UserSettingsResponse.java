package com.algorecall.dto;

import lombok.*;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UserSettingsResponse {

    private String username;
    private String email;
    private String phoneNumber;
    private boolean pushNotifications;
    private boolean calendarSync;
    private boolean darkMode;
    private int newProblemDuration;
    private int revisionDuration;
    private boolean googleCalendarConnected;

    /** Effective provider ("gemini" | "openai" | "claude" | "claude-code"). */
    private String aiProvider;
    /** Effective model (provider default when not set). */
    private String aiModel;
    /** Custom base URL override; null when the provider's default endpoint is used. */
    private String aiBaseUrl;
    /**
     * True when an API key is stored — or, for "claude-code", when the Claude Code CLI is found and runs.
     * The key itself is never returned.
     */
    private boolean aiConfigured;
    /** "…" + last 4 characters of the stored key, or null when no key is stored. */
    private String aiKeyHint;
    /** Claude Code CLI path override; null when the CLI is auto-detected. */
    private String aiCliPath;
}
