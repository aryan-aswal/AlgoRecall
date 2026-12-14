package com.algorecall.service;

import com.algorecall.dto.ImportPreviewResponse;
import com.algorecall.dto.ImportStudyPlanRequest;
import com.algorecall.dto.ImportStudyPlanRequest.ProblemRef;
import com.algorecall.mapper.ProblemMapper;
import com.algorecall.model.Problem;
import com.algorecall.repository.ProblemRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * Validates a JSON study-plan import (format version 1) and resolves every problem reference against
 * the catalog. Read-only: shared by the preview and the import endpoints.
 * <p>
 * Resolution order per reference: id → url → platform+number → title (+ platform when given).
 * A key that is present but does not match falls through to the next present key (with a warning
 * when a later key matches).
 */
@Component
@RequiredArgsConstructor
public class StudyPlanImportResolver {

    public static final int SUPPORTED_VERSION = 1;
    public static final int MAX_NAME_LENGTH = 100;
    public static final int MAX_DESCRIPTION_LENGTH = 500;
    public static final int MAX_DAYS = 400;
    public static final int MAX_PROBLEMS_PER_DAY = 50;
    public static final int MAX_TOTAL_PROBLEMS = 2000;
    public static final int MIN_INTERVAL = 1;
    public static final int MAX_INTERVAL = 365;

    private static final int QUERY_CHUNK = 500;
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private final ProblemRepository problemRepository;
    private final ProblemMapper problemMapper;
    private final Clock clock;

    /** A resolved, non-duplicate problem to import with its start date. */
    public record Entry(Problem problem, LocalDate date) {}

    /**
     * @param preview      the preview response
     * @param entries      problems to import (resolved, first occurrences only), in schedule order
     * @param unresolved   one message per unresolved reference
     * @param intervals    effective intervals (sorted, distinct)
     * @param reminderTime parsed reminder time or null
     */
    public record Resolution(ImportPreviewResponse preview, List<Entry> entries, List<String> unresolved,
                             List<Integer> intervals, LocalTime reminderTime) {
        public boolean hasErrors() {
            return !preview.getErrors().isEmpty();
        }
    }

    /** Mutable per-reference resolution state. */
    private static final class Slot {
        final int dayIndex;
        final int itemIndex;
        final String dateText;
        final ProblemRef ref;
        Problem problem;
        final List<String> failures = new ArrayList<>();
        final List<String> notes = new ArrayList<>();

        Slot(int dayIndex, int itemIndex, String dateText, ProblemRef ref) {
            this.dayIndex = dayIndex;
            this.itemIndex = itemIndex;
            this.dateText = dateText;
            this.ref = ref;
        }

        String label() {
            return "Day " + (dayIndex + 1) + (dateText != null ? " (" + dateText + ")" : "")
                    + ", problem " + (itemIndex + 1);
        }

        boolean resolved() {
            return problem != null;
        }
    }

    public Resolution resolve(ImportStudyPlanRequest request) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        LocalDate today = LocalDate.now(clock);

        if (request == null) {
            request = new ImportStudyPlanRequest();
        }

        // ── Plan-level fields ──
        if (request.getVersion() == null) {
            errors.add("version is required (supported: " + SUPPORTED_VERSION + ")");
        } else if (request.getVersion() != SUPPORTED_VERSION) {
            errors.add("Unsupported version " + request.getVersion() + " (supported: " + SUPPORTED_VERSION + ")");
        }

        String name = request.getName() != null ? request.getName().trim() : null;
        if (name == null || name.isEmpty()) {
            errors.add("name is required");
        } else if (name.length() > MAX_NAME_LENGTH) {
            errors.add("name must be at most " + MAX_NAME_LENGTH + " characters");
        }

        String description = request.getDescription();
        if (description != null && description.length() > MAX_DESCRIPTION_LENGTH) {
            errors.add("description must be at most " + MAX_DESCRIPTION_LENGTH + " characters");
        }

