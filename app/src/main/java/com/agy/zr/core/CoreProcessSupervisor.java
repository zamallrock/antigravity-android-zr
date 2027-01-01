package com.agy.zr.core;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.system.Os;
import android.util.Log;

import com.agy.zr.BuildConfig;
import com.agy.zr.runtime.NetworkDnsMonitor;
import com.agy.zr.runtime.RuntimeInstaller;
import com.agy.zr.runtime.RuntimePaths;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Supervises the native glibc language_server process with readiness probing and backoff restarts. */
public final class CoreProcessSupervisor {

    private static final String TAG = "ZrCoreSupervisor";
    private static final Pattern OPEN_URL_PATTERN = Pattern.compile("^ANTIGRAVITY_OPEN_URL:\\s*(https?://\\S+)");
    private static final long[] BACKOFF_MS = {2000L, 5000L, 10000L};
    private static final long MAX_CORE_LOG_BYTES = 2L * 1024L * 1024L;

    private final Context appContext;
    private final RuntimePaths paths;
    private final RuntimeInstaller installer;
    private final NetworkDnsMonitor dnsMonitor;

    private final Object lock = new Object();
    private final AtomicInteger runGen = new AtomicInteger(0);
    private volatile boolean stopping = false;
    private volatile boolean restartRequested = false;
    private volatile Process currentProcess = null;
    private volatile long lastActivityMs = System.currentTimeMillis();
    private Thread supervisorThread = null;

    public CoreProcessSupervisor(Context context) {
        this.appContext = context.getApplicationContext();
        this.paths = new RuntimePaths(this.appContext);
        this.installer = new RuntimeInstaller(this.appContext, this.paths);
        this.dnsMonitor = new NetworkDnsMonitor(this.appContext, this.paths);
    }

    public RuntimePaths paths() {
        return paths;
    }

    public boolean isRunning() {
        Process p = currentProcess;
        return !stopping && p != null && p.isAlive();
    }

    public void touchActivity() {
        lastActivityMs = System.currentTimeMillis();
    }

    public long lastActivityMs() {
        return lastActivityMs;
    }

    public void start() {
        touchActivity();
        synchronized (lock) {
            if (supervisorThread != null && supervisorThread.isAlive() && !stopping) {
                return;
            }
            stopping = false;
            final int gen = runGen.incrementAndGet();
            supervisorThread = new Thread(() -> runLoop(gen), "ZrCoreSupervisor");
            supervisorThread.setDaemon(true);
            supervisorThread.start();
        }
    }

    public void stop() {
        Process p;
        synchronized (lock) {
            stopping = true;
            runGen.incrementAndGet();
            p = currentProcess;
            currentProcess = null;
            dnsMonitor.stop();
            CoreState.markStopped();
        }
        destroyWithFallback(p);
    }

    public void restart() {
        touchActivity();
        Process p;
        boolean needStart;
        synchronized (lock) {
            restartRequested = true;
            p = currentProcess;
            needStart = stopping || supervisorThread == null || !supervisorThread.isAlive();
            CoreState.markStopped();
        }
        destroyWithFallback(p);
        if (needStart) {
            start();
        }
    }

