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
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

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
            Log.i(TAG, "Runtime and web assets verified.");
        }
    }

    public void installBionicEnvInBackground() {
        installBionicEnvInBackground(null);
    }

    public void installBionicEnvInBackground(final Runnable onReady) {
        if (!envThreadStarted.compareAndSet(false, true)) {
            return;
        }
        Thread t = new Thread(() -> {
            try {
                installBionicEnvOnce();
                if (onReady != null) {
                    onReady.run();
                }
            } catch (Throwable err) {
                envThreadStarted.set(false);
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
            ensureAptDebRewriter();
            return;
        }
        AssetManager am = appContext.getAssets();
        InputStream probe;
        try {
            probe = am.open("env/bootstrap.tar.gz");
        } catch (FileNotFoundException missing) {
            Log.i(TAG, "No bundled bootstrap.tar.gz found; skipping optional Bionic bootstrap.");
            ensureAptDebRewriter();
            return;
        }
        try (InputStream in = probe) {
            extractTarGz(in, paths.usrDir());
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
        ensureAptDebRewriter();
        Log.i(TAG, "Bionic userspace bootstrap ready at " + paths.usrDir());
    }

    private void ensureAptDebRewriter() {
        AssetManager am = appContext.getAssets();
        try {
            File libexecDir = new File(paths.usrDir(), "libexec");
            File aptConfD = new File(paths.usrDir(), "etc/apt/apt.conf.d");
            libexecDir.mkdirs();
            aptConfD.mkdirs();

            File binDst = new File(libexecDir, "zr-deb-rewrite");
            File binTmp = new File(libexecDir, ".zr-deb-rewrite.tmp");
            copySingleAsset(am, "env/zr-deb-rewrite", binTmp);
            chmodSafe(binTmp, 0755);
            if (!binTmp.renameTo(binDst)) {
                copySingleAsset(am, "env/zr-deb-rewrite", binDst);
                binTmp.delete();
            }
            chmodSafe(binDst, 0755);

            File confDst = new File(aptConfD, "99-zr-deb-rewrite.conf");
            copySingleAsset(am, "env/99-zr-deb-rewrite.conf", confDst);
            chmodSafe(confDst, 0644);

            File binLink = new File(paths.usrBinDir(), "zr-deb-rewrite");
            if (!binLink.exists()) {
                try {
                    Os.symlink("../libexec/zr-deb-rewrite", binLink.getAbsolutePath());
                } catch (Throwable ignored) {
                }
            }

            // Lock default pkg mirror to Cloudflare CDN (packages-cf.termux.dev) unless user chose one.
            File termuxEtc = new File(paths.usrDir(), "etc/termux");
            File defaultMirror = new File(termuxEtc, "mirrors/default");
            File chosenMirrors = new File(termuxEtc, "chosen_mirrors");
            if (defaultMirror.isFile() && !chosenMirrors.exists() && !isRealFile(chosenMirrors)) {
                try {
                    Os.symlink("mirrors/default", chosenMirrors.getAbsolutePath());
                    File sourcesList = new File(paths.usrDir(), "etc/apt/sources.list");
                    if (sourcesList.getParentFile() != null) sourcesList.getParentFile().mkdirs();
                    String cfSources =
                            "# Default Cloudflare CDN mirror configured by Antigravity ZR\n"
                                    + "deb https://packages-cf.termux.dev/apt/termux-main/ stable main\n";
                    try (FileOutputStream fos = new FileOutputStream(sourcesList)) {
                        fos.write(cfSources.getBytes(StandardCharsets.UTF_8));
                    }
                    chmodSafe(sourcesList, 0644);
                } catch (Throwable ignored) {
                }
            }
            Log.i(TAG, "APT com.agy.zr .deb rewriter ready at " + binDst);
        } catch (Throwable t) {
            Log.w(TAG, "APT .deb rewriter install skipped: " + t.getMessage());
        }
    }

    private static void copySingleAsset(AssetManager am, String assetPath, File dst) throws IOException {
        File parent = dst.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        try (InputStream in = am.open(assetPath);
             BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(dst), 32768)) {
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        }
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
                    if (size < 0 || size > 1048576L) {
                        throw new IOException("Invalid tar long-name header size: " + size);
                    }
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
                    if (size < 0 || size > 1048576L) {
                        throw new IOException("Invalid tar PAX header size: " + size);
                    }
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
                    if (!isAllowedSymlinkTarget(destRoot, outFile, linkName)) {
                        continue;
                    }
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
                    else if (isRealFile(outFile)) outFile.delete();
                    try (BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(outFile), 65536)) {
                        long rem = size;
                        byte[] buf = new byte[65536];
                        while (rem > 0) {
                            int want = (int) Math.min(buf.length, rem);
                            int got = gz.read(buf, 0, want);
                            if (got <= 0) {
                                throw new java.io.EOFException("Truncated tar entry: " + rel);
                            }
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

    private static boolean isAllowedSymlinkTarget(File destRoot, File linkFile, String target) {
        if (target == null || target.isEmpty() || target.indexOf('\0') >= 0) return false;
        try {
            if (target.startsWith("/")) {
                String norm = new File(target).getCanonicalPath();
                return norm.equals("/system") || norm.startsWith("/system/")
                        || norm.equals("/data/data/com.agy.zr/files/usr")
                        || norm.startsWith("/data/data/com.agy.zr/files/usr/")
                        || norm.equals("/data/user/0/com.agy.zr/files/usr")
                        || norm.startsWith("/data/user/0/com.agy.zr/files/usr/");
            }
            File parent = linkFile.getParentFile();
            if (parent == null) return false;
            String rootCanon = destRoot.getCanonicalPath();
            String resolved = new File(parent, target).getCanonicalPath();
            return resolved.equals(rootCanon) || resolved.startsWith(rootCanon + File.separator);
        } catch (Throwable ignored) {
            return false;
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
        if (f == null) return;
        // Never follow symlinks when deleting trees; also unlink dangling symlinks.
        if (isRealDirectory(f)) {
            File[] kids = f.listFiles();
            if (kids != null) {
                for (File k : kids) {
                    deleteRecursive(k);
                }
            }
        }
        if (isRealDirectory(f) || isRealFile(f) || f.exists()) {
            f.delete();
        }
    }
}
