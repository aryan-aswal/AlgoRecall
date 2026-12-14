package com.algorecall.ai;

import com.algorecall.exception.BadRequestException;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Finds and runs the locally installed Claude Code CLI ({@code claude}) in headless print mode, so
 * study plans can be generated with the user's Claude subscription instead of an API key.
 * <p>
 * The server is usually spawned by the desktop app with a minimal PATH, so the CLI is located by
 * well-known install paths, then via a zsh login shell. Detection results are cached for a minute.
 * Prompts are passed on stdin (never argv) and never logged.
 */
@Component
@Slf4j
public class ClaudeCodeCli {

    static final Duration DETECT_TIMEOUT = Duration.ofSeconds(5);
    static final Duration CALL_TIMEOUT = Duration.ofSeconds(300);
    static final Duration CACHE_TTL = Duration.ofSeconds(60);
    static final String EXTRA_PATH = "/opt/homebrew/bin:/usr/local/bin";
    static final String BASE_PATH = "/usr/bin:/bin:/usr/sbin:/sbin";
    static final String NOT_SIGNED_IN = "Claude Code isn't signed in — run `claude` in Terminal once to sign in";
    static final String NOT_FOUND = "Claude Code wasn't found — install it (https://docs.claude.com/en/docs/claude-code/overview)"
            + " or set its path in Settings → AI Planning";
    private static final int MAX_DETAIL = 300;

    /** Result of locating the CLI; {@code found} means it exists and {@code --version} ran successfully. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Status(boolean found, String path, String version, String error) {
        static Status ok(String path, String version) {
            return new Status(true, path, version, null);
        }

        static Status missing(String path, String error) {
            return new Status(false, path, null, error);
        }
    }

    private record Cached(Status status, Instant at) {
    }

    private final ProcessRunner runner;
    private final ObjectMapper objectMapper;
    private final Predicate<Path> isExecutable;
    private final Map<String, String> baseEnv;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    @Autowired
    public ClaudeCodeCli(ObjectMapper objectMapper) {
        this(ProcessRunner.system(), objectMapper, p -> Files.isRegularFile(p) && Files.isExecutable(p),
                System.getenv(), Clock.systemUTC());
    }

    ClaudeCodeCli(ProcessRunner runner, ObjectMapper objectMapper, Predicate<Path> isExecutable,
                  Map<String, String> baseEnv, Clock clock) {
        this.runner = runner;
        this.objectMapper = objectMapper;
        this.isExecutable = isExecutable;
        this.baseEnv = Map.copyOf(baseEnv);
        this.clock = clock;
    }

    // ─── Detection ──────────────────────────────────────────────────

    /** Locates the CLI (cached for {@link #CACHE_TTL}). {@code customPath} null/blank = auto-detect. */
    public Status detect(String customPath) {
        return detect(customPath, false);
    }

    /** As {@link #detect(String)}; {@code refresh} bypasses the cache (e.g. right after installing/signing in). */
    public Status detect(String customPath, boolean refresh) {
        String key = customPath == null ? "" : customPath.trim();
        Instant now = clock.instant();
        Cached c = refresh ? null : cache.get(key);
        if (c != null && c.at().plus(CACHE_TTL).isAfter(now)) {
            return c.status();
        }
        Status status = key.isEmpty() ? autoDetect() : checkPath(key, true);
        cache.put(key, new Cached(status, now));
        return status;
    }

    /** Forgets cached detection results (e.g. after the CLI failed to start). */
    public void invalidate() {
        cache.clear();
    }

    private Status autoDetect() {
        for (Path candidate : candidatePaths()) {
            if (isExecutable.test(candidate)) {
                return checkPath(candidate.toString(), false);
            }
        }
        String fromShell = lookUpViaLoginShell();
        if (fromShell != null) {
            return checkPath(fromShell, false);
        }
        return Status.missing(null, NOT_FOUND);
    }

    List<Path> candidatePaths() {
        List<Path> out = new ArrayList<>(List.of(Path.of("/opt/homebrew/bin/claude"), Path.of("/usr/local/bin/claude")));
        String home = home();
        if (home != null) {
            out.add(Path.of(home, ".local", "bin", "claude"));
            out.add(Path.of(home, ".claude", "local", "claude"));
            out.add(Path.of(home, ".npm-global", "bin", "claude"));
        }
        return out;
    }