        String reminderText = request.getReminderTime() != null ? request.getReminderTime().trim() : null;
        LocalTime reminderTime = null;
        if (reminderText != null && !reminderText.isEmpty()) {
            try {
                reminderTime = LocalTime.parse(reminderText, HH_MM);
            } catch (DateTimeParseException e) {
                errors.add("reminderTime must be in HH:mm format (got '" + reminderText + "')");
            }
        }

        List<Integer> intervals = RevisionService.DEFAULT_INTERVALS;
        if (request.getRevisionIntervals() != null && !request.getRevisionIntervals().isEmpty()) {
            boolean valid = true;
            for (Integer i : request.getRevisionIntervals()) {
                if (i == null || i < MIN_INTERVAL || i > MAX_INTERVAL) {
                    errors.add("revisionIntervals: each interval must be between " + MIN_INTERVAL + " and "
                            + MAX_INTERVAL + " days (got " + i + ")");
                    valid = false;
                    break;
                }
            }
            if (valid) {
                intervals = request.getRevisionIntervals().stream().distinct().sorted().toList();
            }
        }

        // ── Schedule ──
        List<ImportStudyPlanRequest.ScheduleDay> schedule =
                request.getSchedule() != null ? request.getSchedule() : List.of();
        if (schedule.isEmpty()) {
            errors.add("schedule must contain at least one day");
        } else if (schedule.size() > MAX_DAYS) {
            errors.add("schedule has " + schedule.size() + " entries; at most " + MAX_DAYS + " are allowed");
        }

        List<LocalDate> dayDates = new ArrayList<>();
        List<List<Slot>> daySlots = new ArrayList<>();
        Map<LocalDate, Integer> firstDayForDate = new HashMap<>();
        int totalRefs = 0;
        for (int d = 0; d < schedule.size(); d++) {
            ImportStudyPlanRequest.ScheduleDay day = schedule.get(d);
            List<Slot> slots = new ArrayList<>();
            daySlots.add(slots);
            if (day == null) {
                errors.add("Day " + (d + 1) + ": entry must not be null");
                dayDates.add(null);
                continue;
            }

            String dateText = day.getDate() != null ? day.getDate().trim() : null;
            LocalDate date = null;
            if (dateText == null || dateText.isEmpty()) {
                errors.add("Day " + (d + 1) + ": date is required");
            } else {
                try {
                    date = LocalDate.parse(dateText);
                    if (date.isBefore(today)) {
                        errors.add("Day " + (d + 1) + ": date " + date + " is in the past (today is " + today + ")");
                    }
                    Integer earlier = firstDayForDate.putIfAbsent(date, d);
                    if (earlier != null) {
                        warnings.add("Date " + date + " appears in more than one schedule entry (days "
                                + (earlier + 1) + " and " + (d + 1) + ")");
                    }
                } catch (DateTimeParseException e) {
                    errors.add("Day " + (d + 1) + ": invalid date '" + dateText + "' (expected YYYY-MM-DD)");
                }
            }
            dayDates.add(date);

            List<ProblemRef> refs = day.getProblems() != null ? day.getProblems() : List.of();
            if (refs.isEmpty()) {
                errors.add("Day " + (d + 1) + labelDate(dateText) + ": at least one problem is required");
            } else if (refs.size() > MAX_PROBLEMS_PER_DAY) {
                errors.add("Day " + (d + 1) + labelDate(dateText) + ": has " + refs.size()
                        + " problems; at most " + MAX_PROBLEMS_PER_DAY + " per day are allowed");
            }
            for (int i = 0; i < refs.size(); i++) {
                slots.add(new Slot(d, i, dateText, refs.get(i)));
            }
            totalRefs += refs.size();
        }

        boolean tooMany = totalRefs > MAX_TOTAL_PROBLEMS;
        if (tooMany) {
            errors.add("Plan has " + totalRefs + " problems; at most " + MAX_TOTAL_PROBLEMS + " are allowed");
        }

