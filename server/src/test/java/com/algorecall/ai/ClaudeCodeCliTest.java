package com.algorecall.ai;

import com.algorecall.exception.BadRequestException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.*;

class ClaudeCodeCliTest {

    private static final String HOME = "/Users/test";
    private static final String SUCCESS = """
            {"type":"result","subtype":"success","is_error":false,"duration_ms":3900,"total_cost_usd":0.036,
             "result":"```json\\n{\\"ok\\": true}\\n```","session_id":"s1"}""";

    /** Records calls; answers via {@link #handler}. */
    private static final class FakeRunner implements ProcessRunner {
        final List<Call> calls = new ArrayList<>();
        Function<Call, Result> handler = c -> new Result(0, "2.1.288 (Claude Code)\n", "", false);

        record Call(List<String> command, String stdin, Path workDir, Map<String, String> env, Duration timeout) {
        }

        @Override
        public Result run(List<String> command, String stdin, Path workDir, Map<String, String> env, Duration timeout)
                throws IOException {
            Call call = new Call(command, stdin, workDir, env, timeout);
            calls.add(call);
            Result r = handler.apply(call);
            if (r == null) throw new IOException("error=2, No such file or directory");
            return r;
        }
    }

    private static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-12-14T10:00:00Z");

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    private final ObjectMapper om = new ObjectMapper();
    private FakeRunner runner;
    private Set<String> executables;
    private MutableClock clock;
    private ClaudeCodeCli cli;

    @BeforeEach
    void setUp() {
        runner = new FakeRunner();
        executables = new HashSet<>();
        clock = new MutableClock();
        cli = new ClaudeCodeCli(runner, om, p -> executables.contains(p.toString()),
                Map.of("HOME", HOME, "PATH", "/usr/bin:/bin:/usr/sbin:/sbin", "CLAUDECODE", "1"), clock);
    }

    private static boolean isVersion(FakeRunner.Call c) {
        return c.command().size() == 2 && c.command().get(1).equals("--version");
    }

    // ─── Detection ──────────────────────────────────────────────────

