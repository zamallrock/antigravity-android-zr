package com.agy.zr.runtime;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.res.AssetManager;
import android.system.Os;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.json.JSONObject;

/**
 * Unpacks bundled runtime/, web/, and first-boot Bionic env/ assets.
 * Preserves files/.gemini/ and files/usr/ across APK upgrades.
 */
public final class RuntimeInstaller {

    private static final String TAG = "ZrRuntimeInstaller";
    public static final Object RUNTIME_LOCK = new Object();

    private final Context appContext;
    private final RuntimePaths paths;
    private final AtomicBoolean envThreadStarted = new AtomicBoolean(false);

    public RuntimeInstaller(Context context, RuntimePaths paths) {
        this.appContext = context.getApplicationContext();
        this.paths = paths;
    }

    public void installCoreAndWeb() throws IOException {
        synchronized (RUNTIME_LOCK) {
            paths.filesDir().mkdirs();
            paths.geminiDir().mkdirs();
            paths.appDataDir().mkdirs();
            paths.logsDir().mkdirs();
            paths.etcDir().mkdirs();

            AssetManager am = appContext.getAssets();
            String manifestJson;
            try (InputStream in = am.open("runtime/manifest.json")) {
                manifestJson = ManifestVerifier.readAssetString(in);
            }
            String expectedStamp = buildStamp(manifestJson);

            if (isAlreadyInstalled(expectedStamp, manifestJson)) {
                ensureExecutableBits();
                seedDefaultZrThemeOnce(am);
                return;
            }

            Log.i(TAG, "Installing/updating runtime and web assets (" + expectedStamp + ")");
            deleteRecursive(paths.runtimeDir());
            deleteRecursive(paths.webDir());

            copyAssetTree(am, "runtime", paths.runtimeDir());
            copyAssetTree(am, "web", paths.webDir());
            ensureExecutableBits();

            ManifestVerifier.verifyRuntime(paths.runtimeDir(), manifestJson);

            try (FileOutputStream fos = new FileOutputStream(paths.runtimeStampFile())) {
                fos.write(expectedStamp.getBytes(StandardCharsets.UTF_8));
            }
            seedDefaultZrThemeOnce(am);
            Log.i(TAG, "Runtime and web assets verified.");
        }
    }

    public void installBionicEnvInBackground() {
        if (!envThreadStarted.compareAndSet(false, true)) {
            return;
        }
        Thread t = new Thread(() -> {
            try {
                installBionicEnvOnce();
            } catch (Throwable err) {
                Log.w(TAG, "Background Bionic env setup failed: " + err.getMessage());
            }
        }, "ZrEnvInstaller");
        t.setDaemon(true);
        t.start();
    }

    private void installBionicEnvOnce() throws IOException {
        File bash = new File(paths.usrBinDir(), "bash");
        File supportLib = new File(paths.usrDir(), "lib/libandroid-support.so");
        File pkgBin = new File(paths.usrBinDir(), "pkg");
        File shLink = new File(paths.usrBinDir(), "sh");
        if (paths.envReadyMarker().isFile() && bash.isFile() && supportLib.isFile() && pkgBin.isFile() && shLink.exists()) {
            return;
        }
        AssetManager am = appContext.getAssets();
        try (InputStream probe = am.open("env/bootstrap.tar.gz")) {
            extractTarGz(probe, paths.usrDir());
        } catch (IOException missing) {
            Log.i(TAG, "No bundled bootstrap.tar.gz found; skipping optional Bionic bootstrap.");
            return;
        }
        File usrBin = paths.usrBinDir();
        if (usrBin.isDirectory()) {
            File[] bins = usrBin.listFiles();
            if (bins != null) {
                for (File f : bins) {
                    if (f.isFile()) {
                        chmodSafe(f, 0755);
                    }
                }
            }
        }
        File usrLib = new File(paths.usrDir(), "lib");
        if (usrLib.isDirectory()) {
            File[] libs = usrLib.listFiles();
            if (libs != null) {
                for (File f : libs) {
                    if (f.isFile() && f.getName().contains(".so")) {
                        chmodSafe(f, 0755);
                    }
                }
            }
        }
        if (!supportLib.isFile() || !bash.isFile()) {
            throw new IOException("Bootstrap incomplete: bash=" + bash.isFile() + " libandroid-support=" + supportLib.isFile());
        }
        try (FileOutputStream fos = new FileOutputStream(paths.envReadyMarker())) {
            fos.write("ready-v2\n".getBytes(StandardCharsets.UTF_8));
        }
        Log.i(TAG, "Bionic userspace bootstrap ready at " + paths.usrDir());
    }

