package com.algorecall.ai;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Runs an external process to completion with a hard timeout. A seam so {@link ClaudeCodeCli} can be
 * tested without spawning real processes.
 */
@FunctionalInterface
public interface ProcessRunner {

    /**
     * @param command   program and arguments (never passed through a shell)
     * @param stdin     text written to the process's standard input, then closed; null = close immediately
     * @param workDir   working directory, or null to inherit
     * @param env       the complete environment for the process
     * @param timeout   after this the process tree is killed and {@link Result#timedOut()} is true
     * @throws IOException when the process can't be started (missing file, not executable, …)
     */
    Result run(List<String> command, String stdin, Path workDir, Map<String, String> env, Duration timeout)
            throws IOException;

    record Result(int exitCode, String stdout, String stderr, boolean timedOut) {
    }

    /** Real implementation backed by {@link ProcessBuilder}. */
    static ProcessRunner system() {
        return SystemProcessRunner.INSTANCE;
    }

    final class SystemProcessRunner implements ProcessRunner {
        static final SystemProcessRunner INSTANCE = new SystemProcessRunner();
        /** Grace period for output readers to drain after the process exits or is killed. */
        private static final long DRAIN_SECONDS = 5;
        /** Pipe I/O blocks, so it gets its own threads rather than the common fork-join pool. */
        private static final ExecutorService IO = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "process-io");
            t.setDaemon(true);
            return t;
        });

        private SystemProcessRunner() {
        }

        @Override
        public Result run(List<String> command, String stdin, Path workDir, Map<String, String> env, Duration timeout)
                throws IOException {
            ProcessBuilder pb = new ProcessBuilder(command);
            if (workDir != null) pb.directory(workDir.toFile());
            pb.environment().clear();
            pb.environment().putAll(env);
            if (stdin == null) pb.redirectInput(ProcessBuilder.Redirect.from(new File("/dev/null")));
            Process process = pb.start();

            // Drain stdout/stderr and feed stdin concurrently so a full pipe can never deadlock the process.
            CompletableFuture<String> out = CompletableFuture.supplyAsync(() -> readAll(process.getInputStream()), IO);
            CompletableFuture<String> err = CompletableFuture.supplyAsync(() -> readAll(process.getErrorStream()), IO);
            if (stdin != null) {
                CompletableFuture.runAsync(() -> {
                    try (OutputStream os = process.getOutputStream()) {
                        os.write(stdin.getBytes(StandardCharsets.UTF_8));
                    } catch (IOException ignored) {
                        // process exited early / closed stdin; its output explains why
                    }
                }, IO);
            }

            boolean finished;
            try {
                finished = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                destroyTree(process);
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while waiting for " + command.get(0), e);
            }
            if (!finished) {
                destroyTree(process);
            }
            String stdout = await(out);
            String stderr = await(err);
            return new Result(finished ? process.exitValue() : -1, stdout, stderr, !finished);
        }

        private static void destroyTree(Process process) {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            try {
                process.waitFor(DRAIN_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        private static String await(CompletableFuture<String> f) {
            try {
                return f.get(DRAIN_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return "";
            } catch (ExecutionException | TimeoutException e) {
                return "";
            }
        }

        private static String readAll(InputStream in) {
            try (in) {
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                in.transferTo(buf);
                return buf.toString(StandardCharsets.UTF_8);
            } catch (IOException e) {
                return "";
            }
        }
    }
}
