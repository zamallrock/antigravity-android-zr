package com.agy.zr.runtime;

import android.content.Context;

import java.io.File;

/**
 * Separates upgradable engine assets (runtime/, web/) from persistent user state
 * (.gemini/, usr/, logs/) so in-place APK upgrades never erase chats, auth, or packages.
 */
public final class RuntimePaths {

    public static final String LOADER_NAME = "libloader.so";
    public static final String CORE_NAME = "liblanguage_server.so";
    public static final String APP_DATA_DIR_NAME = "antigravity-app";

    private final File filesDir;
    private final File cacheDir;

    public RuntimePaths(Context context) {
        Context app = context.getApplicationContext();
        this.filesDir = app.getFilesDir();
        this.cacheDir = app.getCacheDir();
    }

    public File filesDir() {
        return filesDir;
    }

    public File cacheDir() {
        return cacheDir;
    }

    public File runtimeDir() {
        return new File(filesDir, "runtime");
    }

    public File binDir() {
        return new File(runtimeDir(), "bin");
    }

    public File libDir() {
        return new File(runtimeDir(), "lib");
    }

    public File certFile() {
        return new File(new File(runtimeDir(), "certs"), "ca-certificates.crt");
    }

    public File webDir() {
        return new File(filesDir, "web");
    }

    public File usrDir() {
        return new File(filesDir, "usr");
    }

    public File usrBinDir() {
        return new File(usrDir(), "bin");
    }

    public File geminiDir() {
        return new File(filesDir, ".gemini");
    }

    public File appDataDir() {
        return new File(geminiDir(), APP_DATA_DIR_NAME);
    }

    public File etcDir() {
        return new File(filesDir, "etc");
    }

    public File resolvConf() {
        return new File(etcDir(), "resolv.conf");
    }

    public File logsDir() {
        return new File(filesDir, "logs");
    }

    public File coreLogFile() {
        return new File(logsDir(), "core.log");
    }

    public File runtimeStampFile() {
        return new File(runtimeDir(), ".installed_stamp");
    }

    public File envReadyMarker() {
        return new File(usrDir(), ".zr_env_ready");
    }
}