    /** {@code /bin/zsh -lc 'command -v claude'} — picks up PATH from the user's shell profile. */
    private String lookUpViaLoginShell() {
        Path zsh = Path.of("/bin/zsh");
        if (!isExecutable.test(zsh)) return null;
        try {
            ProcessRunner.Result r = runner.run(List.of(zsh.toString(), "-lc", "command -v claude"), null,
                    null, processEnv(null), DETECT_TIMEOUT);
            if (r.timedOut() || r.exitCode() != 0 || r.stdout() == null) return null;
            // Profiles may print banners; the answer is the last absolute path printed.
            List<String> lines = r.stdout().lines().map(String::trim).filter(l -> l.startsWith("/")).toList();
            if (lines.isEmpty()) return null;
            String path = lines.get(lines.size() - 1);
            return isExecutable.test(Path.of(path)) ? path : null;
        } catch (IOException | RuntimeException e) {
            log.debug("Login-shell lookup of claude failed: {}", e.getMessage());
            return null;
        }
    }

    private Status checkPath(String path, boolean custom) {
        Path p;
        try {
            p = Path.of(path);
        } catch (RuntimeException e) {
            return Status.missing(path, "The Claude Code path isn't a valid path");
        }
        if (!isExecutable.test(p)) {
            return Status.missing(path, custom
                    ? "No executable Claude Code found at " + path + " — check the path in Settings → AI Planning"
                    : NOT_FOUND);
        }
        try {
            ProcessRunner.Result r = runner.run(List.of(path, "--version"), null, null, processEnv(path), DETECT_TIMEOUT);
            if (r.timedOut()) {
                return Status.missing(path, "Claude Code at " + path + " didn't respond to --version within "
                        + DETECT_TIMEOUT.toSeconds() + " seconds");
            }
            String version = firstLine(r.stdout());
            if (r.exitCode() != 0 || version.isEmpty()) {
                String detail = detail(firstNonBlank(r.stderr(), r.stdout()));
                return Status.missing(path, "Claude Code at " + path + " couldn't run (exit " + r.exitCode() + ")"
                        + (detail.isEmpty() ? "" : ": " + detail));
            }
            return Status.ok(path, version);
        } catch (IOException e) {
            return Status.missing(path, "Couldn't start Claude Code at " + path + ": " + detail(e.getMessage()));
        }
    }

    // ─── Calls ──────────────────────────────────────────────────────

    /**
     * Runs one headless prompt and returns the model's reply text (the CLI's {@code result} field).
     *
     * @throws BadRequestException with a user-presentable message on any failure
     */
    public String complete(String cliPath, String model, String systemPrompt, String userPrompt) {
        List<String> command = List.of(cliPath, "-p",
                "--output-format", "json",
                "--tools", "",
                "--no-session-persistence",
                // Don't start the user's MCP servers: they're irrelevant here and slow every call down.
                "--strict-mcp-config",
                "--model", model,
                "--system-prompt", systemPrompt);
        Path workDir = null;
        long started = System.nanoTime();
        ProcessRunner.Result r;
        try {
            workDir = Files.createTempDirectory("algorecall-claude-");
            r = runner.run(command, userPrompt == null ? "" : userPrompt, workDir, processEnv(cliPath), CALL_TIMEOUT);
        } catch (IOException e) {
            invalidate();
            log.warn("Couldn't start Claude Code at {}: {}", cliPath, e.getMessage());
            throw new BadRequestException("Couldn't start Claude Code at " + cliPath + ": " + detail(e.getMessage()));
        } finally {
            deleteQuietly(workDir);
        }
        long ms = (System.nanoTime() - started) / 1_000_000;
        if (r.timedOut()) {
            log.warn("Claude Code call timed out after {} ms (model {})", ms, model);
            throw new BadRequestException("Claude Code took too long to respond (over "
                    + CALL_TIMEOUT.toMinutes() + " minutes) — try again, or pick a faster model");
        }
        return interpret(r, model, ms);
    }