    private boolean isAlreadyInstalled(String expectedStamp, String manifestJson) {
        File stamp = paths.runtimeStampFile();
        if (!stamp.isFile() || !paths.webDir().isDirectory()) {
            return false;
        }
        try {
            String cur = readSmallString(stamp).trim();
            if (!expectedStamp.equals(cur)) {
                return false;
            }
            ManifestVerifier.verifyRuntime(paths.runtimeDir(), manifestJson);
            return new File(paths.webDir(), "index.html").isFile();
        } catch (Throwable t) {
            Log.w(TAG, "Existing runtime failed verification; re-extracting: " + t.getMessage());
            return false;
        }
    }

    private String buildStamp(String manifestJson) {
        long verCode = 0;
        long lastUpdate = 0;
        try {
            PackageInfo pi = appContext.getPackageManager().getPackageInfo(appContext.getPackageName(), 0);
            verCode = pi.versionCode;
            lastUpdate = pi.lastUpdateTime;
        } catch (Throwable ignored) {
        }
        return verCode + ":" + lastUpdate + ":" + manifestJson.hashCode();
    }

    private void ensureExecutableBits() {
        File bin = paths.binDir();
        if (bin.isDirectory()) {
            File[] files = bin.listFiles();
            if (files != null) {
                for (File f : files) {
                    chmodSafe(f, 0755);
                }
            }
        }
        File lib = paths.libDir();
        if (lib.isDirectory()) {
            File[] files = lib.listFiles();
            if (files != null) {
                for (File f : files) {
                    chmodSafe(f, 0755);
                }
            }
        }
    }

