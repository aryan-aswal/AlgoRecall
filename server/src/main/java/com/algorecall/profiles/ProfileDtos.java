package com.algorecall.profiles;

import com.algorecall.dto.ProblemResponse;
import com.algorecall.dto.StudyPlanResponse;
import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** Request / response bodies of {@code /api/profiles}. */
public final class ProfileDtos {

    private ProfileDtos() {
    }

    // ─── GET / PUT /api/profiles ───

    public record ProfilesResponse(LeetCodeLink leetcode, GfgLink gfg, LocalDateTime lastSyncAt, String lastSyncError) {
    }

    public record LeetCodeLink(String username, boolean sessionSet) {
    }

    public record GfgLink(String handle) {
    }

    /** null = unchanged, "" = clear. */
    public record UpdateProfilesRequest(String leetcodeUsername, String gfgHandle, String leetcodeSession) {
    }

    // ─── GET /api/profiles/stats ───

    public record StatsResponse(LeetCodeStats leetcode, GfgStats gfg, Map<String, String> errors) {
    }

    public record LeetCodeStats(String username, Integer ranking, String avatarUrl, Map<String, Integer> solved,
                                Integer streak, Integer totalActiveDays, List<RecentSolve> recent) {
    }

    public record RecentSolve(String title, String slug, Instant solvedAt) {
    }

    public record GfgStats(String handle, String name, String avatarUrl, Integer score, Map<String, Integer> solved,
                           Integer longestStreak) {
    }

    // ─── POST /api/profiles/sync ───

    public record SyncResponse(List<CompletedRevision> completed, Instant checkedAt, Map<String, String> errors) {
    }

    /** A task that was marked done automatically from a linked profile. */
    public record ActivityItem(Long revisionScheduleId, String title, String platform, Integer revisionNumber,
                               java.time.LocalDate completedAt, String planName, Long planId, String url, String difficulty) {
    }

    public record CompletedRevision(Long revisionScheduleId, String title, String platform, Integer revisionNumber) {
    }

    // ─── GET /api/profiles/history ───

    public record HistoryResponse(String platform, boolean complete, String note, List<HistoryItem> problems,
                                  int unmatched) {
    }

    public record HistoryItem(ProblemResponse problem, Instant solvedAt, boolean inPlan) {
    }

    // ─── POST /api/profiles/import-history ───

    public record ImportHistoryRequest(String platform, List<Long> problemIds, String name,
                                       List<Integer> revisionIntervals, Integer perDay,
                                       @JsonFormat(pattern = "yyyy-MM-dd") LocalDate startDate) {
    }

    public record ImportHistoryResponse(StudyPlanResponse plan, List<Skipped> skipped) {
    }

    public record Skipped(Long problemId, String reason) {
    }
}