        List<Slot> allSlots = daySlots.stream().flatMap(List::stream).toList();
        if (tooMany) {
            for (Slot s : allSlots) s.failures.add("Not resolved: plan exceeds " + MAX_TOTAL_PROBLEMS + " problems");
        } else {
            resolveAll(allSlots);
        }

        // ── Assemble preview, de-duplicate (first occurrence wins) ──
        Map<Long, Slot> firstOccurrence = new HashMap<>();
        List<ImportPreviewResponse.Day> days = new ArrayList<>();
        List<Entry> entries = new ArrayList<>();
        List<String> unresolved = new ArrayList<>();
        int resolvedCount = 0;
        int duplicateCount = 0;
        for (int d = 0; d < daySlots.size(); d++) {
            ImportStudyPlanRequest.ScheduleDay day = schedule.get(d);
            List<ImportPreviewResponse.Item> items = new ArrayList<>();
            for (Slot s : daySlots.get(d)) {
                boolean duplicate = false;
                String error = null;
                if (s.resolved()) {
                    Slot first = firstOccurrence.putIfAbsent(s.problem.getId(), s);
                    if (first != null) {
                        duplicate = true;
                        duplicateCount++;
                        warnings.add(s.label() + ": '" + s.problem.getTitle()
                                + "' already appears in the plan (" + first.label()
                                + "); keeping the first occurrence");
                    } else {
                        resolvedCount++;
                        if (dayDates.get(d) != null) {
                            entries.add(new Entry(s.problem, dayDates.get(d)));
                        }
                    }
                    for (String note : s.notes) warnings.add(s.label() + ": " + note);
                } else {
                    error = s.failures.isEmpty() ? "Could not resolve problem" : String.join("; ", s.failures);
                    unresolved.add(s.label() + ": " + error);
                }
                items.add(ImportPreviewResponse.Item.builder()
                        .ref(s.ref)
                        .problem(s.resolved() ? problemMapper.toResponse(s.problem) : null)
                        .error(error)
                        .duplicate(duplicate)
                        .build());
            }
            days.add(ImportPreviewResponse.Day.builder()
                    .date(day != null ? day.getDate() : null)
                    .problems(items)
                    .build());
        }

