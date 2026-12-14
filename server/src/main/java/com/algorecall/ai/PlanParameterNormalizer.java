package com.algorecall.ai;

import com.algorecall.model.Problem;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the LLM's (untrusted) parameter-extraction JSON into validated, clamped {@link PlanParameters}.
 */
public final class PlanParameterNormalizer {

    public static final int MAX_DURATION_DAYS = 366;
    public static final int MAX_TOTAL_PROBLEMS = 600;
    public static final int MIN_PER_DAY = 1;
    public static final int MAX_PER_DAY = 20;
    public static final int DEFAULT_PER_DAY = 2;
    public static final int DEFAULT_DURATION_DAYS = 30;
    public static final List<Integer> DEFAULT_REVISION_INTERVALS = List.of(1, 3, 7, 14, 30);
    public static final String DEFAULT_REMINDER_TIME = "09:00";
    public static final String DEFAULT_NAME = "AI Study Plan";
    public static final Set<String> KNOWN_PLATFORMS = Set.of("LEETCODE", "GFG");

    private static final Pattern TIME = Pattern.compile("^\\s*([01]?\\d|2[0-3]):([0-5]\\d)\\s*$");
    private static final List<Problem.Difficulty> DIFFICULTIES =
            List.of(Problem.Difficulty.EASY, Problem.Difficulty.MEDIUM, Problem.Difficulty.HARD);

    private PlanParameterNormalizer() {
    }

