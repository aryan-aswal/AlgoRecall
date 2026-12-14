package com.algorecall.ai;

import com.algorecall.model.Problem;

import java.util.*;

/**
 * Picks a reproducible random sample of catalog problems matching the plan's filters, keeping the
 * requested difficulty proportions. The LLM later chooses and orders problems from this list only.
 */
public final class CandidateSelector {

    public static final int MIN_SAMPLE = 150;
    public static final int MAX_SAMPLE = 600;
    public static final int SAMPLE_MULTIPLIER = 3;

    private CandidateSelector() {
    }

    public static int sampleSize(int totalProblems) {
        return Math.min(MAX_SAMPLE, Math.max(SAMPLE_MULTIPLIER * totalProblems, MIN_SAMPLE));
    }

    public static List<Candidate> select(List<Candidate> catalog, PlanParameters p, long seed, List<String> warnings) {
        Set<Problem.Difficulty> allowedDifficulties = p.difficultyTargets().keySet();
        Set<String> topics = new HashSet<>();
        for (String t : p.topics()) topics.add(t.trim().toLowerCase(Locale.ROOT));

        List<Candidate> base = new ArrayList<>();
        for (Candidate c : catalog) {
            if (!p.platforms().isEmpty() && (c.platform() == null
                    || p.platforms().stream().noneMatch(pl -> pl.equalsIgnoreCase(c.platform())))) continue;
            if (!allowedDifficulties.isEmpty() && !allowedDifficulties.contains(c.difficulty())) continue;
            base.add(c);
        }
        if (base.size() < p.totalProblems() && !allowedDifficulties.isEmpty()) {
            // Not enough at the requested difficulties: allow any difficulty rather than fail.
            List<Candidate> relaxed = new ArrayList<>();
            for (Candidate c : catalog) {
                if (!p.platforms().isEmpty() && (c.platform() == null
                        || p.platforms().stream().noneMatch(pl -> pl.equalsIgnoreCase(c.platform())))) continue;
                relaxed.add(c);
            }
            if (relaxed.size() > base.size()) {
                warnings.add("Not enough problems at the requested difficulty levels; other difficulties were included.");
                base = relaxed;
            }
        }

        int size = sampleSize(p.totalProblems());
        Random random = new Random(seed);
        List<Candidate> result;
        if (topics.isEmpty()) {
            result = sample(base, size, p.difficultyTargets(), random);
        } else {
            List<Candidate> onTopic = new ArrayList<>();
            List<Candidate> offTopic = new ArrayList<>();
            for (Candidate c : base) (matchesTopic(c, topics) ? onTopic : offTopic).add(c);
            result = new ArrayList<>(sample(onTopic, size, p.difficultyTargets(), random));
            if (onTopic.size() < p.totalProblems()) {
                warnings.add("Only " + onTopic.size() + " problems match the requested topics ("
                        + String.join(", ", p.topics()) + "), so problems from other topics were added.");
                result.addAll(sample(offTopic, size - result.size(), p.difficultyTargets(), random));
            }
        }

        result.sort(Comparator
                .comparing((Candidate c) -> c.difficulty() == null ? 99 : c.difficulty().ordinal())
                .thenComparing(c -> firstTag(c.tags()))
                .thenComparingLong(Candidate::id));
        return result;
    }

    static boolean matchesTopic(Candidate c, Set<String> lowerTopics) {
        if (c.tags() == null || c.tags().isBlank()) return false;
        for (String tag : c.tags().split(",")) {
            if (lowerTopics.contains(tag.trim().toLowerCase(Locale.ROOT))) return true;
        }
        return false;
    }

    /** Reproducible sample of up to {@code n} items, keeping difficulty proportions when targets are given. */
    static List<Candidate> sample(List<Candidate> pool, int n, Map<Problem.Difficulty, Integer> targets, Random random) {
        if (n <= 0) return List.of();
        List<Candidate> shuffled = new ArrayList<>(pool);
        shuffled.sort(Comparator.comparingLong(Candidate::id));
        Collections.shuffle(shuffled, random);
        if (shuffled.size() <= n) return shuffled;
        if (targets == null || targets.isEmpty()) return new ArrayList<>(shuffled.subList(0, n));

        int targetSum = targets.values().stream().mapToInt(Integer::intValue).sum();
        Map<Problem.Difficulty, Integer> quota = new EnumMap<>(Problem.Difficulty.class);
        for (Map.Entry<Problem.Difficulty, Integer> e : targets.entrySet()) {
            quota.put(e.getKey(), (int) Math.round(n * (double) e.getValue() / targetSum));
        }
        List<Candidate> picked = new ArrayList<>();
        Set<Long> used = new HashSet<>();
        Map<Problem.Difficulty, Integer> taken = new EnumMap<>(Problem.Difficulty.class);
        for (Candidate c : shuffled) {
            if (picked.size() >= n) break;
            Integer q = c.difficulty() == null ? null : quota.get(c.difficulty());
            if (q != null && taken.getOrDefault(c.difficulty(), 0) < q) {
                picked.add(c);
                used.add(c.id());
                taken.merge(c.difficulty(), 1, Integer::sum);
            }
        }
        // Fill remaining slots (a bucket ran short, or rounding) in shuffled order.
        for (Candidate c : shuffled) {
            if (picked.size() >= n) break;
            if (used.add(c.id())) picked.add(c);
        }
        return picked;
    }

    private static String firstTag(String tags) {
        if (tags == null) return "";
        int comma = tags.indexOf(',');
        return (comma >= 0 ? tags.substring(0, comma) : tags).trim().toLowerCase(Locale.ROOT);
    }
}