    private static void destroyWithFallback(Process p) {
        if (p == null) return;
        try {
            p.destroy();
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                if (!p.waitFor(2000L, TimeUnit.MILLISECONDS) && p.isAlive()) {
                    p.destroyForcibly();
                    p.waitFor(1000L, TimeUnit.MILLISECONDS);
                }
            } else {
                long deadline = System.currentTimeMillis() + 2000L;
                while (System.currentTimeMillis() < deadline) {
                    try {
                        p.exitValue();
                        return;
                    } catch (IllegalThreadStateException stillRunning) {
                        Thread.sleep(50L);
                    }
                }
                p.destroy();
            }
        } catch (Throwable ignored) {
            try {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O && p.isAlive()) {
                    p.destroyForcibly();
                }
            } catch (Throwable ignored2) {
            }
        }
    }

    private void runLoop(final int gen) {
        int consecutiveFailures = 0;
        while (!stopping && runGen.get() == gen) {
            long startedAt = System.currentTimeMillis();
            try {
                CoreState.markStatus("Verifying runtime assets...");
                installer.installCoreAndWeb();
                dnsMonitor.start();
                installer.installBionicEnvInBackground(dnsMonitor::writeNow);

                if (stopping || runGen.get() != gen) break;
                CoreState.markStatus("Starting Antigravity ZR core (v" + BuildConfig.CORE_VERSION + ")...");
                List<String> cmd = buildCoreCommand();
                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.directory(paths.filesDir());
                pb.redirectErrorStream(true);
                CoreEnvironment.apply(appContext, paths, pb);

                Process proc = pb.start();
                synchronized (lock) {
                    if (stopping || runGen.get() != gen) {
                        destroyWithFallback(proc);
                        break;
                    }
                    currentProcess = proc;
                }
                // Close stdin immediately so language_server does not wait for host metadata.
                try {
                    proc.getOutputStream().close();
                } catch (Throwable ignored) {
                }

                Thread logThread = startLogPump(proc);
                boolean ready = waitForHttpReady(proc, gen, 45_000L);
                if (ready && !stopping && runGen.get() == gen) {
                    CoreState.markReady("http://127.0.0.1:" + CoreState.port());
                } else if (!stopping && runGen.get() == gen && proc.isAlive()) {
                    CoreState.markError("Core engine timed out waiting for HTTP port " + CoreState.port());
                    destroyWithFallback(proc);
                }

                int exitCode = proc.waitFor();
                try {
                    logThread.join(1500L);
                } catch (InterruptedException ignored) {
                }
                synchronized (lock) {
                    if (currentProcess == proc) {
                        currentProcess = null;
                    }
                }
                if (runGen.get() != gen) break;
                CoreState.markStopped();

                if (stopping) {
                    break;
                }
                if (restartRequested) {
                    restartRequested = false;
                    consecutiveFailures = 0;
                    continue;
                }
                long uptime = System.currentTimeMillis() - startedAt;
                if (uptime > 60_000L) {
                    consecutiveFailures = 0;
                } else {
                    consecutiveFailures++;
                }
                long delay = consecutiveFailures <= 0
                        ? 500L
                        : BACKOFF_MS[Math.min(consecutiveFailures - 1, BACKOFF_MS.length - 1)];
                Log.w(TAG, "Core exited with code " + exitCode + "; restarting in " + delay + "ms");
                CoreState.markError("Engine exited (code " + exitCode + "). Retrying...");
                Thread.sleep(delay);
            } catch (Throwable t) {
                if (stopping || runGen.get() != gen) {
                    break;
                }
                consecutiveFailures++;
                long delay = BACKOFF_MS[Math.min(consecutiveFailures - 1, BACKOFF_MS.length - 1)];
                Log.e(TAG, "Supervisor error: " + t.getMessage(), t);
                CoreState.markError("Startup failed: " + t.getMessage());
                try {
                    Thread.sleep(delay);
                } catch (InterruptedException ie) {
                    break;
                }
            }
        }
    }

    private List<String> buildCoreCommand() {
        File loader = new File(paths.binDir(), RuntimePaths.LOADER_NAME);
        File core = new File(paths.binDir(), RuntimePaths.CORE_NAME);
        if (!loader.isFile() || !core.isFile()) {
            throw new IllegalStateException("Missing core runtime binaries in " + paths.binDir());
        }
        List<String> cmd = new ArrayList<>();
        cmd.add(loader.getAbsolutePath());
        cmd.add("--library-path");
        cmd.add(paths.libDir().getAbsolutePath());
        cmd.add(core.getAbsolutePath());
        cmd.add("--standalone");
        cmd.add("--override_ide_name");
        cmd.add("antigravity");
        cmd.add("--subclient_type");
        cmd.add("hub");
        cmd.add("--override_ide_version");
        cmd.add(BuildConfig.CORE_VERSION);
        cmd.add("--override_user_agent_name");
        cmd.add("antigravity");
        cmd.add("--https_server_port");
        cmd.add("0");
        cmd.add("--http_server_port");
        cmd.add(String.valueOf(CoreState.port()));
        cmd.add("--csrf_token");
        cmd.add(CoreState.csrfToken());
        cmd.add("--app_data_dir");
        cmd.add(RuntimePaths.APP_DATA_DIR_NAME);
        cmd.add("--web_bundle_path");
        cmd.add(paths.webDir().getAbsolutePath());
        cmd.add("--api_server_url");
        cmd.add("https://generativelanguage.googleapis.com");
        cmd.add("--cloud_code_endpoint");
        cmd.add("https://daily-cloudcode-pa.googleapis.com");
        cmd.add("--enable_sidecars");
        return cmd;
    }

    private static void enforceLogPerms(File logsDir, File logFile) {
        try {
            Os.chmod(logsDir.getAbsolutePath(), 0700);
        } catch (Throwable ignored) {
        }
        try {
            Os.chmod(logFile.getAbsolutePath(), 0600);
        } catch (Throwable ignored) {
        }
    }

    public static String redactUrlForLog(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "[redacted-url]";
        try {
            URI u = new URI(raw.trim());
            String scheme = u.getScheme();
            String host = u.getHost();
            if (scheme == null || scheme.isEmpty() || host == null || host.isEmpty()) {
                return "[redacted-url]";
            }
            return scheme + "://" + host;
        } catch (Throwable ignored) {
            return "[redacted-url]";
        }
    }

    private static boolean isSymlink(File f) {
        try {
            return f != null && android.system.OsConstants.S_ISLNK(Os.lstat(f.getAbsolutePath()).st_mode);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static BufferedWriter openCoreLog0600(File logsDir, File logFile) throws Exception {
        if (!logsDir.exists()) {
            logsDir.mkdirs();
        }
        try {
            Os.chmod(logsDir.getAbsolutePath(), 0700);
        } catch (Throwable ignored) {
        }
        if (isSymlink(logFile)) {
            throw new SecurityException("Refusing to write symlinked log: " + logFile);
        }
        java.io.FileDescriptor fd = Os.open(
                logFile.getAbsolutePath(),
                android.system.OsConstants.O_WRONLY
                        | android.system.OsConstants.O_CREAT
                        | android.system.OsConstants.O_TRUNC
                        | android.system.OsConstants.O_NOFOLLOW,
                0600);
        try {
            Os.chmod(logFile.getAbsolutePath(), 0600);
        } catch (Throwable ignored) {
        }
        final java.util.concurrent.atomic.AtomicBoolean fdClosed =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        final java.io.FileOutputStream rawOut = new java.io.FileOutputStream(fd) {
            @Override
            public void close() throws java.io.IOException {
                try {
                    super.close();
                } finally {
                    if (fdClosed.compareAndSet(false, true)) {
                        try {
                            Os.close(fd);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        };
        return new BufferedWriter(new OutputStreamWriter(rawOut, StandardCharsets.UTF_8));
    }

    private Thread startLogPump(final Process proc) {
        Thread t = new Thread(() -> {
            File logsDir = paths.logsDir();
            logsDir.mkdirs();
            File logFile = paths.coreLogFile();
            long written = 0L;
            BufferedWriter bw = null;
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
                bw = openCoreLog0600(logsDir, logFile);
                String line;
                while ((line = br.readLine()) != null) {
                    if (written > MAX_CORE_LOG_BYTES) {
                        bw.close();
                        bw = openCoreLog0600(logsDir, logFile);
                        written = 0L;
                    }
                    Matcher m = OPEN_URL_PATTERN.matcher(line);
                    boolean hasOpenUrl = m.find();
                    String safeLine = hasOpenUrl
                            ? "ANTIGRAVITY_OPEN_URL: " + redactUrlForLog(m.group(1))
                            : com.agy.zr.ui.ZrWebChromeClient.sanitizeLogMessage(line);
                    bw.write(safeLine);
                    bw.newLine();
                    bw.flush();
                    written += safeLine.length() + 1L;
                    if (hasOpenUrl) {
                        openExternalUrl(m.group(1));
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (bw != null) {
                    try {
                        bw.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }, "ZrCoreLogPump");
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static boolean isAllowedAutoOpenHost(String host) {
        if (host == null || host.isEmpty()) return false;
        String h = host.toLowerCase(java.util.Locale.US);
        return "accounts.google.com".equals(h)
                || "myaccount.google.com".equals(h)
                || "gemini.google.com".equals(h)
                || "github.com".equals(h)
                || h.endsWith(".google.com")
                || h.endsWith(".github.com");
    }

    private void openExternalUrl(String url) {
        try {
            URI u = new URI(url);
            if (!"https".equalsIgnoreCase(u.getScheme())) {
                Log.w(TAG, "Blocked non-HTTPS auto-open URL: " + redactUrlForLog(url));
                return;
            }
            if (u.getUserInfo() != null && !u.getUserInfo().isEmpty()) {
                Log.w(TAG, "Blocked userInfo auto-open URL: " + redactUrlForLog(url));
                return;
            }
            if (!isAllowedAutoOpenHost(u.getHost()) && !CoreServerService.isMainActivityVisible()) {
                Log.w(TAG, "Blocked background auto-open URL: " + redactUrlForLog(url));
                return;
            }
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            appContext.startActivity(intent);
        } catch (Throwable t) {
            Log.w(TAG, "Cannot open URL " + redactUrlForLog(url) + ": " + t.getMessage());
        }
    }

    private boolean waitForHttpReady(Process proc, int gen, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        String urlStr = "http://127.0.0.1:" + CoreState.port() + "/";
        while (!stopping && runGen.get() == gen && proc.isAlive() && System.currentTimeMillis() < deadline) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(urlStr).openConnection();
                conn.setConnectTimeout(1000);
                conn.setReadTimeout(1000);
                conn.setRequestMethod("GET");
                int code = conn.getResponseCode();
                if (code >= 200 && code < 500) {
                    return true;
                }
            } catch (Throwable ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
            try {
                Thread.sleep(300L);
            } catch (InterruptedException e) {
                return false;
            }
        }
        return false;
    }
}
