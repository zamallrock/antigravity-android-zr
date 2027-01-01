package com.agy.zr.bridge;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;
import android.webkit.JavascriptInterface;

import com.agy.zr.BuildConfig;
import com.agy.zr.R;
import com.agy.zr.backup.BackupManager;
import com.agy.zr.core.CoreServerService;
import com.agy.zr.core.CoreState;
import com.agy.zr.core.PowerPrefs;
import com.agy.zr.runtime.ManifestVerifier;
import com.agy.zr.runtime.RuntimeInstaller;
import com.agy.zr.runtime.RuntimePaths;
import com.agy.zr.ui.MainActivity;
import com.agy.zr.update.ZrPluginUpdateManager;
import com.agy.zr.update.ZrUpdateManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Capability-wrapped JS <-> Android bridge guarded by a per-session random auth token. */
public final class ZrAndroidBridge {

    private static final String TAG = "ZrAndroidBridge";
    private static final String PREFS = "zr_prefs";
    private static final ExecutorService ASYNC_IO = Executors.newFixedThreadPool(2);

    private final MainActivity activity;
    private final String nativeBindingName = "__zrNative_" + CoreState.generateSecureHex(8);
    private final String authToken = CoreState.generateSecureHex(32);
    private final RuntimePaths paths;
    private volatile String cachedCatalogJson = null;
    private volatile long cachedCatalogAtMs = 0L;
    private volatile boolean provenanceBackfilled = false;
    public static final Object ZRAGY_CONFIG_LOCK = new Object();
    private static final java.util.concurrent.ConcurrentHashMap<String, Object> PLUGIN_INSTALL_LOCKS =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static final class CachedJson {
        final long mtime;
        final long len;
        final JSONObject obj;
        CachedJson(long mtime, long len, JSONObject obj) {
            this.mtime = mtime;
            this.len = len;
            this.obj = obj;
        }
    }

    private static final class CachedRaw {
        final long mtime;
        final long len;
        final String raw;
        CachedRaw(long mtime, long len, String raw) {
            this.mtime = mtime;
            this.len = len;
            this.raw = raw;
        }
    }

    private volatile CachedJson cachedCfg = null;
    private volatile CachedRaw cachedRobotState = null;

    public ZrAndroidBridge(MainActivity activity) {
        this.activity = activity;
        this.paths = new RuntimePaths(activity);
    }

    public String bindingName() {
        return nativeBindingName;
    }

    public String authToken() {
        return authToken;
    }

    private boolean isAuthorized(String token) {
        if (token == null) return false;
        return java.security.MessageDigest.isEqual(
                authToken.getBytes(StandardCharsets.UTF_8),
                token.getBytes(StandardCharsets.UTF_8));
    }

    @JavascriptInterface
    public void onUiReady(String token) {
        if (!isAuthorized(token)) return;
        activity.onWebUiReady();
    }

    @JavascriptInterface
    public void onUiError(String token, String msg) {
        if (!isAuthorized(token)) return;
        Log.e(TAG, "Web UI error: " + com.agy.zr.ui.ZrWebChromeClient.sanitizeLogMessage(msg));
        activity.onWebUiError(msg);
    }

    public String getAppVersion() {
        return ZrUpdateManager.getInstance(activity).getInstalledVersion();
    }

    @JavascriptInterface
    public String getAppVersion(String token) {
        return isAuthorized(token) ? getAppVersion() : "";
    }

