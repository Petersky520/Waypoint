package dev.waypoint.mock;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Minimal su command wrapper for Root-mode mock location setup and cleanup. */
final class RootController {
    private static final long CHECK_TIMEOUT_MS = 3_000L;
    private static final long COMMAND_TIMEOUT_MS = 5_000L;

    record Result(int exitCode, String stdout, String stderr) {
        boolean ok() { return exitCode == 0; }
    }

    record Probe(boolean granted, String message) {}

    interface Shell {
        Result run(String command, long timeoutMs);
    }

    private static final Shell SYSTEM_SHELL = RootController::execSu;
    private final Shell shell;

    RootController() {
        this(SYSTEM_SHELL);
    }

    RootController(Shell shell) {
        this.shell = shell == null ? SYSTEM_SHELL : shell;
    }

    Probe probe() {
        Result result = shell.run("id", CHECK_TIMEOUT_MS);
        if (result != null && result.ok() && result.stdout() != null && result.stdout().contains("uid=0")) {
            return new Probe(true, "Root 权限可用");
        }
        return new Probe(false, "未获取到 Root 权限，请在 Magisk / KernelSU / SukiSU 中授予「迹点」权限");
    }

    boolean hasRoot() {
        return probe().granted();
    }

    boolean grantMockLocation(String packageName) {
        String pkg = validatePackage(packageName);
        Result result = shell.run(
            "cmd appops set " + pkg + " android:mock_location allow || appops set " + pkg + " android:mock_location allow",
            COMMAND_TIMEOUT_MS);
        return result != null && result.ok();
    }

    boolean revokeMockLocation(String packageName) {
        String pkg = validatePackage(packageName);
        Result result = shell.run(
            "cmd appops set " + pkg + " android:mock_location default || appops set " + pkg + " android:mock_location default",
            COMMAND_TIMEOUT_MS);
        return result != null && result.ok();
    }

    static String validatePackage(String packageName) {
        if (packageName == null || !packageName.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")) {
            throw new IllegalArgumentException("Invalid package name");
        }
        return packageName;
    }

    private static Result execSu(String command, long timeoutMs) {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", command).start();
            StreamGobbler out = new StreamGobbler(process.getInputStream());
            StreamGobbler err = new StreamGobbler(process.getErrorStream());
            Thread outThread = new Thread(out, "WaypointSuOut");
            Thread errThread = new Thread(err, "WaypointSuErr");
            outThread.start();
            errThread.start();
            boolean finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                return new Result(-1, "", "timeout");
            }
            outThread.join(500);
            errThread.join(500);
            return new Result(process.exitValue(), out.text(), err.text());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            if (process != null) process.destroyForcibly();
            return new Result(-1, "", "interrupted");
        } catch (IOException | RuntimeException e) {
            if (process != null) process.destroyForcibly();
            return new Result(-1, "", e.getMessage() == null ? "" : e.getMessage());
        }
    }

    private static final class StreamGobbler implements Runnable {
        private final InputStream input;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();

        StreamGobbler(InputStream input) {
            this.input = input;
        }

        @Override public void run() {
            byte[] chunk = new byte[1024];
            try (InputStream in = input) {
                int n;
                while ((n = in.read(chunk)) != -1) {
                    if (buffer.size() < 8192) {
                        buffer.write(chunk, 0, Math.min(n, 8192 - buffer.size()));
                    }
                }
            } catch (IOException ignored) {}
        }

        String text() {
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