    private static void copyAssetTree(AssetManager am, String assetPath, File dstDir) throws IOException {
        String[] children = am.list(assetPath);
        if (children != null && children.length > 0) {
            if (!dstDir.exists() && !dstDir.mkdirs()) {
                throw new IOException("Cannot create dir: " + dstDir);
            }
            for (String child : children) {
                copyAssetTree(am, assetPath + "/" + child, new File(dstDir, child));
            }
            return;
        }
        File parent = dstDir.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        try (InputStream in = am.open(assetPath);
             BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(dstDir), 65536)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        }
    }

    private static void extractTarGz(InputStream rawIn, File destRoot) throws IOException {
        destRoot.mkdirs();
        String canonicalRoot = destRoot.getCanonicalPath() + File.separator;
        try (BufferedInputStream gz = new BufferedInputStream(new GZIPInputStream(rawIn, 65536), 65536)) {
            byte[] hdr = new byte[512];
            String pendingLongName = null;
            String pendingLongLink = null;
            while (readFully(gz, hdr, 512) == 512) {
                if (isAllZero(hdr)) {
                    break;
                }
                String name = pendingLongName != null ? pendingLongName : readCString(hdr, 0, 100);
                String prefix = readCString(hdr, 345, 155);
                if (pendingLongName == null && !prefix.isEmpty()) {
                    name = prefix + "/" + name;
                }
                pendingLongName = null;
                int mode = (int) parseOctal(hdr, 100, 8);
                long size = parseOctal(hdr, 124, 12);
                byte type = hdr[156];
                String linkName = pendingLongLink != null ? pendingLongLink : readCString(hdr, 157, 100);
                pendingLongLink = null;

                if (type == 'L' || type == 'K') {
                    byte[] longBuf = new byte[(int) size];
                    readFully(gz, longBuf, (int) size);
                    skipPadding(gz, size);
                    String str = new String(longBuf, StandardCharsets.UTF_8).replace("\0", "");
                    if (type == 'L') {
                        pendingLongName = str;
                    } else {
                        pendingLongLink = str;
                    }
                    continue;
                }
                if (type == 'x') {
                    byte[] paxBuf = new byte[(int) size];
                    readFully(gz, paxBuf, (int) size);
                    skipPadding(gz, size);
                    String[] paxFields = parsePaxHeader(paxBuf);
                    if (paxFields[0] != null) pendingLongName = paxFields[0];
                    if (paxFields[1] != null) pendingLongLink = paxFields[1];
                    continue;
                }
                if (type == 'g') {
                    skipBytes(gz, size);
                    skipPadding(gz, size);
                    continue;
                }

                String rel = name.replaceFirst("^\\./", "").replaceFirst("^/+", "");
                if (rel.isEmpty() || rel.contains("..")) {
                    skipBytes(gz, size);
                    skipPadding(gz, size);
                    continue;
                }
                File outFile = new File(destRoot, rel);
                String outCanon = outFile.getCanonicalPath();
                if (!outCanon.startsWith(canonicalRoot) && !outCanon.equals(destRoot.getCanonicalPath())) {
                    skipBytes(gz, size);
                    skipPadding(gz, size);
                    continue;
                }

                if (type == '5') {
                    if (isRealFile(outFile)) outFile.delete();
                    outFile.mkdirs();
                } else if (type == '2') {
                    File p = outFile.getParentFile();
                    if (p != null) p.mkdirs();
                    if (isRealDirectory(outFile)) deleteRecursive(outFile);
                    else outFile.delete();
                    try {
                        Os.symlink(linkName, outFile.getAbsolutePath());
                    } catch (Throwable ignored) {
                    }
                } else if (type == '0' || type == 0) {
                    File p = outFile.getParentFile();
                    if (p != null) p.mkdirs();
                    if (isRealDirectory(outFile)) deleteRecursive(outFile);
                    try (BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(outFile), 65536)) {
                        long rem = size;
                        byte[] buf = new byte[65536];
                        while (rem > 0) {
                            int want = (int) Math.min(buf.length, rem);
                            int got = gz.read(buf, 0, want);
                            if (got <= 0) break;
                            out.write(buf, 0, got);
                            rem -= got;
                        }
                    }
                    chmodSafe(outFile, mode > 0 ? (mode & 0777) : 0644);
                } else {
                    skipBytes(gz, size);
                }
                skipPadding(gz, size);
            }
        }
    }

    private static String[] parsePaxHeader(byte[] paxBuf) {
        String path = null;
        String linkPath = null;
        int off = 0;
        while (off < paxBuf.length) {
            int sp = off;
            while (sp < paxBuf.length && paxBuf[sp] != ' ') sp++;
            if (sp >= paxBuf.length) break;
            int recLen;
            try {
                recLen = Integer.parseInt(new String(paxBuf, off, sp - off, StandardCharsets.US_ASCII));
            } catch (NumberFormatException e) {
                break;
            }
            if (recLen <= 0 || off + recLen > paxBuf.length) break;
            int end = off + recLen;
            if (end > sp + 1 && paxBuf[end - 1] == '\n') end--;
            String entry = new String(paxBuf, sp + 1, end - (sp + 1), StandardCharsets.UTF_8);
            if (entry.startsWith("path=")) {
                path = entry.substring(5);
            } else if (entry.startsWith("linkpath=")) {
                linkPath = entry.substring(9);
            }
            off += recLen;
        }
        return new String[]{path, linkPath};
    }

    private static int readFully(InputStream in, byte[] buf, int len) throws IOException {
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) return off;
            off += n;
        }
        return off;
    }

    private static void skipBytes(InputStream in, long count) throws IOException {
        byte[] buf = new byte[8192];
        long rem = count;
        while (rem > 0) {
            int n = in.read(buf, 0, (int) Math.min(buf.length, rem));
            if (n <= 0) break;
            rem -= n;
        }
    }

    private static void skipPadding(InputStream in, long size) throws IOException {
        long rem = size % 512L;
        if (rem != 0) {
            skipBytes(in, 512L - rem);
        }
    }

    private static boolean isAllZero(byte[] b) {
        for (byte x : b) {
            if (x != 0) return false;
        }
        return true;
    }

    private static String readCString(byte[] b, int off, int maxLen) {
        int end = off;
        while (end < off + maxLen && b[end] != 0) {
            end++;
        }
        return new String(b, off, end - off, StandardCharsets.UTF_8);
    }

    private static long parseOctal(byte[] b, int off, int len) {
        long val = 0;
        for (int i = off; i < off + len; i++) {
            byte c = b[i];
            if (c == 0 || c == ' ') {
                if (val > 0) break;
                continue;
            }
            if (c >= '0' && c <= '7') {
                val = (val << 3) | (c - '0');
            }
        }
        return val;
    }

    private static void chmodSafe(File f, int mode) {
        try {
            Os.chmod(f.getAbsolutePath(), mode);
        } catch (Throwable t) {
            if ((mode & 0111) != 0) {
                f.setExecutable(true, false);
            }
        }
    }

    private static String readSmallString(File f) throws IOException {
        try (FileInputStream fis = new FileInputStream(f);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static boolean isRealDirectory(File f) {
        try {
            return android.system.OsConstants.S_ISDIR(Os.lstat(f.getAbsolutePath()).st_mode);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean isRealFile(File f) {
        try {
            int mode = Os.lstat(f.getAbsolutePath()).st_mode;
            return android.system.OsConstants.S_ISREG(mode) || android.system.OsConstants.S_ISLNK(mode);
        } catch (Throwable t) {
            return false;
        }
    }

    public static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) {
                    deleteRecursive(k);
                }
            }
        }
        f.delete();
    }

    /** Seeds bundled ZR Theme once on fresh install (enabled + ZR Obsidian default) without overriding later user choices. */
    private void seedDefaultZrThemeOnce(AssetManager am) {
        File configDir = new File(paths.geminiDir(), "config");
        File marker = new File(configDir, ".zr_default_theme_seeded");
        if (marker.isFile()) return;

        File pluginsRoot = new File(configDir, "plugins");
        File targetDir = new File(pluginsRoot, "zr-theme");
        File stageDir = null;
        try {
            configDir.mkdirs();
            pluginsRoot.mkdirs();

            if (!new File(targetDir, "plugin.json").isFile()) {
                InputStream zipStream;
                try {
                    zipStream = am.open("defaults/zr-theme.zip");
                } catch (IOException missing) {
                    return;
                }
                stageDir = new File(pluginsRoot, ".zr-stage-zr-theme");
                deleteRecursive(stageDir);
                stageDir.mkdirs();
                String canonRoot = stageDir.getCanonicalPath() + File.separator;
                byte[] buf = new byte[65536];
                try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(zipStream, 65536))) {
                    ZipEntry e;
                    while ((e = zis.getNextEntry()) != null) {
                        String name = e.getName().replaceFirst("^/+", "");
                        if (name.isEmpty() || name.contains("..")) continue;
                        if (name.startsWith("zr-theme/")) {
                            name = name.substring("zr-theme/".length());
                        }
                        if (name.isEmpty()) continue;
                        File out = new File(stageDir, name);
                        if (!out.getCanonicalPath().startsWith(canonRoot)) continue;
                        if (e.isDirectory()) {
                            out.mkdirs();
                        } else {
                            File p = out.getParentFile();
                            if (p != null) p.mkdirs();
                            try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(out), 65536)) {
                                int n;
                                while ((n = zis.read(buf)) != -1) bos.write(buf, 0, n);
                                bos.flush();
                            }
                            if (name.startsWith("bin/") || name.contains("/bin/") || name.endsWith(".sh")) {
                                chmodSafe(out, 0755);
                            }
                        }
                    }
                }
                deleteRecursive(targetDir);
                if (!stageDir.renameTo(targetDir)) {
                    throw new IOException("Failed to activate default zr-theme");
                }
                stageDir = null;
            }

            String ver = "1.0.12";
            File pj = new File(targetDir, "plugin.json");
            if (pj.isFile()) {
                try {
                    JSONObject pObj = new JSONObject(readSmallString(pj));
                    String v = pObj.optString("version", "").trim();
                    if (!v.isEmpty()) ver = v;
                } catch (Throwable ignored) {
                }
            }

            File configFile = new File(configDir, "config.json");
            JSONObject root = new JSONObject();
            if (configFile.isFile() && configFile.length() > 0L) {
                try {
                    String raw = readSmallString(configFile).trim();
                    if (raw.startsWith("{")) root = new JSONObject(raw);
                } catch (Throwable ignored) {
                    root = new JSONObject();
                }
            }

            JSONObject pluginsObj = root.optJSONObject("plugins");
            if (pluginsObj == null) {
                pluginsObj = new JSONObject();
                root.put("plugins", pluginsObj);
            }
            if (!pluginsObj.has("zr-theme")) {
                JSONObject entry = new JSONObject();
                entry.put("enabled", true);
                JSONObject from = new JSONObject();
                from.put("id", "antigravity-android-zr/plugin/zr-theme");
                from.put("marketplace", "antigravity-android-zr");
                from.put("version", ver);
                entry.put("installedFrom", from);
                pluginsObj.put("zr-theme", entry);
            }

            JSONObject userSettings = root.optJSONObject("userSettings");
            if (userSettings == null) {
                userSettings = new JSONObject();
                root.put("userSettings", userSettings);
            }
            if (!userSettings.has("pluginThemeDark")) {
                JSONObject themeDark = new JSONObject();
                themeDark.put("preset", "ZR Obsidian");
                themeDark.put("background", "#0E0F16");
                themeDark.put("primary", "#8B5CF6");
                userSettings.put("pluginThemeDark", themeDark);
            }

            byte[] outBytes = (root.toString(2) + "\n").getBytes(StandardCharsets.UTF_8);
            File tmp = new File(configDir, ".config.json.tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(outBytes);
                fos.getFD().sync();
            }
            if (!tmp.renameTo(configFile)) {
                try (FileOutputStream fos = new FileOutputStream(configFile)) {
                    fos.write(outBytes);
                }
                tmp.delete();
            }

            try (FileOutputStream fos = new FileOutputStream(marker)) {
                fos.write(("seeded:" + ver + "\n").getBytes(StandardCharsets.UTF_8));
            }
            Log.i(TAG, "Seeded default ZR Theme (v" + ver + ", ZR Obsidian active)");
        } catch (Throwable t) {
            Log.w(TAG, "Default ZR Theme seed skipped: " + t.getMessage());
        } finally {
            if (stageDir != null && stageDir.exists()) {
                deleteRecursive(stageDir);
            }
        }
    }
}
