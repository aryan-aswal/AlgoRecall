package com.algorecall.profiles;

import com.algorecall.model.Problem;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Normalized slugs used to match catalog problems against what a coding site reports as solved. */
public final class ProblemKeys {

    public static final String LEETCODE = "LEETCODE";
    public static final String GFG = "GFG";

    private static final Pattern PROBLEMS_SEGMENT = Pattern.compile("/problems/([^/?#]+)", Pattern.CASE_INSENSITIVE);

    private ProblemKeys() {
    }

    /** Trimmed, lower-case, without surrounding slashes; null when blank. */
    public static String normalizeSlug(String slug) {
        if (slug == null) return null;
        String s = slug.trim().toLowerCase();
        while (s.startsWith("/")) s = s.substring(1);
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s.isEmpty() ? null : s;
    }

    /** The {@code <slug>} of a ".../problems/<slug>/..." URL (LeetCode and GfG both use this shape). */
    public static String slugFromUrl(String url) {
        if (url == null) return null;
        Matcher m = PROBLEMS_SEGMENT.matcher(url);
        return m.find() ? normalizeSlug(m.group(1)) : null;
    }

    /** Matching key of a catalog problem: its slug, else the slug in its URL. */
    public static String keyOf(Problem problem) {
        if (problem == null) return null;
        String slug = normalizeSlug(problem.getSlug());
        return slug != null ? slug : slugFromUrl(problem.getUrl());
    }

    /** Upper-case platform ("LEETCODE" / "GFG"); null when unsupported. */
    public static String platformOf(Problem problem) {
        if (problem == null || problem.getPlatform() == null) return null;
        String p = problem.getPlatform().trim().toUpperCase();
        return LEETCODE.equals(p) || GFG.equals(p) ? p : null;
    }

    /** Parses a platform request parameter; null when unsupported. */
    public static String parsePlatform(String platform) {
        if (platform == null) return null;
        String p = platform.trim().toUpperCase();
        if (p.equals("GEEKSFORGEEKS")) p = GFG;
        return LEETCODE.equals(p) || GFG.equals(p) ? p : null;
    }
}
