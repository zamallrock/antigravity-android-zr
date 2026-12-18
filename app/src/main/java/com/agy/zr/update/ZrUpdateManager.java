package com.agy.zr.update;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.webkit.WebView;
import android.widget.Toast;

import com.agy.zr.BuildConfig;
import com.agy.zr.R;
import com.agy.zr.ui.MainActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Zero-Shizuku GitHub Releases OTA updater backing window.electronUpdater.
 * Downloads newer APKs in the background, verifies size/ZIP/packageName,
 * and launches Android's System PackageInstaller for in-place upgrades.
 */
public final class ZrUpdateManager {

    private static final String TAG = "ZrUpdateManager";

    public static final String STATE_IDLE = "idle";
    public static final String STATE_CHECKING = "checking for updates";
    public static final String STATE_AVAILABLE = "available for download";
    public static final String STATE_DOWNLOADING = "downloading";
    public static final String STATE_READY = "ready";

    public static final String EXTRA_APPLY_OTA = "com.agy.zr.extra.APPLY_OTA";
    public static final String EXTRA_OTA_NONCE = "com.agy.zr.extra.OTA_NONCE";
    public static final String OTA_NONCE = UUID.randomUUID().toString();

    private static final String RELEASES_URL =
            "https://api.github.com/repos/" + BuildConfig.GITHUB_REPO + "/releases/latest";
    private static final String USER_AGENT = "Antigravity-ZR-Updater/" + BuildConfig.VERSION_NAME;
    private static final long MIN_AUTO_CHECK_GAP_MS = 45_000L;
    private static final String CHANNEL_ID = "zr_updates";
    private static final int NOTIFICATION_ID = 2003;

    private static volatile ZrUpdateManager instance;

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private volatile String stateType = STATE_IDLE;
    private volatile String targetVersion = null;
    private volatile String lastNotifiedVersion = null;
    private volatile boolean checkInFlight = false;
    private volatile long lastCheckMs = 0L;
    private volatile boolean initialCheckScheduled = false;
    private volatile boolean pendingInstallAfterPermission = false;
    private volatile WeakReference<WebView> webViewRef = new WeakReference<>(null);

    private ZrUpdateManager(Context context) {
        this.appContext = context.getApplicationContext();
        restoreOrCleanStagedApk();
    }

    public static ZrUpdateManager getInstance(Context context) {
        if (instance == null) {
            synchronized (ZrUpdateManager.class) {
                if (instance == null) {
                    instance = new ZrUpdateManager(context);
                }
            }
        }
        return instance;
    }