    String interpret(ProcessRunner.Result r, String model, long ms) {
        JsonNode json = parseResultJson(r.stdout());
        if (json == null) {
            String raw = firstNonBlank(r.stderr(), r.stdout());
            log.warn("Claude Code exited {} without a JSON result: {}", r.exitCode(), detail(raw));
            if (looksSignedOut(raw)) throw new BadRequestException(NOT_SIGNED_IN);
            if (r.exitCode() != 0) {
                String d = detail(raw);
                throw new BadRequestException("Claude Code failed (exit " + r.exitCode() + ")" + (d.isEmpty() ? "" : ": " + d));
            }
            throw new BadRequestException("Claude Code returned an unreadable response — try again");
        }
        boolean isError = json.path("is_error").asBoolean(false);
        String subtype = json.path("subtype").asText("");
        String result = json.path("result").isTextual() ? json.path("result").asText() : "";
        if (isError || !"success".equals(subtype)) {
            String msg = errorMessage(json, result, subtype);
            log.warn("Claude Code returned an error (subtype {}, exit {}): {}", subtype, r.exitCode(), msg);
            if (looksSignedOut(msg)) throw new BadRequestException(NOT_SIGNED_IN);
            if ("error_max_turns".equals(subtype)) {
                throw new BadRequestException("Claude Code stopped before answering — try again");
            }
            throw new BadRequestException("Claude Code returned an error" + (msg.isEmpty() ? "" : ": " + msg));
        }
        if (result.isBlank()) {
            throw new BadRequestException("Claude Code returned an empty response");
        }
        log.info("Claude Code call finished in {} ms (model {}, cost ${})", ms, model,
                json.path("total_cost_usd").asText("?"));
        return result;
    }

    private JsonNode parseResultJson(String stdout) {
        if (stdout == null || stdout.isBlank()) return null;
        JsonNode node = tryParse(stdout.trim());
        if (node != null && node.isObject()) return node;
        // Tolerate warnings printed before the JSON: use the last line that is a JSON object.
        List<String> lines = stdout.lines().map(String::trim).filter(l -> l.startsWith("{")).toList();
        for (int i = lines.size() - 1; i >= 0; i--) {
            node = tryParse(lines.get(i));
            if (node != null && node.isObject() && node.has("type")) return node;
        }
        return null;
    }

    private JsonNode tryParse(String s) {
        try {
            return objectMapper.readTree(s);
        } catch (Exception e) {
            return null;
        }
    }

    private String errorMessage(JsonNode json, String result, String subtype) {
        String msg = result;
        if (msg.isBlank() && json.path("errors").isArray()) {
            List<String> parts = new ArrayList<>();
            json.path("errors").forEach(e -> parts.add(e.isTextual() ? e.asText() : e.path("message").asText(e.toString())));
            msg = String.join("; ", parts);
        }
        if (msg.isBlank() && json.path("error").isTextual()) msg = json.path("error").asText();
        if (msg.isBlank() && !subtype.isEmpty() && !"success".equals(subtype)) msg = subtype;
        return detail(msg);
    }

    static boolean looksSignedOut(String text) {
        if (text == null) return false;
        String t = text.toLowerCase(Locale.ROOT);
        return t.contains("not logged in") || t.contains("/login") || t.contains("please log in")
                || t.contains("invalid api key") || t.contains("oauth token has expired")
                || t.contains("authentication_error") || t.contains("not signed in");
    }

    // ─── Process environment ────────────────────────────────────────

    /**
     * Inherited environment with PATH extended by Homebrew/local bin directories and the CLI's own
     * directory (where an npm install's {@code node} often lives), and HOME preserved.
     */
    Map<String, String> processEnv(String cliPath) {
        Map<String, String> env = new LinkedHashMap<>(baseEnv);
        // A nested-session marker inherited from a parent Claude Code would change CLI behaviour.
        env.remove("CLAUDECODE");
        Set<String> dirs = new LinkedHashSet<>();
        String current = env.get("PATH");
        dirs.addAll(List.of((current == null || current.isBlank() ? BASE_PATH : current).split(":")));
        dirs.addAll(List.of(EXTRA_PATH.split(":")));
        if (cliPath != null) {
            Path parent = Path.of(cliPath).getParent();
            if (parent != null) dirs.add(parent.toString());
        }
        dirs.removeIf(String::isBlank);
        env.put("PATH", String.join(":", dirs));
        String home = home();
        if (home != null) env.put("HOME", home);
        return env;
    }

    private String home() {
        String h = baseEnv.get("HOME");
        if (h == null || h.isBlank()) h = System.getProperty("user.home");
        return h == null || h.isBlank() ? null : h;
    }

    // ─── Helpers ────────────────────────────────────────────────────

    private static String firstLine(String s) {
        if (s == null) return "";
        return s.lines().map(String::trim).filter(l -> !l.isEmpty()).findFirst().orElse("");
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a : b == null ? "" : b;
    }

    private static String detail(String s) {
        if (s == null) return "";
        String t = s.replaceAll("\\s+", " ").trim();
        return t.length() > MAX_DETAIL ? t.substring(0, MAX_DETAIL) + "…" : t;
    }

    private static void deleteQuietly(Path dir) {
        if (dir == null) return;
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // best effort
                }
            });
        } catch (IOException ignored) {
            // best effort
        }
    }
}