    @Test
    void detect_firstExecutableCandidateWins_andVersionIsReported() {
        executables.add(HOME + "/.local/bin/claude");
        executables.add(HOME + "/.npm-global/bin/claude");

        ClaudeCodeCli.Status st = cli.detect(null);

        assertThat(st).isEqualTo(new ClaudeCodeCli.Status(true, HOME + "/.local/bin/claude", "2.1.288 (Claude Code)", null));
        assertThat(runner.calls).hasSize(1);
        FakeRunner.Call call = runner.calls.get(0);
        assertThat(call.command()).containsExactly(HOME + "/.local/bin/claude", "--version");
        assertThat(call.timeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(call.env().get("PATH")).contains("/opt/homebrew/bin", "/usr/local/bin", HOME + "/.local/bin");
    }

    @Test
    void detect_candidateOrder() {
        assertThat(cli.candidatePaths()).extracting(Path::toString).containsExactly(
                "/opt/homebrew/bin/claude", "/usr/local/bin/claude", HOME + "/.local/bin/claude",
                HOME + "/.claude/local/claude", HOME + "/.npm-global/bin/claude");
    }

    @Test
    void detect_fallsBackToLoginShell() {
        executables.add("/bin/zsh");
        executables.add("/Users/test/.volta/bin/claude");
        runner.handler = c -> c.command().get(0).equals("/bin/zsh")
                ? new ProcessRunner.Result(0, "Welcome banner\n/Users/test/.volta/bin/claude\n", "", false)
                : new ProcessRunner.Result(0, "2.1.288 (Claude Code)", "", false);

        ClaudeCodeCli.Status st = cli.detect(null);

        assertThat(st.found()).isTrue();
        assertThat(st.path()).isEqualTo("/Users/test/.volta/bin/claude");
        assertThat(runner.calls.get(0).command()).containsExactly("/bin/zsh", "-lc", "command -v claude");
        assertThat(runner.calls.get(0).timeout()).isEqualTo(Duration.ofSeconds(5));
    }

    @Test
    void detect_notFound() {
        executables.add("/bin/zsh");
        runner.handler = c -> new ProcessRunner.Result(1, "", "", false); // command -v finds nothing

        ClaudeCodeCli.Status st = cli.detect(null);

        assertThat(st.found()).isFalse();
        assertThat(st.path()).isNull();
        assertThat(st.version()).isNull();
        assertThat(st.error()).isEqualTo(ClaudeCodeCli.NOT_FOUND);
    }

    @Test
    void detect_customPath_notExecutable_orNotRunnable() {
        ClaudeCodeCli.Status st = cli.detect("/nope/claude");
        assertThat(st.found()).isFalse();
        assertThat(st.path()).isEqualTo("/nope/claude");
        assertThat(st.error()).contains("/nope/claude");
        assertThat(runner.calls).isEmpty();

        executables.add("/broken/claude");
        runner.handler = c -> new ProcessRunner.Result(127, "", "env: node: No such file or directory", false);
        st = cli.detect("/broken/claude");
        assertThat(st.found()).isFalse();
        assertThat(st.error()).contains("exit 127").contains("node");

        executables.add("/missing-at-exec/claude");
        runner.handler = c -> null; // IOException on start
        st = cli.detect("/missing-at-exec/claude");
        assertThat(st.found()).isFalse();
        assertThat(st.error()).startsWith("Couldn't start Claude Code");
    }

    @Test
    void detect_isCachedForSixtySeconds_unlessRefreshed() {
        executables.add("/opt/homebrew/bin/claude");
        cli.detect(null);
        cli.detect(null);
        assertThat(runner.calls).hasSize(1);

        cli.detect(null, true);
        assertThat(runner.calls).hasSize(2);

        clock.now = clock.now.plusSeconds(59);
        cli.detect(null);
        assertThat(runner.calls).hasSize(2);
        clock.now = clock.now.plusSeconds(2);
        cli.detect(null);
        assertThat(runner.calls).hasSize(3);

        cli.detect("/opt/homebrew/bin/claude"); // separate cache entry per path
        assertThat(runner.calls).hasSize(4);
    }

    // ─── Calls ──────────────────────────────────────────────────────

    @Test
    void complete_success_buildsCommand_writesPromptToStdin() {
        runner.handler = c -> new ProcessRunner.Result(0, SUCCESS, "", false);

        String text = cli.complete("/opt/homebrew/bin/claude", "opus", "SYS", "a very long user prompt");

        assertThat(text).isEqualTo("```json\n{\"ok\": true}\n```");
        FakeRunner.Call call = runner.calls.get(0);
        assertThat(call.command()).containsExactly("/opt/homebrew/bin/claude", "-p", "--output-format", "json",
                "--tools", "", "--no-session-persistence", "--strict-mcp-config", "--model", "opus",
                "--system-prompt", "SYS");
        assertThat(call.command()).doesNotContain("a very long user prompt");
        assertThat(call.stdin()).isEqualTo("a very long user prompt");
        assertThat(call.timeout()).isEqualTo(Duration.ofSeconds(300));
        assertThat(call.workDir()).isNotNull();
        assertThat(call.workDir().getFileName().toString()).startsWith("algorecall-claude-");
        assertThat(call.workDir()).doesNotExist(); // cleaned up afterwards
        assertThat(call.env()).containsEntry("HOME", HOME).doesNotContainKey("CLAUDECODE");
        assertThat(call.env().get("PATH")).startsWith("/usr/bin:/bin:/usr/sbin:/sbin:/opt/homebrew/bin:/usr/local/bin");
    }

    @Test
    void complete_isError_notLoggedIn_mapsToSignInMessage() {
        runner.handler = c -> new ProcessRunner.Result(1, """
                {"type":"result","subtype":"success","is_error":true,"result":"Not logged in · Please run /login"}""",
                "", false);

        assertThatThrownBy(() -> cli.complete("/c", "sonnet", "s", "u"))
                .isInstanceOf(BadRequestException.class)
                .hasMessage(ClaudeCodeCli.NOT_SIGNED_IN);
    }

    @Test
    void complete_isError_otherwise_passesCliMessageOn() {
        runner.handler = c -> new ProcessRunner.Result(1, """
                {"type":"result","subtype":"success","is_error":true,"result":"Claude AI usage limit reached|1765000000"}""",
                "", false);
        assertThatThrownBy(() -> cli.complete("/c", "sonnet", "s", "u"))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Claude Code returned an error: Claude AI usage limit reached|1765000000");

        runner.handler = c -> new ProcessRunner.Result(1, """
                {"type":"result","subtype":"error_during_execution","is_error":true,"errors":["model not found: bogus"]}""",
                "", false);
        assertThatThrownBy(() -> cli.complete("/c", "bogus", "s", "u"))
                .hasMessageContaining("model not found: bogus");
    }

    @Test
    void complete_timeout() {
        runner.handler = c -> new ProcessRunner.Result(-1, "", "", true);
        assertThatThrownBy(() -> cli.complete("/c", "sonnet", "s", "u"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("took too long");
    }

    @Test
    void complete_cannotStart_invalidatesCache() {
        executables.add("/opt/homebrew/bin/claude");
        cli.detect(null);
        runner.handler = c -> null;

        assertThatThrownBy(() -> cli.complete("/opt/homebrew/bin/claude", "sonnet", "s", "u"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageStartingWith("Couldn't start Claude Code at /opt/homebrew/bin/claude");

        runner.handler = c -> new ProcessRunner.Result(0, "2.1.288", "", false);
        int before = runner.calls.size();
        cli.detect(null);
        assertThat(runner.calls).hasSize(before + 1);
    }

    @Test
    void complete_nonJsonOutput() {
        runner.handler = c -> new ProcessRunner.Result(0, "Here is your answer: hello", "", false);
        assertThatThrownBy(() -> cli.complete("/c", "sonnet", "s", "u"))
                .isInstanceOf(BadRequestException.class)
                .hasMessage("Claude Code returned an unreadable response — try again");

        runner.handler = c -> new ProcessRunner.Result(2, "", "error: unknown option '--strict'", false);
        assertThatThrownBy(() -> cli.complete("/c", "sonnet", "s", "u"))
                .hasMessage("Claude Code failed (exit 2): error: unknown option '--strict'");

        runner.handler = c -> new ProcessRunner.Result(1, "", "Invalid API key · Please run /login", false);
        assertThatThrownBy(() -> cli.complete("/c", "sonnet", "s", "u")).hasMessage(ClaudeCodeCli.NOT_SIGNED_IN);
    }

    @Test
    void complete_toleratesWarningLinesBeforeJson_andRejectsEmptyResult() {
        runner.handler = c -> new ProcessRunner.Result(0, "warning: something\n" + SUCCESS.replace("\n", ""), "", false);
        assertThat(cli.complete("/c", "sonnet", "s", "u")).contains("\"ok\"");

        runner.handler = c -> new ProcessRunner.Result(0,
                "{\"type\":\"result\",\"subtype\":\"success\",\"is_error\":false,\"result\":\"  \"}", "", false);
        assertThatThrownBy(() -> cli.complete("/c", "sonnet", "s", "u")).hasMessage("Claude Code returned an empty response");
    }

    // ─── Through LlmClient ──────────────────────────────────────────

    @Test
    void llmClient_claudeCode_detectsThenParsesFencedResult() {
        executables.add("/opt/homebrew/bin/claude");
        runner.handler = c -> isVersion(c)
                ? new ProcessRunner.Result(0, "2.1.288 (Claude Code)", "", false)
                : new ProcessRunner.Result(0, SUCCESS, "", false);
        LlmClient client = new LlmClient(new RestTemplate(), om, cli);

        JsonNode node = client.completeJson(AiSettings.of("claude-code", null, null, null), "SYS", "USER",
                LlmClient.Effort.LOW);

        assertThat(node.path("ok").asBoolean()).isTrue();
        FakeRunner.Call call = runner.calls.get(1);
        assertThat(call.command()).containsSequence("--model", "sonnet");
        assertThat(call.command().get(call.command().size() - 1)).isEqualTo("SYS" + LlmClient.CLAUDE_JSON_SUFFIX);
        assertThat(call.command()).doesNotContain("--effort");
    }

    @Test
    void llmClient_claudeCode_notFound() {
        LlmClient client = new LlmClient(new RestTemplate(), om, cli);
        assertThatThrownBy(() -> client.completeJson(AiSettings.of("claude-code", null, null, null, "/x/claude"), "s", "u"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("No executable Claude Code found at /x/claude");
    }

    // ─── Real process runner ────────────────────────────────────────

    @Test
    void systemRunner_pipesStdinAndCapturesOutput() throws Exception {
        ProcessRunner.Result r = ProcessRunner.system().run(List.of("/bin/sh", "-c", "cat; echo oops >&2; exit 3"),
                "hello from stdin", null, Map.of("PATH", "/usr/bin:/bin"), Duration.ofSeconds(10));
        assertThat(r.timedOut()).isFalse();
        assertThat(r.exitCode()).isEqualTo(3);
        assertThat(r.stdout()).isEqualTo("hello from stdin");
        assertThat(r.stderr()).contains("oops");
    }

    @Test
    void systemRunner_killsOnTimeout() throws Exception {
        long start = System.nanoTime();
        ProcessRunner.Result r = ProcessRunner.system().run(List.of("/bin/sh", "-c", "sleep 30"),
                null, null, Map.of("PATH", "/usr/bin:/bin"), Duration.ofMillis(300));
        assertThat(r.timedOut()).isTrue();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
    }

    @Test
    void systemRunner_missingProgram_throwsIOException() {
        assertThatThrownBy(() -> ProcessRunner.system().run(List.of("/definitely/not/here"), null, null,
                Map.of(), Duration.ofSeconds(1))).isInstanceOf(IOException.class);
    }
}