    public String getTheme() {
        SharedPreferences sp = activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE);
        return sp.getString("theme", "dark");
    }

    @JavascriptInterface
    public String getTheme(String token) {
        return isAuthorized(token) ? getTheme() : "dark";
    }

    @JavascriptInterface
    public void setTheme(String token, String mode) {
        if (!isAuthorized(token)) return;
        String clean = "light".equals(mode) ? "light" : "dark";
        activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE)
                .edit().putString("theme", clean).apply();
        activity.applySystemBarTheme(clean);
    }

    public String getUpdateStateJson() {
        return ZrUpdateManager.getInstance(activity).getStateJson();
    }

    @JavascriptInterface
    public String getUpdateStateJson(String token) {
        return isAuthorized(token) ? getUpdateStateJson() : "{\"type\":\"idle\"}";
    }

    @JavascriptInterface
    public void checkForAppUpdates(String token, boolean manual) {
        if (!isAuthorized(token)) return;
        ZrUpdateManager.getInstance(activity).checkForUpdates(manual);
    }

    @JavascriptInterface
    public void applyAppUpdate(String token) {
        if (!isAuthorized(token)) return;
        ZrUpdateManager.getInstance(activity).applyUpdate(activity);
    }

    public static boolean isAllowedExternalUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return false;
        try {
            URI u = new URI(rawUrl.trim());
            String scheme = u.getScheme();
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                return false;
            }
            String userInfo = u.getUserInfo();
            if (userInfo != null && !userInfo.isEmpty()) {
                return false;
            }
            String host = u.getHost();
            return host != null && !host.isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean isSymlink(File f) {
        try {
            return f != null && OsConstants.S_ISLNK(Os.lstat(f.getAbsolutePath()).st_mode);
        } catch (Throwable ignored) {
            return false;
        }
    }

    @JavascriptInterface
    public void openUrl(String token, String url) {
        if (!isAuthorized(token)) return;
        if (!isAllowedExternalUrl(url)) return;
        final String cleanUrl = url.trim();
        activity.runOnUiThread(() -> {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(cleanUrl));
                activity.startActivity(i);
            } catch (Throwable t) {
                Log.w(TAG, "openUrl failed: " + t.getMessage());
            }
        });
    }

    @JavascriptInterface
    public void openAppSettings(String token) {
        if (!isAuthorized(token)) return;
        activity.runOnUiThread(() -> {
            try {
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + activity.getPackageName()));
                activity.startActivity(i);
            } catch (Throwable t) {
                Log.w(TAG, "openAppSettings failed: " + t.getMessage());
            }
        });
    }

    @JavascriptInterface
    public void relaunchApp(String token) {
        if (!isAuthorized(token)) return;
        CoreServerService.requestRelaunch(activity);
        activity.runOnUiThread(() -> activity.reloadWebUiAfterDelay(1500L));
    }

    public String getMicAccessStatus() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return "granted";
        int p = activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO);
        return p == PackageManager.PERMISSION_GRANTED ? "granted" : "prompt";
    }

    @JavascriptInterface
    public String getMicAccessStatus(String token) {
        return isAuthorized(token) ? getMicAccessStatus() : "denied";
    }

    @JavascriptInterface
    public void requestMicAccess(String token, String callbackId) {
        if (!isAuthorized(token)) return;
        activity.requestMicrophonePermission(callbackId);
    }

    public String getAppLanguage() {
        SharedPreferences sp = activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE);
        return normalizeLanguageMode(sp.getString("language_mode", "auto"));
    }

    @JavascriptInterface
    public String getAppLanguage(String token) {
        return isAuthorized(token) ? getAppLanguage() : "auto";
    }

    public String getResolvedAppLanguage() {
        String mode = getAppLanguage();
        if (!"auto".equals(mode)) return mode;
        Locale loc = Locale.getDefault();
        String lang = loc.getLanguage() != null ? loc.getLanguage().toLowerCase(Locale.US) : "en";
        String country = loc.getCountry() != null ? loc.getCountry().toUpperCase(Locale.US) : "";
        String script = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP && loc.getScript() != null
                ? loc.getScript().toLowerCase(Locale.US) : "";
        if ("in".equals(lang) || "id".equals(lang)) return "id";
        if ("es".equals(lang)) return "es";
        if ("ru".equals(lang)) return "ru";
        if ("ar".equals(lang)) return "ar";
        if ("zh".equals(lang)) {
            if ("hant".equals(script) || "TW".equals(country) || "HK".equals(country) || "MO".equals(country)) {
                return "zh-tw";
            }
            return "zh-cn";
        }
        return "en";
    }

    @JavascriptInterface
    public String getResolvedAppLanguage(String token) {
        return isAuthorized(token) ? getResolvedAppLanguage() : "en";
    }

    public String getOfficialLocaleCode() {
        String resolved = getResolvedAppLanguage();
        if ("zh-cn".equals(resolved)) return "zh-CN";
        if ("zh-tw".equals(resolved)) return "zh-TW";
        if ("ar".equals(resolved)) return "en";
        return resolved;
    }

    @JavascriptInterface
    public void setAppLanguage(String token, String mode) {
        if (!isAuthorized(token)) return;
        String clean = normalizeLanguageMode(mode);
        activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE)
                .edit().putString("language_mode", clean).apply();
    }

    private static String normalizeLanguageMode(String raw) {
        if (raw == null) return "auto";
        String m = raw.trim().toLowerCase(Locale.US).replace('_', '-');
        if ("auto".equals(m) || "en".equals(m) || "id".equals(m) || "es".equals(m)
                || "ru".equals(m) || "ar".equals(m) || "zh-cn".equals(m) || "zh-tw".equals(m)) {
            return m;
        }
        if ("in".equals(m)) return "id";
        if (m.startsWith("zh")) {
            return (m.contains("hant") || m.contains("tw") || m.contains("hk")) ? "zh-tw" : "zh-cn";
        }
        return "auto";
    }

    public String getBackupStateJson() {
        return new BackupManager(activity).getStateJson();
    }

    @JavascriptInterface
    public String getBackupStateJson(String token) {
        return isAuthorized(token) ? getBackupStateJson() : "{}";
    }

    @JavascriptInterface
    public void refreshBackupStats(String token, boolean force) {
        if (!isAuthorized(token)) return;
        new BackupManager(activity).refreshStatsAsync(force, activity::pushBackupStateToWeb);
    }

    @JavascriptInterface
    public void setBackupOptions(String token, boolean conv, boolean skills, boolean proj) {
        if (!isAuthorized(token)) return;
        BackupManager bm = new BackupManager(activity);
        bm.setOptions(conv, skills, proj);
        activity.pushBackupStateToWeb(bm.getStateJson());
    }

    @JavascriptInterface
    public String exportBackup(String token) {
        if (!isAuthorized(token)) return "{\"ok\":false,\"error\":\"unauthorized\"}";
        BackupManager bm = new BackupManager(activity);
        boolean[] opts = bm.getSavedOptions();
        return exportBackup(token, opts[0], opts[1], opts[2]);
    }

    @JavascriptInterface
    public String exportBackup(String token, boolean conv, boolean skills, boolean proj) {
        if (!isAuthorized(token)) return "{\"ok\":false,\"error\":\"unauthorized\"}";
        activity.openBackupExportPicker(conv, skills, proj);
        return "{\"ok\":true,\"started\":true}";
    }

    @JavascriptInterface
    public void restoreBackup(String token) {
        requestRestoreBackup(token);
    }

    @JavascriptInterface
    public void requestRestoreBackup(String token) {
        if (!isAuthorized(token)) return;
        activity.openBackupRestorePicker();
    }

    public String getPowerSettingsJson() {
        return PowerPrefs.toJson(activity);
    }

    @JavascriptInterface
    public String getPowerSettingsJson(String token) {
        return isAuthorized(token) ? getPowerSettingsJson() : "{}";
    }

    @JavascriptInterface
    public String setPowerSettings(String token, boolean keepAwakeAlways, boolean stopOnSwipe, int idleTimeoutMinutes) {
        if (!isAuthorized(token)) return getPowerSettingsJson();
        PowerPrefs.State state = PowerPrefs.save(activity, keepAwakeAlways, stopOnSwipe, idleTimeoutMinutes);
        CoreServerService.syncPowerSettings(activity);
        return state.toJsonString();
    }

    @JavascriptInterface
    public void reportAgentActivity(String token) {
        if (!isAuthorized(token)) return;
        CoreServerService.notifyAgentActivity();
    }

    @JavascriptInterface
    public void stopCoreAndExit(String token) {
        if (!isAuthorized(token)) return;
        CoreServerService.stopAndExit(activity);
    }

    public boolean notificationsEnabled() {
        NotificationManager nm = (NotificationManager) activity.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return false;
        if (Build.VERSION.SDK_INT >= 33
                && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        return Build.VERSION.SDK_INT < 24 || nm.areNotificationsEnabled();
    }

    @JavascriptInterface
    public boolean notificationsEnabled(String token) {
        return isAuthorized(token) && notificationsEnabled();
    }

    @JavascriptInterface
    public boolean postNotification(String token, String title, String body, String tag) {
        if (!isAuthorized(token)) return false;
        try {
            NotificationManager nm = (NotificationManager) activity.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return false;
            String chId = "zr_agent_alerts";
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                NotificationChannel ch = new NotificationChannel(
                        chId, "Antigravity ZR Alerts", NotificationManager.IMPORTANCE_DEFAULT);
                nm.createNotificationChannel(ch);
            }
            int piFlags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                    ? (PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)
                    : PendingIntent.FLAG_UPDATE_CURRENT;
            Intent launch = new Intent(activity, MainActivity.class);
            launch.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(activity, 99, launch, piFlags);
            Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(activity, chId)
                    : new Notification.Builder(activity);
            Notification n = b.setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(title != null && !title.isEmpty() ? title : BuildConfig.APP_NAME)
                    .setContentText(body != null ? body : "")
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .build();
            int notifId = tag != null && !tag.isEmpty() ? (2000 + Math.abs(tag.hashCode() % 1000)) : (int) (System.currentTimeMillis() & 0xFFFF);
            nm.notify(tag, notifId, n);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "postNotification failed: " + t.getMessage());
            return false;
        }
    }

    @JavascriptInterface
    public void cancelNotification(String token, String tag) {
        if (!isAuthorized(token)) return;
        try {
            NotificationManager nm = (NotificationManager) activity.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && tag != null && !tag.isEmpty()) {
                nm.cancel(tag, 2000 + Math.abs(tag.hashCode() % 1000));
            }
        } catch (Throwable ignored) {
        }
    }

    private static boolean isAllowedPluginArchiveUrl(String rawUrl, boolean isRedirect) {
        if (rawUrl == null || rawUrl.isEmpty()) return false;
        String lower = rawUrl.toLowerCase(Locale.US);
        if (lower.contains("..") || lower.contains("%2e") || lower.contains("%2f") || lower.contains("\\")) {
            return false;
        }
        try {
            URL u = new URL(rawUrl);
            if (!"https".equalsIgnoreCase(u.getProtocol())) return false;
            if (u.getUserInfo() != null && !u.getUserInfo().isEmpty()) return false;
            String host = u.getHost() != null ? u.getHost().toLowerCase(Locale.US) : "";
            String path = u.getPath() != null ? u.getPath() : "";
            if ("raw.githubusercontent.com".equals(host) || "github.com".equals(host)) {
                return path.startsWith("/zamallrock/antigravity-android-zr-plugins/");
            }
            if (isRedirect && ("objects.githubusercontent.com".equals(host)
                    || "release-assets.githubusercontent.com".equals(host)
                    || "codeload.github.com".equals(host))) {
                return true;
            }
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    private String lookupCatalogSha256(String pluginName, String archiveUrl) {
        String sha = lookupCatalogSha256(pluginName, archiveUrl, false);
        if (sha.isEmpty()) {
            sha = lookupCatalogSha256(pluginName, archiveUrl, true);
        }
        return sha;
    }

    private String lookupCatalogSha256(String pluginName, String archiveUrl, boolean forceRefresh) {
        try {
            String catalog = fetchPluginsCatalogJsonInternal(forceRefresh);
            if (catalog == null || catalog.isEmpty()) return "";
            JSONObject root = new JSONObject(catalog);
            JSONObject search = root.optJSONObject("search");
            JSONArray list = search != null ? search.optJSONArray("customizations") : null;
            if (list == null) return "";
            for (int i = 0; i < list.length(); i++) {
                JSONObject item = list.optJSONObject(i);
                if (item == null) continue;
                String id = item.optString("id", "");
                JSONObject src = item.optJSONObject("source");
                JSONObject arch = src != null ? src.optJSONObject("archive") : null;
                if (arch == null) continue;
                String url = arch.optString("url", "");
                if (id.endsWith("/" + pluginName) || (!archiveUrl.isEmpty() && archiveUrl.equals(url))) {
                    return ZrPluginUpdateManager.normalizeSha256(arch.optString("sha256", ""));
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    @JavascriptInterface
    public String installMarketplacePlugin(String token, String pluginName, String archiveUrl,
                                           String customizationId, String marketplace, String version) {
        return installMarketplacePluginWithHash(token, pluginName, archiveUrl, customizationId, marketplace, version, "");
    }

    @JavascriptInterface
    public String installMarketplacePluginWithHash(String token, String pluginName, String archiveUrl,
                                                   String customizationId, String marketplace, String version,
                                                   String expectedSha256) {
        if (!isAuthorized(token)) return "{\"success\":false,\"message\":\"unauthorized\"}";
        String sha = ZrPluginUpdateManager.normalizeSha256(expectedSha256);
        String catalogSha = lookupCatalogSha256(pluginName, archiveUrl != null ? archiveUrl : "");
        if (!sha.isEmpty() && !catalogSha.isEmpty() && !sha.equalsIgnoreCase(catalogSha)) {
            return "{\"success\":false,\"message\":\"sha256_mismatch_with_catalog\"}";
        }
        if (!catalogSha.isEmpty()) {
            sha = catalogSha;
        }
        return installMarketplacePluginInternal(
                pluginName, archiveUrl, customizationId, marketplace, version, sha, true, true);
    }

    private String installMarketplacePluginInternal(String pluginName, String archiveUrl,
                                                    String customizationId, String marketplace, String version,
                                                    String expectedSha256, boolean forceEnable,
                                                    boolean requireSha256) {
        if (pluginName == null
                || !pluginName.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}")
                || pluginName.contains("..")) {
            return "{\"success\":false,\"message\":\"invalid plugin name\"}";
        }
        if (!isAllowedPluginArchiveUrl(archiveUrl, false)) {
            return "{\"success\":false,\"message\":\"disallowed archive origin\"}";
        }
        String normSha = ZrPluginUpdateManager.normalizeSha256(expectedSha256);
        if (requireSha256 && normSha.isEmpty()) {
            return "{\"success\":false,\"message\":\"missing required archive sha256\"}";
        }
        if (!normSha.isEmpty() && !normSha.matches("[0-9a-f]{64}")) {
            return "{\"success\":false,\"message\":\"invalid archive checksum format\"}";
        }
        Object pluginLock = PLUGIN_INSTALL_LOCKS.computeIfAbsent(pluginName, k -> new Object());
        synchronized (pluginLock) {
        File tempZip = null;
        File stageDir = null;
        try {
            File pluginsRoot = new File(new File(paths.geminiDir(), "config"), "plugins");
            pluginsRoot.mkdirs();
            File targetDir = new File(pluginsRoot, pluginName);
            if (isSymlink(targetDir)) {
                return "{\"success\":false,\"message\":\"refusing to replace symlink plugin target\"}";
            }
            if (!pluginsRoot.getCanonicalFile().equals(targetDir.getCanonicalFile().getParentFile())) {
                return "{\"success\":false,\"message\":\"invalid plugin target\"}";
            }
            File stageBase = new File(paths.cacheDir(), "plugin_stage");
            stageBase.mkdirs();
            long uniq = System.nanoTime();
            tempZip = new File(stageBase, pluginName + "-" + uniq + ".zip");

            byte[] buf = new byte[65536];
            final long maxZipBytes = 256L * 1024L * 1024L;
            // Download full ZIP to cache with validated redirects so partial failures never touch plugins/.
            String curUrl = archiveUrl;
            HttpURLConnection conn = null;
            for (int hop = 0; hop < 6; hop++) {
                HttpURLConnection nextConn = (HttpURLConnection) new URL(curUrl).openConnection();
                nextConn.setInstanceFollowRedirects(false);
                nextConn.setConnectTimeout(15_000);
                nextConn.setReadTimeout(60_000);
                nextConn.setRequestProperty("User-Agent", "Antigravity-ZR/" + BuildConfig.VERSION_NAME);
                int code;
                try {
                    code = nextConn.getResponseCode();
                } catch (Throwable ex) {
                    nextConn.disconnect();
                    throw ex;
                }
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = nextConn.getHeaderField("Location");
                    nextConn.disconnect();
                    if (loc == null || loc.isEmpty()) throw new IllegalStateException("Empty redirect");
                    String next = new URL(new URL(curUrl), loc).toString();
                    if (!isAllowedPluginArchiveUrl(next, true)) {
                        throw new IllegalStateException("Disallowed redirect origin");
                    }
                    curUrl = next;
                    continue;
                }
                if (code != 200) {
                    nextConn.disconnect();
                    throw new IllegalStateException("Plugin download HTTP " + code);
                }
                conn = nextConn;
                break;
            }
            if (conn == null) throw new IllegalStateException("Too many redirects");
            try (InputStream in = new BufferedInputStream(conn.getInputStream(), 65536);
                 BufferedOutputStream zipOut = new BufferedOutputStream(new FileOutputStream(tempZip), 65536)) {
                int n;
                long downloaded = 0L;
                while ((n = in.read(buf)) != -1) {
                    downloaded += n;
                    if (downloaded > maxZipBytes) {
                        throw new IllegalStateException("Plugin archive exceeds 256 MB download limit");
                    }
                    zipOut.write(buf, 0, n);
                }
                zipOut.flush();
            } finally {
                conn.disconnect();
            }
            if (!normSha.isEmpty()) {
                String actualSha = ManifestVerifier.sha256File(tempZip);
                if (!normSha.equals(actualSha)) {
                    throw new IllegalStateException("Plugin archive SHA-256 mismatch");
                }
            }

            // Extract completely into a unique hidden sibling staging dir, then rename atomically so
            // language_server never observes plugin.json/mcp_config.json before bin/ is ready.
            stageDir = new File(pluginsRoot, ".zr-stage-" + pluginName + "-" + uniq);
            RuntimeInstaller.deleteRecursive(stageDir);
            stageDir.mkdirs();
            String canonRoot = stageDir.getCanonicalPath() + File.separator;

            int zipEntries = 0;
            long zipBytes = 0L;
            final int maxPluginEntries = 10_000;
            final long maxPluginBytes = 512L * 1024L * 1024L;
            try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(tempZip), 65536))) {
                ZipEntry e;
                while ((e = zis.getNextEntry()) != null) {
                    if (++zipEntries > maxPluginEntries) {
                        throw new IllegalStateException("Plugin archive exceeds entry limit");
                    }
                    String name = e.getName().replaceFirst("^/+", "");
                    if (name.isEmpty() || name.contains("..")) continue;
                    if (name.startsWith(pluginName + "/")) {
                        name = name.substring(pluginName.length() + 1);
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
                            while ((n = zis.read(buf)) != -1) {
                                zipBytes += n;
                                if (zipBytes > maxPluginBytes) {
                                    throw new IllegalStateException("Plugin archive exceeds uncompressed size limit");
                                }
                                bos.write(buf, 0, n);
                            }
                            bos.flush();
                        }
                        if (name.startsWith("bin/") || name.contains("/bin/") || name.endsWith(".sh")) {
                            try {
                                Os.chmod(out.getAbsolutePath(), 0755);
                            } catch (Throwable ignored) {
                                out.setExecutable(true, false);
                            }
                        }
                    }
                }
            }

            if (zipEntries == 0 || !new File(stageDir, "plugin.json").isFile()) {
                throw new IllegalStateException("Invalid or empty plugin archive (missing plugin.json)");
            }

            File backupDir = new File(pluginsRoot, ".zr-bak-" + pluginName + "-" + uniq);
            RuntimeInstaller.deleteRecursive(backupDir);
            boolean movedOld = targetDir.exists() && targetDir.renameTo(backupDir);
            if (!movedOld && targetDir.exists()) {
                RuntimeInstaller.deleteRecursive(targetDir);
            }
            if (!stageDir.renameTo(targetDir)) {
                if (movedOld && backupDir.exists()) {
                    backupDir.renameTo(targetDir);
                }
                throw new IllegalStateException("Failed to activate staged plugin " + pluginName);
            }
            stageDir = null;

            boolean scriptOk = runPluginInstallScript(targetDir);
            if (!scriptOk) {
                RuntimeInstaller.deleteRecursive(targetDir);
                if (movedOld && backupDir.exists()) {
                    backupDir.renameTo(targetDir);
                }
                throw new IllegalStateException("Plugin install script failed for " + pluginName);
            }
            if (backupDir.exists()) {
                RuntimeInstaller.deleteRecursive(backupDir);
            }

            String resolvedVersion = resolvePluginVersion(targetDir, version);
            recordInstalledPluginProvenance(pluginName, customizationId, marketplace, resolvedVersion, forceEnable);
            cachedCfg = null;
            if (forceEnable) {
                ZrPluginUpdateManager.removeRecentAutoUpdateForPlugin(paths.geminiDir(), pluginName);
            }

            JSONObject ok = new JSONObject();
            ok.put("success", true);
            ok.put("message", "Installed " + pluginName);
            ok.put("installDir", targetDir.getAbsolutePath());
            return ok.toString();
        } catch (Throwable t) {
            Log.e(TAG, "Plugin install failed: " + t.getMessage(), t);
            return "{\"success\":false,\"message\":" + JSONObject.quote(String.valueOf(t.getMessage())) + "}";
        } finally {
            if (tempZip != null && tempZip.exists()) tempZip.delete();
            if (stageDir != null && stageDir.exists()) RuntimeInstaller.deleteRecursive(stageDir);
        }
        }
    }

    private boolean runPluginInstallScript(File targetDir) {
        File script = new File(targetDir, "install-plugin.sh");
        if (!script.isFile() || isSymlink(script)) return true;
        try {
            String targetCanon = targetDir.getCanonicalPath() + File.separator;
            if (!script.getCanonicalPath().startsWith(targetCanon)) {
                Log.w(TAG, "install-plugin.sh blocked outside target dir: " + targetDir.getName());
                return false;
            }
            ProcessBuilder pb = new ProcessBuilder("/system/bin/sh", script.getAbsolutePath());
            pb.directory(targetDir);
            pb.redirectErrorStream(true);
            pb.redirectOutput(new File("/dev/null"));
            Map<String, String> env = pb.environment();
            String home = paths.filesDir().getAbsolutePath();
            String prefix = paths.usrDir().getAbsolutePath();
            env.put("HOME", home);
            env.put("PREFIX", prefix);
            env.put("PATH", prefix + "/bin:/system/bin");
            Process proc = pb.start();
            try {
                try { proc.getOutputStream().close(); } catch (Throwable ignored) {}
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    if (!proc.waitFor(15L, TimeUnit.SECONDS)) {
                        proc.destroy();
                        if (!proc.waitFor(2L, TimeUnit.SECONDS) && proc.isAlive()) {
                            proc.destroyForcibly();
                        }
                        return false;
                    }
                    return proc.exitValue() == 0;
                } else {
                    Thread killer = new Thread(() -> {
                        try {
                            Thread.sleep(15_000L);
                            proc.destroy();
                        } catch (InterruptedException ignored) {
                        }
                    }, "ZrPluginInstallWatchdog");
                    killer.setDaemon(true);
                    killer.start();
                    int code = proc.waitFor();
                    killer.interrupt();
                    return code == 0;
                }
            } finally {
                try { proc.getInputStream().close(); } catch (Throwable ignored) {}
                try { proc.getOutputStream().close(); } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            Log.w(TAG, "install-plugin.sh failed for " + targetDir.getName() + ": " + t.getMessage());
            return false;
        }
    }

    private String resolvePluginVersion(File targetDir, String fallbackVersion) {
        if (fallbackVersion != null && !fallbackVersion.trim().isEmpty()) {
            return fallbackVersion.trim();
        }
        File pj = new File(targetDir, "plugin.json");
        if (pj.isFile()) {
            try {
                JSONObject obj = new JSONObject(readFileUtf8(pj));
                String v = obj.optString("version", "").trim();
                if (!v.isEmpty()) return v;
            } catch (Throwable ignored) {
            }
        }
        return "1.0.0-zr";
    }

    private void recordInstalledPluginProvenance(
            String pluginName, String customizationId, String marketplace, String version, boolean forceEnable) {
        synchronized (ZrPluginUpdateManager.FILE_LOCK) {
        try {
            File configDir = new File(paths.geminiDir(), "config");
            configDir.mkdirs();
            try {
                Os.chmod(configDir.getAbsolutePath(), 0700);
            } catch (Throwable ignored) {
            }
            File configFile = new File(configDir, "config.json");
            if (isSymlink(configFile)) {
                Log.w(TAG, "recordInstalledPluginProvenance refused symlink config.json");
                return;
            }
            JSONObject root = new JSONObject();
            if (configFile.isFile() && configFile.length() > 0L) {
                try {
                    String existing = readFileUtf8(configFile).trim();
                    if (existing.startsWith("{")) {
                        root = new JSONObject(existing);
                    }
                } catch (Throwable ignored) {
                    root = new JSONObject();
                }
            }
            JSONObject pluginsObj = root.optJSONObject("plugins");
            if (pluginsObj == null) {
                pluginsObj = new JSONObject();
                root.put("plugins", pluginsObj);
            }
            JSONObject entry = pluginsObj.optJSONObject(pluginName);
            if (entry == null) {
                entry = new JSONObject();
            }
            if (forceEnable || !entry.has("enabled")) {
                entry.put("enabled", true);
            }
            JSONObject from = new JSONObject();
            from.put("id", (customizationId != null && !customizationId.isEmpty())
                    ? customizationId : ("antigravity-android-zr/plugin/" + pluginName));
            from.put("marketplace", (marketplace != null && !marketplace.isEmpty())
                    ? marketplace : "antigravity-android-zr");
            if (version != null && !version.isEmpty()) {
                from.put("version", version);
            }
            entry.put("installedFrom", from);
            pluginsObj.put(pluginName, entry);

            byte[] outBytes = (root.toString(2) + "\n").getBytes(StandardCharsets.UTF_8);
            File tmp = new File(configDir, ".config.json.tmp." + System.nanoTime());
            try {
                FileDescriptor fd = Os.open(
                        tmp.getAbsolutePath(),
                        OsConstants.O_WRONLY | OsConstants.O_CREAT | OsConstants.O_EXCL | OsConstants.O_NOFOLLOW,
                        0600);
                try {
                    try (FileOutputStream fos = new FileOutputStream(fd)) {
                        fos.write(outBytes);
                        fos.getFD().sync();
                    }
                } finally {
                    try {
                        Os.close(fd);
                    } catch (Throwable ignored) {
                    }
                }
            } catch (Throwable openErr) {
                tmp.delete();
                throw new java.io.IOException("Refusing non-atomic config write: " + openErr.getMessage(), openErr);
            }
            try {
                Os.chmod(tmp.getAbsolutePath(), 0600);
            } catch (Throwable ignored) {
            }
            if (!tmp.renameTo(configFile)) {
                tmp.delete();
                throw new java.io.IOException("Failed atomic rename into " + configFile);
            }
            try {
                Os.chmod(configFile.getAbsolutePath(), 0600);
            } catch (Throwable ignored) {
            }
        } catch (Throwable t) {
            Log.w(TAG, "recordInstalledPluginProvenance failed: " + t.getMessage());
        }
        }
    }

    private void backfillExistingZrPlugins() {
        if (provenanceBackfilled) return;
        provenanceBackfilled = true;
        try {
            if (ZrPluginUpdateManager.syncInstalledPluginsMetadata(paths.geminiDir())) {
                cachedCfg = null;
            }
        } catch (Throwable t) {
            Log.w(TAG, "backfillExistingZrPlugins skipped: " + t.getMessage());
        }
    }

    private static String readFileUtf8(File f) throws Exception {
        try (InputStream in = new BufferedInputStream(new FileInputStream(f));
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    @JavascriptInterface
    public void installMarketplacePluginAsync(String token, String callbackId, String pluginName, String archiveUrl,
                                              String customizationId, String marketplace, String version) {
        installMarketplacePluginAsyncWithHash(token, callbackId, pluginName, archiveUrl, customizationId, marketplace, version, "");
    }

    @JavascriptInterface
    public void installMarketplacePluginAsyncWithHash(String token, String callbackId, String pluginName, String archiveUrl,
                                                      String customizationId, String marketplace, String version,
                                                      String expectedSha256) {
        if (!isAuthorized(token)) {
            return;
        }
        ASYNC_IO.execute(() -> {
            String out = installMarketplacePluginWithHash(token, pluginName, archiveUrl, customizationId, marketplace, version, expectedSha256);
            activity.resolveAsyncBridgeCallback(callbackId, out);
        });
    }

    @JavascriptInterface
    public void fetchPluginsCatalogAsync(String token, String callbackId) {
        if (!isAuthorized(token)) {
            return;
        }
        ASYNC_IO.execute(() -> {
            String out = fetchPluginsCatalogJson(token);
            activity.resolveAsyncBridgeCallback(callbackId, out);
        });
    }

    @JavascriptInterface
    public String fetchPluginsCatalogJson(String token) {
        if (!isAuthorized(token)) return "";
        return fetchPluginsCatalogJsonInternal(false);
    }

    private String fetchPluginsCatalogJsonInternal(boolean forceRefresh) {
        backfillExistingZrPlugins();
        long now = System.currentTimeMillis();
        String cached = cachedCatalogJson;
        if (!forceRefresh && cached != null && !cached.isEmpty() && (now - cachedCatalogAtMs) < 300_000L) {
            return cached;
        }
        try {
            final int maxCatalogBytes = 4 * 1024 * 1024;
            String curUrl = BuildConfig.PLUGINS_CATALOG_URL;
            HttpURLConnection conn = null;
            for (int hop = 0; hop < 6; hop++) {
                if (!isAllowedPluginArchiveUrl(curUrl, hop > 0)) {
                    throw new IllegalStateException("Disallowed catalog URL");
                }
                HttpURLConnection nextConn = (HttpURLConnection) new URL(curUrl).openConnection();
                nextConn.setInstanceFollowRedirects(false);
                nextConn.setConnectTimeout(10_000);
                nextConn.setReadTimeout(15_000);
                nextConn.setRequestProperty("User-Agent", "Antigravity-ZR/" + BuildConfig.VERSION_NAME);
                int code;
                try {
                    code = nextConn.getResponseCode();
                } catch (Throwable ex) {
                    nextConn.disconnect();
                    throw ex;
                }
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = nextConn.getHeaderField("Location");
                    nextConn.disconnect();
                    if (loc == null || loc.isEmpty()) return cached != null ? cached : "";
                    curUrl = new URL(new URL(curUrl), loc).toString();
                    continue;
                }
                if (code != 200) {
                    nextConn.disconnect();
                    return cached != null ? cached : "";
                }
                conn = nextConn;
                break;
            }
            if (conn == null) return cached != null ? cached : "";
            try {
                try (InputStream in = new BufferedInputStream(conn.getInputStream());
                     ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[8192];
                    int n;
                    int total = 0;
                    while ((n = in.read(buf)) != -1) {
                        total += n;
                        if (total > maxCatalogBytes) {
                            throw new IllegalStateException("Plugins catalog exceeds 4 MB limit");
                        }
                        bos.write(buf, 0, n);
                    }
                    String body = new String(bos.toByteArray(), StandardCharsets.UTF_8);
                    cachedCatalogJson = body;
                    cachedCatalogAtMs = now;
                    return body;
                }
            } finally {
                conn.disconnect();
            }
        } catch (Throwable t) {
            Log.w(TAG, "fetchPluginsCatalogJson failed: " + t.getMessage());
            return cached != null ? cached : "";
        }
    }

    @JavascriptInterface
    public String getZrPluginUpdatesJson(String token) {
        if (!isAuthorized(token)) return "{\"updates\":[],\"recentAutoUpdates\":[]}";
        try {
            if (ZrPluginUpdateManager.syncInstalledPluginsMetadata(paths.geminiDir())) {
                cachedCfg = null;
            }
            String catalog = fetchPluginsCatalogJsonInternal(false);
            return ZrPluginUpdateManager.computePendingUpdates(paths.geminiDir(), catalog).rpcPayload.toString();
        } catch (Throwable t) {
            Log.w(TAG, "getZrPluginUpdatesJson failed: " + t.getMessage());
            return "{\"updates\":[],\"recentAutoUpdates\":[]}";
        }
    }

    @JavascriptInterface
    public void getZrPluginUpdatesAsync(String token, String callbackId) {
        if (!isAuthorized(token)) {
            return;
        }
        ASYNC_IO.execute(() -> {
            String out = getZrPluginUpdatesJson(token);
            activity.resolveAsyncBridgeCallback(callbackId, out);
        });
    }

    @JavascriptInterface
    public String dismissZrPluginAutoUpdates(String token, String idsJson) {
        if (!isAuthorized(token)) return "{\"ok\":false}";
        try {
            Set<String> ids = new HashSet<>();
            if (idsJson != null && idsJson.trim().startsWith("[")) {
                JSONArray arr = new JSONArray(idsJson);
                for (int i = 0; i < arr.length(); i++) {
                    String s = arr.optString(i, "").trim();
                    if (!s.isEmpty()) ids.add(s);
                }
            }
            ZrPluginUpdateManager.dismissAutoUpdates(paths.geminiDir(), ids);
            return "{\"ok\":true}";
        } catch (Throwable t) {
            Log.w(TAG, "dismissZrPluginAutoUpdates failed: " + t.getMessage());
            return "{\"ok\":false}";
        }
    }

    @JavascriptInterface
    public void triggerZrPluginAutoUpdate(String token, boolean force) {
        if (!isAuthorized(token)) return;
        triggerPluginAutoUpdateAsync(force);
    }

    public void triggerStartupPluginAutoUpdate() {
        triggerPluginAutoUpdateAsync(false);
    }

    private void triggerPluginAutoUpdateAsync(final boolean force) {
        ASYNC_IO.execute(() -> {
            try {
                if (ZrPluginUpdateManager.syncInstalledPluginsMetadata(paths.geminiDir())) {
                    cachedCfg = null;
                }
                String catalog = fetchPluginsCatalogJsonInternal(force);
                if (catalog == null || catalog.trim().isEmpty()) return;
                ZrPluginUpdateManager.AutoUpdateResult result = ZrPluginUpdateManager.runAutoUpdates(
                        paths.geminiDir(),
                        catalog,
                        force,
                        System.currentTimeMillis(),
                        cand -> {
                            String raw = installMarketplacePluginInternal(
                                    cand.pluginName,
                                    cand.archiveUrl,
                                    cand.customizationId,
                                    cand.marketplace,
                                    cand.catalogVersion,
                                    cand.archiveSha256,
                                    false,
                                    true);
                            try {
                                return new JSONObject(raw).optBoolean("success", false);
                            } catch (Throwable ignored) {
                                return false;
                            }
                        });
                if (!result.updatedRecords.isEmpty()) {
                    Log.i(TAG, "Auto-updated " + result.updatedRecords.size() + " ZR plugin(s)");
                    activity.pushPluginsAutoUpdatedToWeb(result.toSummaryJson().toString());
                }
            } catch (Throwable t) {
                Log.w(TAG, "triggerPluginAutoUpdateAsync failed: " + t.getMessage());
            }
        });
    }

    @JavascriptInterface
    public String getConfigJson(String token) {
        if (!isAuthorized(token)) return "{}";
        try {
            JSONObject obj = new JSONObject();
            obj.put("appName", BuildConfig.APP_NAME);
            obj.put("appFullName", BuildConfig.APP_FULL_NAME);
            obj.put("appVersion", getAppVersion());
            obj.put("coreVersion", BuildConfig.CORE_VERSION);
            obj.put("enginePort", CoreState.port());
            obj.put("csrfToken", CoreState.csrfToken());
            obj.put("githubRepo", BuildConfig.GITHUB_REPO);
            obj.put("pluginsCatalogUrl", BuildConfig.PLUGINS_CATALOG_URL);
            return obj.toString();
        } catch (Throwable t) {
            return "{}";
        }
    }

    private JSONObject readCachedConfigJson(File configFile) {
        if (configFile == null || !configFile.isFile()) return null;
        long len = configFile.length();
        if (len <= 0L || len >= 524288L) return null;
        long mtime = configFile.lastModified();
        CachedJson cur = cachedCfg;
        if (cur != null && mtime == cur.mtime && len == cur.len) {
            return cur.obj;
        }
        try {
            JSONObject parsed = new JSONObject(readFileUtf8(configFile));
            cachedCfg = new CachedJson(mtime, len, parsed);
            return parsed;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @JavascriptInterface
    public String getZrRobotState(String token) {
        if (!isAuthorized(token)) {
            return "{\"installed\":false,\"pluginEnabled\":false,\"robotEnabled\":false,\"phase\":\"idle\"}";
        }
        try {
            SharedPreferences sp = activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE);
            boolean robotEnabled = sp.getBoolean("zr_robot_enabled", true);

            File configDir = new File(paths.geminiDir(), "config");
            File pluginDir = new File(new File(configDir, "plugins"), "zr-theme");
            boolean installed = new File(pluginDir, "plugin.json").isFile();
            boolean pluginEnabled = installed;

            if (installed) {
                JSONObject cfg = readCachedConfigJson(new File(configDir, "config.json"));
                JSONObject plugins = cfg != null ? cfg.optJSONObject("plugins") : null;
                JSONObject entry = plugins != null ? plugins.optJSONObject("zr-theme") : null;
                if (entry != null && entry.has("enabled")) {
                    pluginEnabled = entry.optBoolean("enabled", true);
                }
            }

            JSONObject out = new JSONObject();
            if (installed && pluginEnabled && robotEnabled) {
                File stateFile = new File(pluginDir, "robot-state.json");
                if (stateFile.isFile()) {
                    long slen = stateFile.length();
                    if (slen > 0L && slen < 8192L) {
                        long smtime = stateFile.lastModified();
                        CachedRaw rsnap = cachedRobotState;
                        String raw = (rsnap != null && smtime == rsnap.mtime && slen == rsnap.len)
                                ? rsnap.raw
                                : null;
                        if (raw == null) {
                            try {
                                raw = readFileUtf8(stateFile).trim();
                                cachedRobotState = new CachedRaw(smtime, slen, raw);
                            } catch (Throwable ignored) {
                            }
                        }
                        if (raw != null && raw.startsWith("{")) {
                            try {
                                out = new JSONObject(raw);
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                }
            }
            File liveAsset = (installed && pluginEnabled) ? getZrRobotAssetFile() : null;
            File homeAsset = (installed && pluginEnabled) ? getZrHomeAssetFile() : null;
            out.put("installed", installed);
            out.put("pluginEnabled", pluginEnabled);
            out.put("robotEnabled", robotEnabled);
            out.put("hasLiveAsset", liveAsset != null);
            out.put("hasHomeAsset", homeAsset != null);
            out.put("assetMtime", liveAsset != null ? liveAsset.lastModified() : 0L);
            out.put("homeMtime", homeAsset != null ? homeAsset.lastModified() : 0L);
            if (!out.has("phase")) out.put("phase", "idle");
            if (!out.has("tool")) out.put("tool", "");
            if (!out.has("turns")) out.put("turns", 0);
            if (!out.has("updatedAtMs")) out.put("updatedAtMs", 0L);
            return out.toString();
        } catch (Throwable t) {
            return "{\"installed\":false,\"pluginEnabled\":false,\"robotEnabled\":false,\"hasLiveAsset\":false,\"hasHomeAsset\":false,\"phase\":\"idle\"}";
        }
    }

    public File getZrRobotAssetFile() {
        File f = getZrThemeAsset("live-zr-2b.webp");
        if (f != null) return f;
        f = getZrThemeAsset("chat-zr-2b.webp");
        return f != null ? f : getZrThemeAsset("chat-robot-2b.webp");
    }

    public File getZrRobotThinkAssetFile() {
        File f = getZrThemeAsset("live-zr-2b-think.webp");
        return f != null ? f : getZrThemeAsset("chat-robot-2b-think.webp");
    }

    public File getZrHomeAssetFile() {
        File f = getZrThemeAsset("home-zr-0-mobile.webp");
        if (f != null) return f;
        f = getZrThemeAsset("home-zr-0.webp");
        return f != null ? f : getZrThemeAsset("home-robot-0.webp");
    }

    private File getZrThemeAsset(String filename) {
        if (filename == null || filename.isEmpty() || filename.contains("/") || filename.contains("..")) {
            return null;
        }
        try {
            File configDir = new File(paths.geminiDir(), "config");
            File assetsDir = new File(new File(new File(configDir, "plugins"), "zr-theme"), "assets");
            if (!assetsDir.isDirectory() || isSymlink(assetsDir)) return null;
            File asset = new File(assetsDir, filename);
            if (isSymlink(asset) || !asset.isFile()) return null;
            if (!asset.getCanonicalPath().startsWith(assetsDir.getCanonicalPath() + File.separator)) {
                return null;
            }
            if (asset.length() > 1024L && asset.length() < 4194304L) {
                return asset;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    @JavascriptInterface
    public String setZrRobotEnabled(String token, boolean enabled) {
        if (!isAuthorized(token)) return getZrRobotState(token);
        try {
            activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE)
                    .edit()
                    .putBoolean("zr_robot_enabled", enabled)
                    .apply();
        } catch (Throwable ignored) {
        }
        return getZrRobotState(token);
    }

    @JavascriptInterface
    public String getZragyState(String token) {
        if (!isAuthorized(token)) {
            return "{\"installed\":false,\"pluginEnabled\":false,\"defaultRelay\":false,\"activeAccountId\":\"\",\"accounts\":[]}";
        }
        try {
            File configDir = new File(paths.geminiDir(), "config");
            File pluginDir = new File(new File(configDir, "plugins"), "zragy");
            boolean installed = new File(pluginDir, "plugin.json").isFile();
            boolean pluginEnabled = installed;
            if (installed) {
                JSONObject cfg = readCachedConfigJson(new File(configDir, "config.json"));
                JSONObject plugins = cfg != null ? cfg.optJSONObject("plugins") : null;
                JSONObject entry = plugins != null ? plugins.optJSONObject("zragy") : null;
                if (entry != null && entry.has("enabled")) {
                    pluginEnabled = entry.optBoolean("enabled", true);
                }
            }

            boolean defaultRelay = false;
            String activeAccountId = "";
            File zCfgFile = com.agy.zr.ui.ZragyLoginDialog.zragyConfigFile(activity);
            if (zCfgFile.isFile()) {
                try {
                    JSONObject zCfg = new JSONObject(readFileUtf8(zCfgFile));
                    defaultRelay = zCfg.optBoolean("default_relay", false);
                    activeAccountId = zCfg.optString("active_account_id", "");
                } catch (Throwable ignored) {
                }
            }

            org.json.JSONArray accountsArr = new org.json.JSONArray();
            long now = System.currentTimeMillis();
            File accDir = com.agy.zr.ui.ZragyLoginDialog.zragyAccountsDir(activity);
            File[] files = accDir.listFiles();
            if (files != null) {
                java.util.Arrays.sort(files);
                for (File f : files) {
                    if (!f.isFile() || !f.getName().endsWith(".json")) continue;
                    try {
                        JSONObject a = new JSONObject(readFileUtf8(f));
                        String id = a.optString("id", "");
                        if (id.isEmpty()) continue;
                        long cooldown = a.optLong("cooldown_until_ms", 0L);
                        String status = cooldown > now
                                ? "cooldown_429"
                                : (id.equals(activeAccountId) ? "active" : "ready");
                        JSONObject item = new JSONObject();
                        item.put("id", id);
                        item.put("email", a.optString("email", ""));
                        item.put("status", status);
                        item.put("requestsToday", a.optLong("requests_today", 0L));
                        org.json.JSONArray models = a.optJSONArray("available_models");
                        item.put("modelsCount", models != null ? models.length() : 0);
                        // NEVER expose raw cookie string to WebView JS.
                        accountsArr.put(item);
                    } catch (Throwable ignored) {
                    }
                }
            }

            JSONObject out = new JSONObject();
            out.put("installed", installed);
            out.put("pluginEnabled", pluginEnabled);
            out.put("defaultRelay", defaultRelay);
            out.put("activeAccountId", activeAccountId);
            out.put("accounts", accountsArr);
            return out.toString();
        } catch (Throwable t) {
            return "{\"installed\":false,\"pluginEnabled\":false,\"defaultRelay\":false,\"activeAccountId\":\"\",\"accounts\":[]}";
        }
    }

    @JavascriptInterface
    public void openZragyLogin(String token) {
        if (!isAuthorized(token)) return;
        activity.openZragyLoginDialog();
    }

    @JavascriptInterface
    public void importZragyCookies(String token) {
        if (!isAuthorized(token)) return;
        activity.openZragyCookiesPicker();
    }

    @JavascriptInterface
    public String setZragyActiveAccount(String token, String id) {
        if (!isAuthorized(token)) return getZragyState(token);
        synchronized (ZRAGY_CONFIG_LOCK) {
            try {
                String safeId = id != null ? id.replaceAll("[^A-Za-z0-9_-]", "") : "";
                File cfgFile = com.agy.zr.ui.ZragyLoginDialog.zragyConfigFile(activity);
                JSONObject cfg = cfgFile.isFile() ? new JSONObject(readFileUtf8(cfgFile)) : new JSONObject();
                if (!cfg.has("default_model")) cfg.put("default_model", "auto-best");
                if (!cfg.has("default_relay")) cfg.put("default_relay", false);
                cfg.put("active_account_id", safeId);
                com.agy.zr.ui.ZragyLoginDialog.writeAtomic0600(cfgFile, cfg.toString(2));
            } catch (Throwable ignored) {
            }
        }
        triggerZragySyncSkills();
        return getZragyState(token);
    }

    @JavascriptInterface
    public String removeZragyAccount(String token, String id) {
        if (!isAuthorized(token)) return getZragyState(token);
        synchronized (ZRAGY_CONFIG_LOCK) {
            try {
                String safeId = id != null ? id.replaceAll("[^A-Za-z0-9_-]", "") : "";
                if (!safeId.isEmpty()) {
                    File f = new File(com.agy.zr.ui.ZragyLoginDialog.zragyAccountsDir(activity), safeId + ".json");
                    if (f.isFile()) f.delete();
                    File cfgFile = com.agy.zr.ui.ZragyLoginDialog.zragyConfigFile(activity);
                    if (cfgFile.isFile()) {
                        JSONObject cfg = new JSONObject(readFileUtf8(cfgFile));
                        if (safeId.equals(cfg.optString("active_account_id", ""))) {
                            cfg.put("active_account_id", "");
                            com.agy.zr.ui.ZragyLoginDialog.writeAtomic0600(cfgFile, cfg.toString(2));
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        triggerZragySyncSkills();
        return getZragyState(token);
    }

    private void triggerZragySyncSkills() {
        final File zragyBin = new File(activity.getFilesDir(), ".gemini/config/plugins/zragy/bin/zragy");
        if (isSymlink(zragyBin) || !zragyBin.isFile() || !zragyBin.canExecute()) return;
        ASYNC_IO.execute(() -> {
            Process p = null;
            try {
                File prefixDir = new File(activity.getFilesDir(), "usr");
                ProcessBuilder pb = new ProcessBuilder(zragyBin.getAbsolutePath(), "sync-skills");
                pb.environment().put("HOME", activity.getFilesDir().getAbsolutePath());
                pb.environment().put("PREFIX", prefixDir.getAbsolutePath());
                pb.environment().put("PATH", prefixDir.getAbsolutePath() + "/bin:/system/bin");
                File ca = new File(prefixDir, "etc/tls/cert.pem");
                if (ca.isFile()) {
                    pb.environment().put("SSL_CERT_FILE", ca.getAbsolutePath());
                }
                pb.redirectErrorStream(true);
                pb.redirectOutput(new File("/dev/null"));
                p = pb.start();
                try { p.getOutputStream().close(); } catch (Throwable ignored) {}
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    if (!p.waitFor(15L, TimeUnit.SECONDS) && p.isAlive()) {
                        p.destroy();
                        if (!p.waitFor(2L, TimeUnit.SECONDS) && p.isAlive()) {
                            p.destroyForcibly();
                        }
                    }
                } else {
                    long deadline = System.currentTimeMillis() + 15_000L;
                    while (System.currentTimeMillis() < deadline) {
                        try { p.exitValue(); break; }
                        catch (IllegalThreadStateException e) { Thread.sleep(100L); }
                    }
                    try { p.exitValue(); } catch (IllegalThreadStateException e) { p.destroy(); }
                }
            } catch (Throwable ignored) {
                if (p != null) {
                    try { p.destroy(); } catch (Throwable ignored2) {}
                }
            } finally {
                if (p != null) {
                    try { p.getInputStream().close(); } catch (Throwable ignored) {}
                    try { p.getOutputStream().close(); } catch (Throwable ignored) {}
                }
            }
        });
    }

    @JavascriptInterface
    public String setZragyDefaultRelay(String token, boolean enabled) {
        if (!isAuthorized(token)) return getZragyState(token);
        synchronized (ZRAGY_CONFIG_LOCK) {
            try {
                File cfgFile = com.agy.zr.ui.ZragyLoginDialog.zragyConfigFile(activity);
                JSONObject cfg = cfgFile.isFile() ? new JSONObject(readFileUtf8(cfgFile)) : new JSONObject();
                if (!cfg.has("default_model")) cfg.put("default_model", "auto-best");
                if (!cfg.has("active_account_id")) cfg.put("active_account_id", "");
                cfg.put("default_relay", enabled);
                com.agy.zr.ui.ZragyLoginDialog.writeAtomic0600(cfgFile, cfg.toString(2));
            } catch (Throwable ignored) {
            }
        }
        return getZragyState(token);
    }

    private static void writeFileAtomic(File target, String content) throws Exception {
        if (isSymlink(target)) {
            throw new SecurityException("Refusing to overwrite symlink: " + target);
        }
        File parent = target.getParentFile();
        if (parent != null) {
            parent.mkdirs();
            try { Os.chmod(parent.getAbsolutePath(), 0700); } catch (Throwable ignored) {}
        }
        File tmp = new File(parent, target.getName() + ".tmp." + System.nanoTime());
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        FileDescriptor fd = Os.open(
                tmp.getAbsolutePath(),
                OsConstants.O_WRONLY | OsConstants.O_CREAT | OsConstants.O_EXCL,
                0600);
        try {
            try (FileOutputStream fos = new FileOutputStream(fd)) {
                fos.write(bytes);
                fos.getFD().sync();
            }
        } finally {
            try { Os.close(fd); } catch (Throwable ignored) {}
        }
        if (isSymlink(target)) {
            tmp.delete();
            throw new SecurityException("Refusing to overwrite symlink: " + target);
        }
        if (!tmp.renameTo(target)) {
            tmp.delete();
            throw new IllegalStateException("Atomic rename failed for " + target);
        }
        try { Os.chmod(target.getAbsolutePath(), 0600); } catch (Throwable ignored) {}
    }
}
