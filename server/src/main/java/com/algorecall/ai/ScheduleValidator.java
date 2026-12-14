package com.algorecall.ai;

import com.algorecall.model.Problem;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.*;

/**
 * Validates the LLM's proposed schedule against the candidate list and the plan's date constraints,
 * then tops it up deterministically to the requested number of problems.
 */
public final class ScheduleValidator {

    public static final int MAX_PER_DAY = 50;

    private ScheduleValidator() {
    }

    /**
     * @param raw        LLM output: {"schedule":[{"date":"YYYY-MM-DD","problemIds":[...]}]} (may be null/garbage)
     * @param candidates the only problems that may be scheduled, in preferred top-up order
     * @return date → problem ids, sorted by date, no empty days
     */
    public static SortedMap<LocalDate, List<Long>> validate(JsonNode raw, List<Candidate> candidates,
                                                            PlanParameters p, List<String> warnings) {
        Map<Long, Candidate> byId = new LinkedHashMap<>();
        for (Candidate c : candidates) byId.put(c.id(), c);
        Set<LocalDate> allowedDates = new HashSet<>(p.studyDates());
        int total = p.totalProblems();

        TreeMap<LocalDate, List<Long>> schedule = new TreeMap<>();
        Set<Long> used = new HashSet<>();
        List<Long> orphans = new ArrayList<>();   // valid ids placed on an invalid date / overfull day
        int unknownIds = 0;
        int duplicates = 0;
        int badDates = 0;

        JsonNode days = raw == null ? null : raw.get("schedule");
        if (days != null && days.isArray()) {
            for (JsonNode day : days) {
                LocalDate date = parseDate(day.path("date").asText(""));
                boolean dateOk = date != null && allowedDates.contains(date);
                JsonNode ids = day.has("problemIds") ? day.get("problemIds") : day.get("problems");
                if (ids == null || !ids.isArray()) continue;
                for (JsonNode idNode : ids) {
                    Long id = parseId(idNode);
                    if (id == null || !byId.containsKey(id)) {
                        unknownIds++;
                        continue;
                    }
                    if (!used.add(id)) {
                        duplicates++;
                        continue;
                    }
                    if (!dateOk) {
                        badDates++;
                        orphans.add(id);
                        continue;
                    }
                    List<Long> list = schedule.computeIfAbsent(date, d -> new ArrayList<>());
                    if (list.size() >= MAX_PER_DAY) {
                        orphans.add(id);
                    } else {
                        list.add(id);
                    }
                }
            }
        }

        if (unknownIds > 0) {
            warnings.add("Ignored " + unknownIds + " problem id(s) from the AI that weren't in the candidate list.");
        }
        if (duplicates > 0) {
            warnings.add("Removed " + duplicates + " duplicate problem(s) from the AI's schedule.");
        }
        if (badDates > 0) {
            warnings.add("Moved " + badDates + " problem(s) the AI placed on invalid dates (outside the range or on rest days).");
        }

        // Too many: trim from the latest days.
        int scheduled = count(schedule);
        if (scheduled > total) {
            int excess = scheduled - total;
            for (LocalDate d : new ArrayList<>(schedule.descendingKeySet())) {
                List<Long> list = schedule.get(d);
                while (excess > 0 && !list.isEmpty()) {
                    used.remove(list.remove(list.size() - 1));
                    excess--;
                }
                if (list.isEmpty()) schedule.remove(d);
                if (excess == 0) break;
            }
            orphans.clear();
            warnings.add("The AI scheduled more problems than requested; trimmed to " + total + ".");
        }

        // Too few: top up — first the AI's own picks that landed on bad dates, then unused candidates,
        // preferring difficulties that are below their target.
        int aiCount = count(schedule);
        if (aiCount < total) {
            Deque<Long> queue = new ArrayDeque<>(orphans);
            Set<Long> orphanSet = new HashSet<>(orphans);
            int added = 0;
            boolean full = false;
            while (count(schedule) < total) {
                Long next = queue.pollFirst();
                if (next == null) next = pickUnused(candidates, used, schedule, byId, p.difficultyTargets());
                if (next == null) break;
                LocalDate day = leastLoadedDay(p.studyDates(), schedule);
                if (day == null) {
                    full = true;
                    break;
                }
                schedule.computeIfAbsent(day, d -> new ArrayList<>()).add(next);
                used.add(next);
                if (!orphanSet.contains(next)) added++;
            }
            int finalCount = count(schedule);
            if (added > 0) {
                warnings.add("The AI scheduled " + (finalCount - added) + " of " + total
                        + " problems; " + added + " more were added automatically.");
            }
            if (finalCount < total) {
                warnings.add(full
                        ? "Only " + finalCount + " problems fit in the date range (max " + MAX_PER_DAY + " per day)."
                        : "Only " + finalCount + " suitable problems were available, fewer than the " + total + " requested.");
            }
        }

        schedule.values().removeIf(List::isEmpty);
        return schedule;
    }

    private static Long pickUnused(List<Candidate> candidates, Set<Long> used, Map<LocalDate, List<Long>> schedule,
                                   Map<Long, Candidate> byId, Map<Problem.Difficulty, Integer> targets) {
        if (targets != null && !targets.isEmpty()) {
            Map<Problem.Difficulty, Integer> have = new EnumMap<>(Problem.Difficulty.class);
            for (List<Long> ids : schedule.values()) {
                for (Long id : ids) {
                    Problem.Difficulty d = byId.get(id).difficulty();
                    if (d != null) have.merge(d, 1, Integer::sum);
                }
            }
            List<Problem.Difficulty> byDeficit = new ArrayList<>(targets.keySet());
            byDeficit.sort(Comparator.comparingInt((Problem.Difficulty d) -> have.getOrDefault(d, 0) - targets.get(d))
                    .thenComparing(Enum::ordinal));
            for (Problem.Difficulty d : byDeficit) {
                if (have.getOrDefault(d, 0) >= targets.get(d)) break;
                for (Candidate c : candidates) {
                    if (c.difficulty() == d && !used.contains(c.id())) return c.id();
                }
            }
        }
        for (Candidate c : candidates) {
            if (!used.contains(c.id())) return c.id();
        }
        return null;
    }

    /** Study day with the fewest problems (earliest on ties) that still has room; null when all are full. */
    static LocalDate leastLoadedDay(List<LocalDate> studyDates, Map<LocalDate, List<Long>> schedule) {
        LocalDate best = null;
        int bestLoad = Integer.MAX_VALUE;
        for (LocalDate d : studyDates) {
            int load = schedule.getOrDefault(d, List.of()).size();
            if (load < MAX_PER_DAY && load < bestLoad) {
                best = d;
                bestLoad = load;
            }
        }
        return best;
    }

    private static int count(Map<LocalDate, List<Long>> schedule) {
        int n = 0;
        for (List<Long> l : schedule.values()) n += l.size();
        return n;
    }

    private static LocalDate parseDate(String s) {
        try {
            return LocalDate.parse(s.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static Long parseId(JsonNode n) {
        if (n == null) return null;
        if (n.isObject()) n = n.get("id");
        if (n == null) return null;
        if (n.isIntegralNumber()) return n.asLong();
        if (n.isTextual()) {
            try {
                return Long.parseLong(n.asText().trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }
}