    public static File getOtaDir(Context context) {
        File dir = new File(context.getCacheDir(), "ota_updates");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static File getStagedApkFile(Context context) {
        return new File(getOtaDir(context), "update.apk");
    }

    private static File getStagedMetaFile(Context context) {
        return new File(getOtaDir(context), "update.json");
    }

    public void attachWebView(WebView wv) {
        webViewRef = new WeakReference<>(wv);
        if (!initialCheckScheduled) {
            initialCheckScheduled = true;
            mainHandler.postDelayed(() -> checkForUpdates(false), 10_000L);
        }
    }

    public void onActivityResumed(Activity activity, WebView wv) {
        if (wv != null) {
            attachWebView(wv);
        }
        if (!STATE_IDLE.equals(stateType)) {
            pushStateToWebView();
        }
        if (pendingInstallAfterPermission) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O
                    || appContext.getPackageManager().canRequestPackageInstalls()) {
                pendingInstallAfterPermission = false;
                mainHandler.postDelayed(() -> launchSystemPackageInstaller(activity), 300L);
            }
        }
    }

    public String getInstalledVersion() {
        try {
            PackageInfo pi = appContext.getPackageManager().getPackageInfo(appContext.getPackageName(), 0);
            if (pi != null && pi.versionName != null && !pi.versionName.trim().isEmpty()) {
                return normalizeVersion(pi.versionName);
            }
        } catch (Throwable ignored) {
        }
        return normalizeVersion(BuildConfig.VERSION_NAME);
    }

    public String getStateJson() {
        try {
            JSONObject obj = new JSONObject();
            String st = this.stateType;
            String ver = this.targetVersion;
            obj.put("type", st);
            if (ver != null && !ver.isEmpty()
                    && (STATE_AVAILABLE.equals(st) || STATE_DOWNLOADING.equals(st) || STATE_READY.equals(st))) {
                JSONObject upd = new JSONObject();
                upd.put("version", ver);
                obj.put("update", upd);
            }
            return obj.toString();
        } catch (Throwable t) {
            return "{\"type\":\"idle\"}";
        }
    }

    public void checkForUpdates(final boolean manual) {
        long now = System.currentTimeMillis();
        if (checkInFlight) {
            if (manual) showToast("Checking for updates...");
            return;
        }
        if (STATE_READY.equals(stateType) && targetVersion != null && getStagedApkFile(appContext).isFile()) {
            if (manual) showToast("Update v" + targetVersion + " is ready to install");
            pushStateToWebView();
            return;
        }
        if (!manual && (now - lastCheckMs) < MIN_AUTO_CHECK_GAP_MS) {
            return;
        }
        checkInFlight = true;
        lastCheckMs = now;
        Thread worker = new Thread(() -> {
            try {
                runCheck(manual);
            } finally {
                checkInFlight = false;
            }
        }, "ZrOtaChecker");
        worker.setDaemon(true);
        worker.start();
    }

    public void applyUpdate(Activity activity) {
        cancelNotification();
        File apk = getStagedApkFile(appContext);
        if (!apk.isFile() || !isValidApkArchive(apk)) {
            checkForUpdates(true);
            return;
        }
        mainHandler.post(() -> launchSystemPackageInstaller(activity));
    }

    private void runCheck(boolean manual) {
        updateState(STATE_CHECKING, null);
        try {
            JSONObject release = fetchJson(RELEASES_URL);
            String tag = release.optString("tag_name", "").trim();
            if (tag.isEmpty()) {
                updateState(STATE_IDLE, null);
                if (manual) showToast("No GitHub release found yet");
                return;
            }
            String remoteVer = normalizeVersion(tag);
            String installedVer = getInstalledVersion();
            if (!isRemoteNewer(installedVer, remoteVer)) {
                updateState(STATE_IDLE, null);
                if (manual) showToast("Antigravity ZR is up to date (v" + installedVer + ")");
                return;
            }

            JSONObject asset = pickApkAsset(release.optJSONArray("assets"));
            if (asset == null) {
                updateState(STATE_IDLE, null);
                if (manual) showToast("Release v" + remoteVer + " has no APK asset yet");
                return;
            }
            String downloadUrl = asset.optString("browser_download_url", "");
            long expectedSize = asset.optLong("size", -1L);
            if (downloadUrl.isEmpty()) {
                updateState(STATE_IDLE, null);
                return;
            }

            File stagedApk = getStagedApkFile(appContext);
            File stagedMeta = getStagedMetaFile(appContext);
            if (stagedApk.isFile() && (expectedSize <= 0L || stagedApk.length() == expectedSize)
                    && isValidApkArchive(stagedApk)) {
                PackageInfo info = appContext.getPackageManager()
                        .getPackageArchiveInfo(stagedApk.getAbsolutePath(), 0);
                if (info != null && remoteVer.equals(normalizeVersion(info.versionName))) {
                    writeMeta(stagedMeta, remoteVer, stagedApk.length());
                    updateState(STATE_READY, remoteVer);
                    if (manual) showToast("Update v" + remoteVer + " ready to install");
                    return;
                }
            }

            updateState(STATE_AVAILABLE, remoteVer);
            updateState(STATE_DOWNLOADING, remoteVer);

            File part = new File(getOtaDir(appContext), "update.apk.part");
            if (part.exists()) part.delete();

            downloadBinary(downloadUrl, part, expectedSize);
            if (!isValidApkArchive(part)) {
                part.delete();
                throw new IllegalStateException("APK failed package verification");
            }
            if (stagedApk.exists() && !stagedApk.delete()) {
                throw new IllegalStateException("Cannot replace old staged APK");
            }
            if (!part.renameTo(stagedApk)) {
                copyFile(part, stagedApk);
                part.delete();
            }
            writeMeta(stagedMeta, remoteVer, stagedApk.length());
            updateState(STATE_READY, remoteVer);
            if (manual) showToast("Update v" + remoteVer + " ready - tap Update");
        } catch (Throwable t) {
            Log.w(TAG, "OTA check failed: " + t.getMessage());
            updateState(STATE_IDLE, null);
            if (manual) showToast("Update check failed: " + t.getMessage());
        }
    }

    private void launchSystemPackageInstaller(Activity activity) {
        try {
            Context host = activity != null ? activity : appContext;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    && !appContext.getPackageManager().canRequestPackageInstalls()) {
                pendingInstallAfterPermission = true;
                showToast("Allow 'Install unknown apps' to apply update");
                Intent perm = new Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + appContext.getPackageName()));
                if (!(host instanceof Activity)) {
                    perm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                }
                host.startActivity(perm);
                return;
            }
            pendingInstallAfterPermission = false;
            Uri uri = UpdateApkProvider.buildUpdateUri(appContext);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            intent.putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true);
            host.startActivity(intent);
        } catch (Throwable t) {
            Log.e(TAG, "PackageInstaller launch failed: " + t.getMessage());
            showToast("Cannot open installer: " + t.getMessage());
        }
    }

    private void restoreOrCleanStagedApk() {
        try {
            File apk = getStagedApkFile(appContext);
            File meta = getStagedMetaFile(appContext);
            if (!apk.exists() && !meta.exists()) return;
            String installed = getInstalledVersion();
            if (meta.isFile()) {
                JSONObject obj = new JSONObject(readSmall(meta));
                String ver = obj.optString("version", "");
                long size = obj.optLong("size", -1L);
                if (!ver.isEmpty() && isRemoteNewer(installed, ver)
                        && apk.isFile() && (size <= 0L || apk.length() == size)
                        && isValidApkArchive(apk)) {
                    this.stateType = STATE_READY;
                    this.targetVersion = ver;
                    return;
                }
            }
            if (apk.exists()) apk.delete();
            if (meta.exists()) meta.delete();
            cancelNotification();
        } catch (Throwable ignored) {
        }
    }

    private void updateState(String type, String version) {
        this.stateType = type;
        this.targetVersion = version;
        pushStateToWebView();
        if (STATE_READY.equals(type) && version != null && !version.isEmpty()) {
            postReadyNotification(version);
        }
    }

    private void pushStateToWebView() {
        final String json = getStateJson();
        mainHandler.post(() -> {
            WebView wv = webViewRef.get();
            if (wv != null) {
                try {
                    wv.evaluateJavascript(
                            "window.__zrOnUpdaterState&&window.__zrOnUpdaterState(" + json + ");",
                            null);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private void postReadyNotification(String version) {
        if (version.equals(lastNotifiedVersion)) return;
        lastNotifiedVersion = version;
        try {
            NotificationManager nm = (NotificationManager) appContext.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "App Updates", NotificationManager.IMPORTANCE_DEFAULT);
                nm.createNotificationChannel(ch);
            }
            Intent tap = new Intent(appContext, MainActivity.class);
            tap.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            tap.putExtra(EXTRA_APPLY_OTA, true);
            tap.putExtra(EXTRA_OTA_NONCE, OTA_NONCE);
            int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                    ? (PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)
                    : PendingIntent.FLAG_UPDATE_CURRENT;
            PendingIntent pi = PendingIntent.getActivity(appContext, NOTIFICATION_ID, tap, flags);

            Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(appContext, CHANNEL_ID)
                    : new Notification.Builder(appContext);
            nm.notify(NOTIFICATION_ID, b
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle("Antigravity ZR v" + version + " ready")
                    .setContentText("Tap to update without losing chats or settings.")
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .build());
        } catch (Throwable ignored) {
        }
    }

    private void cancelNotification() {
        try {
            NotificationManager nm = (NotificationManager) appContext.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIFICATION_ID);
        } catch (Throwable ignored) {
        }
    }

    private void showToast(String msg) {
        mainHandler.post(() -> {
            try {
                Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show();
            } catch (Throwable ignored) {
            }
        });
    }

    private boolean isValidApkArchive(File apk) {
        if (apk == null || !apk.isFile() || apk.length() < 1024L) return false;
        try (FileInputStream fis = new FileInputStream(apk)) {
            byte[] magic = new byte[4];
            if (fis.read(magic) != 4
                    || magic[0] != 0x50 || magic[1] != 0x4B || magic[2] != 0x03 || magic[3] != 0x04) {
                return false;
            }
        } catch (Throwable t) {
            return false;
        }
        try {
            PackageInfo pi = appContext.getPackageManager()
                    .getPackageArchiveInfo(apk.getAbsolutePath(), 0);
            return pi != null && appContext.getPackageName().equals(pi.packageName);
        } catch (Throwable t) {
            return false;
        }
    }

    public static String normalizeVersion(String raw) {
        if (raw == null) return "0.0.0";
        String s = raw.trim();
        while (s.startsWith("v") || s.startsWith("V")) s = s.substring(1).trim();
        return s.isEmpty() ? "0.0.0" : s;
    }

    public static boolean isRemoteNewer(String installed, String remote) {
        int[] a = parseParts(installed);
        int[] b = parseParts(remote);
        for (int i = 0; i < a.length; i++) {
            if (b[i] != a[i]) return b[i] > a[i];
        }
        return false;
    }

    private static int[] parseParts(String raw) {
        String v = normalizeVersion(raw);
        int plus = v.indexOf('+');
        if (plus >= 0) v = v.substring(0, plus);
        int rev = 0;
        int dash = v.indexOf('-');
        if (dash >= 0) {
            String suf = v.substring(dash + 1).replaceAll("[^0-9]", "");
            v = v.substring(0, dash);
            if (!suf.isEmpty()) {
                try {
                    rev = Integer.parseInt(suf);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        String[] segs = v.split("\\.");
        int[] out = new int[5];
        for (int i = 0; i < Math.min(segs.length, 4); i++) {
            String digits = segs[i].replaceAll("[^0-9]", "");
            if (!digits.isEmpty()) {
                try {
                    out[i] = Integer.parseInt(digits);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        out[4] = rev;
        return out;
    }

    private static JSONObject pickApkAsset(JSONArray assets) {
        if (assets == null) return null;
        JSONObject fallback = null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.optJSONObject(i);
            if (a == null) continue;
            String lower = a.optString("name", "").toLowerCase();
            if (lower.endsWith(".apk")) {
                if (lower.startsWith("antigravity")) return a;
                if (fallback == null) fallback = a;
            }
        }
        return fallback;
    }

    private static JSONObject fetchJson(String urlStr) throws Exception {
        String cur = urlStr;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(cur).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(20_000);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            try {
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) throw new IllegalStateException("Empty redirect");
                    cur = new URL(new URL(cur), loc).toString();
                    continue;
                }
                if (code != 200) throw new IllegalStateException("GitHub HTTP " + code);
                try (InputStream in = new BufferedInputStream(conn.getInputStream());
                     ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
                    return new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
                }
            } finally {
                conn.disconnect();
            }
        }
        throw new IllegalStateException("Too many redirects");
    }

    private static void downloadBinary(String urlStr, File dest, long expectedSize) throws Exception {
        String cur = urlStr;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(cur).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(20_000);
            conn.setReadTimeout(60_000);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept", "application/octet-stream, */*");
            try {
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) throw new IllegalStateException("Empty redirect");
                    cur = new URL(new URL(cur), loc).toString();
                    continue;
                }
                if (code != 200) throw new IllegalStateException("Download HTTP " + code);
                long total = 0L;
                try (InputStream in = new BufferedInputStream(conn.getInputStream(), 65536);
                     OutputStream out = new BufferedOutputStream(new FileOutputStream(dest), 65536)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        out.write(buf, 0, n);
                        total += n;
                    }
                    out.flush();
                }
                if (expectedSize > 0L && total != expectedSize) {
                    dest.delete();
                    throw new IllegalStateException("Incomplete download (" + total + "/" + expectedSize + ")");
                }
                return;
            } finally {
                conn.disconnect();
            }
        }
        throw new IllegalStateException("Too many download redirects");
    }

    private static void writeMeta(File meta, String version, long size) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("version", version);
            obj.put("size", size);
            obj.put("savedAt", System.currentTimeMillis());
            try (FileOutputStream fos = new FileOutputStream(meta)) {
                fos.write(obj.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {
        }
    }

    private static String readSmall(File f) throws Exception {
        try (FileInputStream fis = new FileInputStream(f);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) != -1) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static void copyFile(File src, File dst) throws Exception {
        try (InputStream in = new BufferedInputStream(new FileInputStream(src), 65536);
             OutputStream out = new BufferedOutputStream(new FileOutputStream(dst), 65536)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        }
    }
}
