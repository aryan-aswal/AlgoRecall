package com.algorecall.model;

import jakarta.persistence.*;
import lombok.*;

@Entity
@Table(name = "user_preferences")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UserPreference {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private User user;

    /**
     * Email notifications were removed. Kept mapped (NOT NULL column in existing databases); unused.
     */
    @Deprecated
    @Column(nullable = false)
    @Builder.Default
    private Boolean emailNotifications = true;

    /** Show study reminders as macOS notifications. */
    @Column(nullable = false)
    @Builder.Default
    private Boolean pushNotifications = true;

    /**
     * SMS support was removed. The column was created NOT NULL (without a DB default) in existing
     * databases and ddl-auto:update never drops it, so the field stays mapped to keep inserts valid.
     * Always false; not exposed by any endpoint.
     */
    @Deprecated
    @Column(nullable = false)
    @Builder.Default
    private Boolean smsNotifications = false;

    @Column(nullable = false)
    @Builder.Default
    private Boolean calendarSync = false;

    @Column(nullable = false)
    @Builder.Default
    private Boolean darkMode = false;

    @Column(nullable = false)
    @Builder.Default
    private Integer newProblemDuration = 25;

    @Column(nullable = false)
    @Builder.Default
    private Integer revisionDuration = 15;

    /** Firebase push was removed; unused. */
    @Deprecated
    @Column(length = 512)
    private String fcmDeviceToken;

    @Column(length = 1024)
    private String googleRefreshToken;

    /** The user's own Google OAuth client (from their Google Cloud project); null = use the server's, if any. */
    @Column(length = 300)
    private String googleClientId;

    @Column(length = 300)
    private String googleClientSecret;

    /** AI provider for study-plan generation: "gemini" | "openai" | "claude" (null = default "gemini"). */
    @Column(length = 20)
    private String aiProvider;

    /** Provider API key, stored as-is. Never returned by any endpoint and never logged. */
    @Column(length = 512)
    private String aiApiKey;

    @Column(length = 100)
    private String aiModel;

    /** Base URL override for the provider's API (null = the provider's default endpoint). */
    @Column(length = 300)
    private String aiBaseUrl;

    /** Claude Code CLI path override for the "claude-code" provider (null = auto-detect). */
    @Column(length = 500)
    private String aiCliPath;

    // ─── Linked coding profiles (see com.algorecall.profiles) ───────────

    /** Linked LeetCode username (null = not linked). */
    @Column(length = 50)
    private String leetcodeUsername;

    /** Linked GeeksforGeeks handle (null = not linked). */
    @Column(length = 50)
    private String gfgHandle;

    /** Optional LEETCODE_SESSION cookie for the full solved history. Write-only: never returned, never logged. */
    @Column(length = 2048)
    private String leetcodeSession;

    /** Last profile sync (app time zone). */
    private java.time.LocalDateTime profilesLastSyncAt;

    /** Error summary of the last profile sync (null = last sync fully succeeded). */
    @Column(length = 500)
    private String profilesLastSyncError;

    /**
     * GfG problem slugs already solved at the previous sync, newline-separated (null = no baseline yet).
     * Used so problems solved long ago never auto-complete new revisions.
     */
    @Column(columnDefinition = "TEXT")
    private String gfgKnownSolvedSlugs;
}