    /**
     * @param raw            LLM output (an object; missing/invalid fields fall back to defaults)
     * @param today          today in the app zone
     * @param requestedStart the start date from the API request, or null
     * @param catalogTopics  the exact topic names in the catalog
     * @param warnings       collects user-facing warnings
     */
    public static PlanParameters normalize(JsonNode raw, LocalDate today, LocalDate requestedStart,
                                           List<String> catalogTopics, List<String> warnings) {
        if (raw == null || !raw.isObject()) raw = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();

        String name = truncate(text(raw, "name"), 100);
        if (name == null) name = DEFAULT_NAME;
        String description = truncate(text(raw, "description"), 500);
        if (description == null) description = "";

        // Start date: explicit request wins; else the model's (if not in the past); else today.
        LocalDate start = requestedStart;
        if (start == null) {
            LocalDate llmStart = date(raw, "startDate");
            start = (llmStart != null && !llmStart.isBefore(today)) ? llmStart : today;
        }
        LocalDate maxEnd = start.plusDays(MAX_DURATION_DAYS - 1L);

        // Rest days
        List<DayOfWeek> restDays = new ArrayList<>();
        for (JsonNode n : iterable(raw.get("restDays"))) {
            DayOfWeek d = parseDay(n.asText(""));
            if (d != null && !restDays.contains(d)) restDays.add(d);
        }
        if (restDays.size() >= 7) {
            warnings.add("Every day of the week was marked as a rest day, so rest days were ignored.");
            restDays.clear();
        }
        restDays.sort(Comparator.naturalOrder());

        Integer perDay = intOrNull(raw.get("problemsPerDay"));
        if (perDay != null && (perDay < MIN_PER_DAY || perDay > MAX_PER_DAY)) {
            int clamped = clamp(perDay, MIN_PER_DAY, MAX_PER_DAY);
            warnings.add("Problems per day was adjusted from " + perDay + " to " + clamped + " (allowed: "
                    + MIN_PER_DAY + "–" + MAX_PER_DAY + ").");
            perDay = clamped;
        }

        // Difficulty preference
        boolean percentMode = !"count".equalsIgnoreCase(text(raw, "difficultyMode"));
        Map<Problem.Difficulty, Double> diffRaw = new EnumMap<>(Problem.Difficulty.class);
        JsonNode diffNode = raw.get("difficulty");
        if (diffNode != null && diffNode.isObject()) {
            for (Problem.Difficulty d : DIFFICULTIES) {
                JsonNode v = diffNode.get(d.name());
                if (v == null) v = diffNode.get(d.name().toLowerCase(Locale.ROOT));
                if (v != null && v.isNumber() && v.asDouble() > 0) diffRaw.put(d, v.asDouble());
            }
        }

        Integer total = intOrNull(raw.get("totalProblems"));
        if (total == null && !percentMode && !diffRaw.isEmpty()) {
            total = (int) Math.round(diffRaw.values().stream().mapToDouble(Double::doubleValue).sum());
        }
        if (total != null && (total < 1 || total > MAX_TOTAL_PROBLEMS)) {
            int clamped = clamp(total, 1, MAX_TOTAL_PROBLEMS);
            warnings.add("Total problems was adjusted from " + total + " to " + clamped + " (maximum "
                    + MAX_TOTAL_PROBLEMS + ").");
            total = clamped;
        }

        // End date
        LocalDate end = date(raw, "endDate");
        if (end != null && end.isBefore(start)) {
            warnings.add("The end date was before the start date, so it was recalculated.");
            end = null;
        }
        if (end == null) {
            if (total != null) {
                int ppd = perDay != null ? perDay : DEFAULT_PER_DAY;
                int studyDaysNeeded = (int) Math.ceil(total / (double) ppd);
                end = advanceStudyDays(start, studyDaysNeeded, restDays, maxEnd);
            } else {
                end = start.plusDays(DEFAULT_DURATION_DAYS - 1L);
            }
        }
        if (end.isAfter(maxEnd)) {
            warnings.add("Plans can span at most " + MAX_DURATION_DAYS + " days, so the end date was moved to "
                    + maxEnd + ".");
            end = maxEnd;
        }

        List<LocalDate> studyDates = studyDates(start, end, restDays);
        if (studyDates.isEmpty()) {
            warnings.add("The date range only contains rest days, so rest days were ignored.");
            restDays.clear();
            studyDates = studyDates(start, end, restDays);
        }
        int days = studyDates.size();

        // Reconcile totals with capacity
        if (total == null) {
            int ppd = perDay != null ? perDay : DEFAULT_PER_DAY;
            long t = (long) ppd * days;
            if (t > MAX_TOTAL_PROBLEMS) {
                warnings.add("The plan was capped at " + MAX_TOTAL_PROBLEMS + " problems.");
                t = MAX_TOTAL_PROBLEMS;
            }
            total = (int) t;
        }
        if (perDay == null) {
            perDay = clamp((int) Math.ceil(total / (double) days), MIN_PER_DAY, MAX_PER_DAY);
        }
        if ((long) perDay * days < total) {
            int needed = (int) Math.ceil(total / (double) days);
            if (needed <= MAX_PER_DAY) {
                warnings.add("Raised problems per day from " + perDay + " to " + needed + " to fit " + total
                        + " problems between " + start + " and " + end + ".");
                perDay = needed;
            } else {
                int fit = MAX_PER_DAY * days;
                warnings.add("Only " + fit + " problems fit between " + start + " and " + end + " at "
                        + MAX_PER_DAY + " per day, so the plan was reduced from " + total + ".");
                perDay = MAX_PER_DAY;
                total = fit;
            }
        }

        Map<Problem.Difficulty, Integer> targets = difficultyTargets(diffRaw, total);

        // Topics: only exact catalog names (matched case-insensitively)
        Map<String, String> topicLookup = new HashMap<>();
        for (String t : catalogTopics) topicLookup.putIfAbsent(t.trim().toLowerCase(Locale.ROOT), t.trim());
        List<String> topics = new ArrayList<>();
        List<String> unknownTopics = new ArrayList<>();
        for (JsonNode n : iterable(raw.get("topics"))) {
            String t = n.asText("").trim();
            if (t.isEmpty()) continue;
            String match = topicLookup.get(t.toLowerCase(Locale.ROOT));
            if (match == null) unknownTopics.add(t);
            else if (!topics.contains(match)) topics.add(match);
        }
        if (!unknownTopics.isEmpty()) {
            warnings.add("Ignored topics not found in the problem catalog: " + String.join(", ", unknownTopics) + ".");
        }

        List<String> platforms = new ArrayList<>();
        for (JsonNode n : iterable(raw.get("platforms"))) {
            String p = normalizePlatform(n.asText(""));
            if (p != null && !platforms.contains(p)) platforms.add(p);
        }

        TreeSet<Integer> intervals = new TreeSet<>();
        for (JsonNode n : iterable(raw.get("revisionIntervals"))) {
            Integer v = intOrNull(n);
            if (v != null && v >= 1 && v <= 365) intervals.add(v);
        }
        List<Integer> revisionIntervals = intervals.isEmpty()
                ? DEFAULT_REVISION_INTERVALS
                : new ArrayList<>(intervals).subList(0, Math.min(10, intervals.size()));

        String reminderTime = DEFAULT_REMINDER_TIME;
        String rt = text(raw, "reminderTime");
        if (rt != null) {
            Matcher m = TIME.matcher(rt);
            if (m.matches()) {
                reminderTime = LocalTime.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)))
                        .format(DateTimeFormatter.ofPattern("HH:mm"));
            }
        }

        return new PlanParameters(name, description, start, end, perDay, total, targets, List.copyOf(topics),
                List.copyOf(platforms), List.copyOf(revisionIntervals), reminderTime, List.copyOf(restDays),
                List.copyOf(studyDates));
    }

    /** Splits {@code total} by the given weights using largest remainders; empty when no preference. */
    public static Map<Problem.Difficulty, Integer> difficultyTargets(Map<Problem.Difficulty, Double> weights, int total) {
        Map<Problem.Difficulty, Integer> out = new EnumMap<>(Problem.Difficulty.class);
        double sum = weights.values().stream().mapToDouble(Double::doubleValue).sum();
        if (weights.isEmpty() || sum <= 0 || total <= 0) return out;
        int assigned = 0;
        Map<Problem.Difficulty, Double> remainders = new EnumMap<>(Problem.Difficulty.class);
        for (Map.Entry<Problem.Difficulty, Double> e : weights.entrySet()) {
            double exact = total * e.getValue() / sum;
            int floor = (int) Math.floor(exact);
            out.put(e.getKey(), floor);
            remainders.put(e.getKey(), exact - floor);
            assigned += floor;
        }
        List<Problem.Difficulty> order = new ArrayList<>(remainders.keySet());
        order.sort((a, b) -> Double.compare(remainders.get(b), remainders.get(a)));
        for (int i = 0; assigned < total; i = (i + 1) % order.size()) {
            out.merge(order.get(i), 1, Integer::sum);
            assigned++;
        }
        out.values().removeIf(v -> v <= 0);
        return out;
    }

    public static List<LocalDate> studyDates(LocalDate start, LocalDate end, Collection<DayOfWeek> restDays) {
        List<LocalDate> out = new ArrayList<>();
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            if (!restDays.contains(d.getDayOfWeek())) out.add(d);
        }
        return out;
    }

    private static LocalDate advanceStudyDays(LocalDate start, int studyDays, Collection<DayOfWeek> restDays,
                                              LocalDate maxEnd) {
        LocalDate d = start;
        int count = 0;
        LocalDate last = start;
        while (!d.isAfter(maxEnd) && count < studyDays) {
            if (!restDays.contains(d.getDayOfWeek())) {
                count++;
                last = d;
            }
            d = d.plusDays(1);
        }
        return count < studyDays ? maxEnd : last;
    }

    static String normalizePlatform(String s) {
        String p = s.trim().toUpperCase(Locale.ROOT).replaceAll("[^A-Z]", "");
        return switch (p) {
            case "LEETCODE", "LC" -> "LEETCODE";
            case "GFG", "GEEKSFORGEEKS" -> "GFG";
            default -> null;
        };
    }

    static DayOfWeek parseDay(String s) {
        String t = s.trim().toUpperCase(Locale.ROOT);
        if (t.length() < 3) return null;
        for (DayOfWeek d : DayOfWeek.values()) {
            if (d.name().startsWith(t.substring(0, 3))) return d;
        }
        return null;
    }

    private static Iterable<JsonNode> iterable(JsonNode n) {
        return n != null && n.isArray() ? n : List.of();
    }

    private static String text(JsonNode raw, String field) {
        JsonNode n = raw.get(field);
        if (n == null || n.isNull() || !n.isValueNode()) return null;
        String s = n.asText("").trim();
        return s.isEmpty() || "null".equalsIgnoreCase(s) ? null : s;
    }

    private static LocalDate date(JsonNode raw, String field) {
        String s = text(raw, field);
        if (s == null) return null;
        try {
            return LocalDate.parse(s.length() > 10 ? s.substring(0, 10) : s);
        } catch (Exception e) {
            return null;
        }
    }

    private static Integer intOrNull(JsonNode n) {
        if (n == null || n.isNull()) return null;
        if (n.isNumber()) return (int) Math.round(n.asDouble());
        if (n.isTextual()) {
            try {
                return (int) Math.round(Double.parseDouble(n.asText().trim()));
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max).trim() : s;
    }
}
