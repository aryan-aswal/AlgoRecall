package com.algorecall.problems;

import com.algorecall.dto.ProblemResponse;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Request/response shapes of the problem detail page. */
public final class ProblemDetailDtos {

    private ProblemDetailDtos() {
    }

    /** Problem statement and metadata as published by the site. {@code html} is the site's HTML, unsanitized. */
    public record Content(
            String source,
            String number,
            String title,
            String difficulty,
            String html,
            List<String> topics,
            List<String> companies,
            List<String> hints,
            Stats stats,
            List<Similar> similar,
            List<Snippet> snippets,
            List<String> exampleTestcases,
            String inputFormat,
            String constraints,
            String expectedTime,
            String expectedSpace,
            Integer minutesToSolve,
            List<String> articles,
            String problemType,
            boolean paidOnly,
            String author) {
    }

    public record Stats(Long likes, Long dislikes, String accepted, String submissions, String acceptanceRate) {
    }

    /** {@code problemId} is set when the problem is in the AlgoRecall catalog. */
    public record Similar(String title, String slug, String difficulty, String url, Long problemId) {
    }

    public record Snippet(String lang, String langSlug, String code) {
    }

    /** One of the user's scheduled attempts of this problem. */
    public record ScheduleItem(Long id, int revisionNumber, LocalDate scheduledDate, String status,
                               LocalDate completedAt, String planName) {
    }

    /**
     * {@code content} is null when it was never fetched and the site could not be reached
     * ({@code contentError} says why). {@code stale} means a saved copy is shown because a refresh failed.
     */
    public record Detail(ProblemResponse problem, Content content, LocalDateTime fetchedAt, boolean stale,
                         String contentError, List<ScheduleItem> schedule) {
    }

    public record Note(String content, LocalDateTime updatedAt) {
    }

    public record NoteRequest(@Size(max = 200_000, message = "Notes are too long") String content) {
    }

    /**
     * What the user tells the AI: their approach in their own words, optionally with code.
     * {@code languages} are the languages to write the code in (C++ when empty).
     */
    public record GenerateRequest(
            @Size(max = 20_000, message = "The explanation is too long") String explanation,
            @Size(max = 6, message = "Pick at most 6 languages") List<@Size(max = 40) String> languages,
            @Size(max = 200_000, message = "Notes are too long") String currentNotes) {
    }

    public record GenerateResponse(String markdown) {
    }
}
