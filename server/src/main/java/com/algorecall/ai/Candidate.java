package com.algorecall.ai;

import com.algorecall.model.Problem;

/** Compact, detached view of a catalog problem offered to the LLM. */
public record Candidate(long id, String title, Problem.Difficulty difficulty, String platform, String tags) {

    public static Candidate of(Problem p) {
        return new Candidate(p.getId(), p.getTitle(), p.getDifficulty(), p.getPlatform(), p.getTopicTags());
    }

    /** id|title|difficulty|platform|tags */
    public String toPromptLine() {
        return id + "|" + clean(title) + "|" + (difficulty == null ? "?" : difficulty.name()) + "|"
                + (platform == null ? "?" : platform) + "|" + (tags == null ? "" : clean(tags).replace(", ", ","));
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('|', '/').replace('\n', ' ').trim();
    }
}