        LocalDate firstDate = dayDates.stream().filter(Objects::nonNull).min(Comparator.naturalOrder()).orElse(null);
        LocalDate lastDate = dayDates.stream().filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);

        // Import order: by date, then schedule order (stable sort)
        List<Entry> ordered = new ArrayList<>(entries);
        ordered.sort(Comparator.comparing(Entry::date));

        ImportPreviewResponse preview = ImportPreviewResponse.builder()
                .name(name)
                .description(description)
                .reminderTime(reminderText == null || reminderText.isEmpty() ? null : reminderText)
                .revisionIntervals(intervals)
                .days(days)
                .totalProblems(totalRefs)
                .resolvedProblems(resolvedCount)
                .unresolvedProblems(unresolved.size())
                .duplicateProblems(duplicateCount)
                .firstDate(firstDate)
                .lastDate(lastDate)
                .warnings(warnings)
                .errors(errors)
                .build();
        return new Resolution(preview, ordered, unresolved, intervals, reminderTime);
    }

    private static String labelDate(String dateText) {
        return dateText != null && !dateText.isEmpty() ? " (" + dateText + ")" : "";
    }

    // ─────────────────────────────── Resolution ───────────────────────────────

    private void resolveAll(List<Slot> slots) {
        for (Slot s : slots) {
            if (s.ref == null) {
                s.failures.add("Problem reference must not be null");
            } else if (s.ref.getId() == null && isBlank(s.ref.getUrl()) && s.ref.getNumber() == null
                    && isBlank(s.ref.getTitle())) {
                s.failures.add("Reference must include id, url, platform+number, or title");
            }
        }
        resolveByIds(slots);
        resolveByUrls(slots);
        resolveByNumbers(slots);
        resolveByTitles(slots);
    }

    private void resolveByIds(List<Slot> slots) {
        List<Slot> pending = slots.stream().filter(s -> s.ref != null && s.ref.getId() != null).toList();
        if (pending.isEmpty()) return;
        Set<Long> ids = new LinkedHashSet<>();
        for (Slot s : pending) ids.add(s.ref.getId());
        Map<Long, Problem> byId = new HashMap<>();
        for (List<Long> chunk : chunks(new ArrayList<>(ids))) {
            for (Problem p : problemRepository.findAllById(chunk)) byId.put(p.getId(), p);
        }
        for (Slot s : pending) {
            Problem p = byId.get(s.ref.getId());
            if (p != null) {
                s.problem = p;
            } else {
                s.failures.add("No problem with id " + s.ref.getId());
            }
        }
    }

    private void resolveByUrls(List<Slot> slots) {
        List<Slot> pending = slots.stream()
                .filter(s -> !s.resolved() && s.ref != null && !isBlank(s.ref.getUrl())).toList();
        if (pending.isEmpty()) return;

        Map<Slot, UrlKey> keys = new HashMap<>();
        Set<String> candidates = new LinkedHashSet<>();
        Map<String, Set<String>> slugsByPlatform = new HashMap<>();
        for (Slot s : pending) {
            UrlKey key = UrlKey.parse(s.ref.getUrl());
            if (key == null) {
                s.failures.add("Invalid URL '" + s.ref.getUrl() + "'");
                continue;
            }
            keys.put(s, key);
            candidates.addAll(key.candidates());
            if (key.platform() != null) {
                slugsByPlatform.computeIfAbsent(key.platform(), k -> new LinkedHashSet<>()).add(key.slug());
            }
        }
        if (keys.isEmpty()) return;

        List<Problem> found = new ArrayList<>();
        for (List<String> chunk : chunks(new ArrayList<>(candidates))) {
            found.addAll(problemRepository.findAll(urlIn(chunk)));
        }
        for (var e : slugsByPlatform.entrySet()) {
            for (List<String> chunk : chunks(new ArrayList<>(e.getValue()))) {
                found.addAll(problemRepository.findAll(platformAndSlugIn(e.getKey(), chunk)));
            }
        }

        Map<String, Problem> byUrlKey = new HashMap<>();
        Map<String, Problem> bySlug = new HashMap<>();
        for (Problem p : sortedById(found)) {
            UrlKey pk = p.getUrl() != null ? UrlKey.parse(p.getUrl()) : null;
            if (pk != null) byUrlKey.putIfAbsent(pk.key(), p);
            if (p.getSlug() != null && p.getPlatform() != null) {
                bySlug.putIfAbsent(p.getPlatform().toUpperCase(Locale.ROOT) + "|"
                        + p.getSlug().toLowerCase(Locale.ROOT), p);
            }
        }
        for (var e : keys.entrySet()) {
            Slot s = e.getKey();
            UrlKey key = e.getValue();
            Problem p = byUrlKey.get(key.key());
            if (p == null && key.platform() != null) {
                p = bySlug.get(key.platform() + "|" + key.slug());
            }
            if (p != null) {
                noteFallback(s, "url");
                s.problem = p;
            } else {
                s.failures.add("No problem with url '" + s.ref.getUrl() + "'");
            }
        }
    }

    private void resolveByNumbers(List<Slot> slots) {
        List<Slot> pending = slots.stream()
                .filter(s -> !s.resolved() && s.ref != null && s.ref.getNumber() != null).toList();
        if (pending.isEmpty()) return;

        Map<Slot, String> platforms = new HashMap<>();
        Map<String, Set<Integer>> numbersByPlatform = new HashMap<>();
        for (Slot s : pending) {
            String platform = isBlank(s.ref.getPlatform()) ? "LEETCODE" : normalizePlatform(s.ref.getPlatform());
            if (platform == null) {
                s.failures.add("Unknown platform '" + s.ref.getPlatform() + "' (expected LEETCODE or GFG)");
                continue;
            }
            platforms.put(s, platform);
            numbersByPlatform.computeIfAbsent(platform, k -> new LinkedHashSet<>()).add(s.ref.getNumber());
        }

        Map<String, Problem> byNumber = new HashMap<>();
        for (var e : numbersByPlatform.entrySet()) {
            for (List<Integer> chunk : chunks(new ArrayList<>(e.getValue()))) {
                for (Problem p : sortedById(problemRepository.findAll(platformAndNumberIn(e.getKey(), chunk)))) {
                    if (p.getPlatform() == null || p.getProblemNumber() == null) continue;
                    byNumber.putIfAbsent(p.getPlatform().toUpperCase(Locale.ROOT) + "|" + p.getProblemNumber(), p);
                }
            }
        }
        for (var e : platforms.entrySet()) {
            Slot s = e.getKey();
            Problem p = byNumber.get(e.getValue() + "|" + s.ref.getNumber());
            if (p != null) {
                noteFallback(s, "platform+number");
                s.problem = p;
            } else {
                s.failures.add("No " + e.getValue() + " problem with number " + s.ref.getNumber());
            }
        }
    }

    private void resolveByTitles(List<Slot> slots) {
        List<Slot> pending = slots.stream()
                .filter(s -> !s.resolved() && s.ref != null && !isBlank(s.ref.getTitle())).toList();
        if (pending.isEmpty()) return;

        Set<String> titles = new LinkedHashSet<>();
        for (Slot s : pending) titles.add(normalizeTitle(s.ref.getTitle()));
        Map<String, List<Problem>> byTitle = new HashMap<>();
        for (List<String> chunk : chunks(new ArrayList<>(titles))) {
            for (Problem p : problemRepository.findAll(lowerTitleIn(chunk))) {
                if (p.getTitle() == null) continue;
                byTitle.computeIfAbsent(normalizeTitle(p.getTitle()), k -> new ArrayList<>()).add(p);
            }
        }

        for (Slot s : pending) {
            String title = normalizeTitle(s.ref.getTitle());
            List<Problem> matches = sortedById(byTitle.getOrDefault(title, List.of()));
            String platform = null;
            if (!isBlank(s.ref.getPlatform())) {
                platform = normalizePlatform(s.ref.getPlatform());
                if (platform == null) {
                    s.failures.add("Unknown platform '" + s.ref.getPlatform() + "' (expected LEETCODE or GFG)");
                    continue;
                }
                final String pf = platform;
                matches = matches.stream().filter(p -> pf.equalsIgnoreCase(p.getPlatform())).toList();
            }
            if (matches.isEmpty()) {
                s.failures.add("No " + (platform != null ? platform + " " : "") + "problem titled '"
                        + s.ref.getTitle().trim() + "'");
                continue;
            }

            Problem chosen = matches.stream()
                    .filter(p -> "LEETCODE".equalsIgnoreCase(p.getPlatform()))
                    .findFirst()
                    .orElse(matches.get(0));
            if (matches.size() > 1) {
                Set<String> matchedPlatforms = new TreeSet<>();
                for (Problem p : matches) matchedPlatforms.add(String.valueOf(p.getPlatform()));
                s.notes.add("title '" + s.ref.getTitle().trim() + "' is ambiguous (" + matches.size()
                        + " matches on " + String.join(", ", matchedPlatforms) + "); using "
                        + chosen.getPlatform() + " problem id " + chosen.getId()
                        + ". Add \"platform\" or use \"id\"/\"url\" to choose explicitly");
            }
            noteFallback(s, "title");
            s.problem = chosen;
        }
    }

    /** When earlier keys failed but a later key matched, surface that as a warning. */
    private static void noteFallback(Slot s, String key) {
        if (!s.failures.isEmpty()) {
            s.notes.add(String.join("; ", s.failures) + "; matched by " + key + " instead");
            s.failures.clear();
        }
    }

    // ─────────────────────────────── Helpers ───────────────────────────────

    /** Upper-case platform code (LEETCODE / GFG) or null when unknown. */
    static String normalizePlatform(String platform) {
        if (platform == null) return null;
        String p = platform.trim().toUpperCase(Locale.ROOT).replaceAll("[\\s_-]", "");
        return switch (p) {
            case "LEETCODE", "LC" -> "LEETCODE";
            case "GFG", "GEEKSFORGEEKS" -> "GFG";
            default -> null;
        };
    }

    static String normalizeTitle(String title) {
        return title.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static List<Problem> sortedById(Collection<Problem> problems) {
        List<Problem> list = new ArrayList<>(problems);
        list.sort(Comparator.comparing(Problem::getId, Comparator.nullsLast(Comparator.naturalOrder())));
        return list;
    }

    private static <T> List<List<T>> chunks(List<T> list) {
        List<List<T>> result = new ArrayList<>();
        for (int i = 0; i < list.size(); i += QUERY_CHUNK) {
            result.add(list.subList(i, Math.min(list.size(), i + QUERY_CHUNK)));
        }
        return result;
    }

    private static Specification<Problem> urlIn(List<String> urls) {
        return (root, query, cb) -> root.get("url").in(urls);
    }

    private static Specification<Problem> platformAndSlugIn(String platform, List<String> lowerSlugs) {
        return (root, query, cb) -> cb.and(
                cb.equal(root.get("platform"), platform),
                cb.lower(root.get("slug")).in(lowerSlugs));
    }

    private static Specification<Problem> platformAndNumberIn(String platform, List<Integer> numbers) {
        return (root, query, cb) -> cb.and(
                cb.equal(root.get("platform"), platform),
                root.get("problemNumber").in(numbers));
    }

    private static Specification<Problem> lowerTitleIn(List<String> lowerTitles) {
        return (root, query, cb) -> cb.lower(cb.trim(root.get("title"))).in(lowerTitles);
    }

    /**
     * Normalized URL: lower-cased "host/path" without scheme, "www.", query string, fragment or
     * trailing slashes. For LeetCode / GFG problem URLs the platform and slug are extracted too.
     */
    record UrlKey(String key, String host, String path, String platform, String slug) {

        static UrlKey parse(String raw) {
            if (raw == null) return null;
            String s = raw.trim();
            if (s.isEmpty() || s.chars().anyMatch(Character::isWhitespace)) return null;
            if (!s.matches("(?i)^[a-z][a-z0-9+.-]*://.*")) s = "https://" + s;
            URI uri;
            try {
                uri = URI.create(s);
            } catch (IllegalArgumentException e) {
                return null;
            }
            String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
            if (!scheme.equals("http") && !scheme.equals("https")) return null;
            String host = uri.getHost();
            if (host == null || host.isBlank()) return null;
            host = host.toLowerCase(Locale.ROOT);
            if (host.startsWith("www.")) host = host.substring(4);
            String path = uri.getRawPath() != null ? uri.getRawPath() : "";
            path = path.replaceAll("/+$", "").toLowerCase(Locale.ROOT);

            String platform = null;
            String slug = null;
            String[] segments = Arrays.stream(path.split("/")).filter(seg -> !seg.isEmpty()).toArray(String[]::new);
            if (segments.length >= 2 && segments[0].equals("problems")) {
                if (host.equals("leetcode.com") || host.equals("leetcode.cn")) {
                    platform = "LEETCODE";
                    slug = segments[1];
                } else if (host.equals("geeksforgeeks.org") || host.equals("practice.geeksforgeeks.org")) {
                    platform = "GFG";
                    slug = segments[1];
                }
            }
            return new UrlKey(host + path, host, path, platform, slug);
        }

        /** Stored-URL spellings to look up: http/https × with/without www × with/without trailing slash. */
        List<String> candidates() {
            List<String> result = new ArrayList<>();
            for (String scheme : List.of("https://", "http://")) {
                for (String h : List.of(host, "www." + host)) {
                    result.add(scheme + h + path);
                    result.add(scheme + h + path + "/");
                }
            }
            return result;
        }
    }
}
