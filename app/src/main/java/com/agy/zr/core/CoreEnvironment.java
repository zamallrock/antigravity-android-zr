package com.agy.zr.core;

import android.app.ActivityManager;
import android.content.Context;

import com.agy.zr.runtime.RuntimePaths;

import java.io.File;
import java.util.Map;

/** Configures isolated environment variables for the patched language_server process. */
public final class CoreEnvironment {

    private CoreEnvironment() {
    }

    public static void apply(Context context, RuntimePaths paths, ProcessBuilder pb) {
        File files = paths.filesDir();
        File runtimeBin = paths.binDir();
        File usrBin = paths.usrBinDir();
        File localBin = new File(files, ".local/bin");
        File xdgConfig = new File(files, ".config");
        File xdgData = new File(files, ".local/share");
        localBin.mkdirs();
        xdgConfig.mkdirs();
        xdgData.mkdirs();

        Map<String, String> env = pb.environment();
        env.put("HOME", files.getAbsolutePath());
        env.put("PREFIX", paths.usrDir().getAbsolutePath());
        env.put("ANTIGRAVITY_APP_DATA_DIR", paths.appDataDir().getAbsolutePath());
        env.put("ANTIGRAVITY_SERVER_CSRF_TOKEN", CoreState.csrfToken());
        env.put("TMPDIR", paths.cacheDir().getAbsolutePath());
        env.put("SSL_CERT_FILE", paths.certFile().getAbsolutePath());
        env.put("CURL_CA_BUNDLE", paths.certFile().getAbsolutePath());
        env.put("XDG_CONFIG_HOME", xdgConfig.getAbsolutePath());
        env.put("XDG_DATA_HOME", xdgData.getAbsolutePath());
        env.put("XDG_DATA_DIRS", paths.runtimeDir().getAbsolutePath());
        env.put("LANG", "C.UTF-8");
        env.put("LC_ALL", "C.UTF-8");

        String inherited = env.get("PATH");
        String basePath = runtimeBin.getAbsolutePath()
                + ":" + usrBin.getAbsolutePath()
                + ":" + localBin.getAbsolutePath();
        env.put("PATH", basePath + (inherited != null && !inherited.isEmpty() ? ":" + inherited : ""));

        File bash = new File(usrBin, "bash");
        File supportLib = new File(paths.usrDir(), "lib/libandroid-support.so");
        boolean bashReady = paths.envReadyMarker().isFile() && bash.isFile() && supportLib.isFile();
        env.put("SHELL", bashReady ? bash.getAbsolutePath() : "/system/bin/sh");

        // Pure-Go resolver reads relative etc//resolv.conf inside filesDir.
        env.put("GODEBUG", "netdns=go");
        env.put("GOMEMLIMIT", resolveGoMemLimit(context));
        // Emits ANTIGRAVITY_OPEN_URL lines to stdout for Android browser OAuth handoff.
        env.put("ANTIGRAVITY_VSCODE_HOST", "1");
        env.put("GIT_CONFIG_NOSYSTEM", "1");

        // Prevent Android Bionic linker vars from colliding with the glibc loader.
        env.remove("LD_LIBRARY_PATH");
        env.remove("LD_PRELOAD");
    }

    private static String resolveGoMemLimit(Context context) {
        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                long totalMb = mi.totalMem / (1024L * 1024L);
                if (totalMb <= 4200) return "256MiB";
                if (totalMb <= 6400) return "384MiB";
                if (totalMb <= 8600) return "512MiB";
                return "768MiB";
            }
        } catch (Throwable ignored) {
        }
        return "384MiB";
    }
}
