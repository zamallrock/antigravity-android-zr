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
import android.util.Log;
import android.webkit.JavascriptInterface;

import com.agy.zr.BuildConfig;
import com.agy.zr.R;
import com.agy.zr.backup.BackupManager;
import com.agy.zr.core.CoreServerService;
import com.agy.zr.core.CoreState;
import com.agy.zr.core.PowerPrefs;
import com.agy.zr.runtime.RuntimeInstaller;
import com.agy.zr.runtime.RuntimePaths;
import com.agy.zr.ui.MainActivity;
import com.agy.zr.update.ZrUpdateManager;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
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

    private static final String[] KNOWN_ZR_PLUGINS = {
            "github", "zr-remotion", "zr-video-studio", "peakcut", "craft-anything", "zr-office", "zr-ponytail", "zr-theme", "zragy"
    };

    private final MainActivity activity;
    private final String nativeBindingName = "__zrNative_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    private final String authToken = UUID.randomUUID().toString();
    private final RuntimePaths paths;
    private volatile String cachedCatalogJson = null;
    private volatile long cachedCatalogAtMs = 0L;
    private volatile boolean provenanceBackfilled = false;
    private volatile long cachedCfgMtime = -1L;
    private volatile long cachedCfgLen = -1L;
    private volatile JSONObject cachedCfgObj = null;
    private volatile long cachedRobotStateMtime = -1L;
    private volatile long cachedRobotStateLen = -1L;
    private volatile String cachedRobotStateRaw = null;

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
        return authToken.equals(token);
    }

    @JavascriptInterface
    public void onUiReady(String token) {
        if (!isAuthorized(token)) return;
        activity.onWebUiReady();
    }

    @JavascriptInterface
    public void onUiError(String token, String msg) {
        if (!isAuthorized(token)) return;
        Log.e(TAG, "Web UI error: " + msg);
        activity.onWebUiError(msg);
    }

    @JavascriptInterface
    public String getAppVersion() {
        return ZrUpdateManager.getInstance(activity).getInstalledVersion();
    }

    @JavascriptInterface
    public String getTheme() {
        SharedPreferences sp = activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE);
        return sp.getString("theme", "dark");
    }

    @JavascriptInterface
    public void setTheme(String token, String mode) {
        if (!isAuthorized(token)) return;
        String clean = "light".equals(mode) ? "light" : "dark";
        activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE)
                .edit().putString("theme", clean).apply();
        activity.applySystemBarTheme(clean);
    }

    @JavascriptInterface
    public String getUpdateStateJson() {
        return ZrUpdateManager.getInstance(activity).getStateJson();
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

    @JavascriptInterface
    public void openUrl(String token, String url) {
        if (!isAuthorized(token)) return;
        if (url == null || (!url.startsWith("http://") && !url.startsWith("https://"))) return;
        activity.runOnUiThread(() -> {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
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

    @JavascriptInterface
    public String getMicAccessStatus() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return "granted";
        int p = activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO);
        return p == PackageManager.PERMISSION_GRANTED ? "granted" : "prompt";
    }

    @JavascriptInterface
    public void requestMicAccess(String token, String callbackId) {
        if (!isAuthorized(token)) return;
        activity.requestMicrophonePermission(callbackId);
    }

    @JavascriptInterface
    public String getAppLanguage() {
        SharedPreferences sp = activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE);
        return normalizeLanguageMode(sp.getString("language_mode", "auto"));
    }

    @JavascriptInterface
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

    @JavascriptInterface
    public String getBackupStateJson() {
        return new BackupManager(activity).getStateJson();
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

    @JavascriptInterface
    public String getPowerSettingsJson() {
        return PowerPrefs.toJson(activity);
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

    @JavascriptInterface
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
            String host = u.getHost() != null ? u.getHost().toLowerCase(Locale.US) : "";
            String path = u.getPath() != null ? u.getPath() : "";
            if ("raw.githubusercontent.com".equals(host) || "github.com".equals(host)) {
                return path.startsWith("/zamallrock/");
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

    @JavascriptInterface
    public String installMarketplacePlugin(String token, String pluginName, String archiveUrl,
                                           String customizationId, String marketplace, String version) {
        if (!isAuthorized(token)) return "{\"success\":false,\"message\":\"unauthorized\"}";
        if (pluginName == null
                || !pluginName.matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}")
                || pluginName.contains("..")) {
            return "{\"success\":false,\"message\":\"invalid plugin name\"}";
        }
        if (!isAllowedPluginArchiveUrl(archiveUrl, false)) {
            return "{\"success\":false,\"message\":\"disallowed archive origin\"}";
        }
        File tempZip = null;
        File stageDir = null;
        try {
            File pluginsRoot = new File(new File(paths.geminiDir(), "config"), "plugins");
            pluginsRoot.mkdirs();
            File targetDir = new File(pluginsRoot, pluginName);
            if (!pluginsRoot.getCanonicalFile().equals(targetDir.getCanonicalFile().getParentFile())) {
                return "{\"success\":false,\"message\":\"invalid plugin target\"}";
            }
            File stageBase = new File(paths.cacheDir(), "plugin_stage");
            stageBase.mkdirs();
            tempZip = new File(stageBase, pluginName + "-" + System.currentTimeMillis() + ".zip");

            byte[] buf = new byte[65536];
            // Download full ZIP to cache with validated redirects so partial failures never touch plugins/.
            String curUrl = archiveUrl;
            HttpURLConnection conn = null;
            for (int hop = 0; hop < 6; hop++) {
                conn = (HttpURLConnection) new URL(curUrl).openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(15_000);
                conn.setReadTimeout(60_000);
                conn.setRequestProperty("User-Agent", "Antigravity-ZR/" + BuildConfig.VERSION_NAME);
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (loc == null || loc.isEmpty()) throw new IllegalStateException("Empty redirect");
                    String next = new URL(new URL(curUrl), loc).toString();
                    if (!isAllowedPluginArchiveUrl(next, true)) {
                        throw new IllegalStateException("Disallowed redirect origin");
                    }
                    curUrl = next;
                    continue;
                }
                if (code != 200) {
                    conn.disconnect();
                    conn = null;
                    throw new IllegalStateException("Plugin download HTTP " + code);
                }
                break;
            }
            if (conn == null) throw new IllegalStateException("Too many redirects");
            try (InputStream in = new BufferedInputStream(conn.getInputStream(), 65536);
                 BufferedOutputStream zipOut = new BufferedOutputStream(new FileOutputStream(tempZip), 65536)) {
                int n;
                while ((n = in.read(buf)) != -1) zipOut.write(buf, 0, n);
                zipOut.flush();
            } finally {
                conn.disconnect();
            }

            // Extract completely into a hidden sibling staging dir, then rename atomically so
            // language_server never observes plugin.json/mcp_config.json before bin/ is ready.
            stageDir = new File(pluginsRoot, ".zr-stage-" + pluginName);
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

            File backupDir = new File(pluginsRoot, ".zr-bak-" + pluginName);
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
            if (backupDir.exists()) {
                RuntimeInstaller.deleteRecursive(backupDir);
            }

            runPluginInstallScript(targetDir);
            String resolvedVersion = resolvePluginVersion(targetDir, version);
            recordInstalledPluginProvenance(pluginName, customizationId, marketplace, resolvedVersion, true);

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

    private void runPluginInstallScript(File targetDir) {
        File script = new File(targetDir, "install-plugin.sh");
        if (!script.isFile()) return;
        try {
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
                    }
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
                    proc.waitFor();
                    killer.interrupt();
                }
            } finally {
                try { proc.getInputStream().close(); } catch (Throwable ignored) {}
                try { proc.getOutputStream().close(); } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            Log.w(TAG, "install-plugin.sh skipped for " + targetDir.getName() + ": " + t.getMessage());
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

    private synchronized void recordInstalledPluginProvenance(
            String pluginName, String customizationId, String marketplace, String version, boolean forceEnable) {
        try {
            File configDir = new File(paths.geminiDir(), "config");
            configDir.mkdirs();
            File configFile = new File(configDir, "config.json");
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
        } catch (Throwable t) {
            Log.w(TAG, "recordInstalledPluginProvenance failed: " + t.getMessage());
        }
    }

    private void backfillExistingZrPlugins() {
        if (provenanceBackfilled) return;
        provenanceBackfilled = true;
        try {
            File configDir = new File(paths.geminiDir(), "config");
            File pluginsDir = new File(configDir, "plugins");
            if (!pluginsDir.isDirectory()) return;
            File configFile = new File(configDir, "config.json");
            JSONObject existingPlugins = null;
            if (configFile.isFile() && configFile.length() > 0L) {
                try {
                    JSONObject root = new JSONObject(readFileUtf8(configFile));
                    existingPlugins = root.optJSONObject("plugins");
                } catch (Throwable ignored) {
                }
            }
            for (String name : KNOWN_ZR_PLUGINS) {
                File pDir = new File(pluginsDir, name);
                File pj = new File(pDir, "plugin.json");
                if (!pj.isFile()) continue;
                String existingId = "";
                if (existingPlugins != null) {
                    JSONObject entry = existingPlugins.optJSONObject(name);
                    JSONObject from = entry != null ? entry.optJSONObject("installedFrom") : null;
                    existingId = from != null ? from.optString("id", "") : "";
                }
                if (!existingId.startsWith("antigravity-android-zr/")) {
                    String ver = resolvePluginVersion(pDir, "");
                    recordInstalledPluginProvenance(name, "antigravity-android-zr/plugin/" + name, "antigravity-android-zr", ver, false);
                }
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
        if (!isAuthorized(token)) {
            activity.resolveAsyncBridgeCallback(callbackId, "{\"success\":false,\"message\":\"unauthorized\"}");
            return;
        }
        ASYNC_IO.execute(() -> {
            String out = installMarketplacePlugin(token, pluginName, archiveUrl, customizationId, marketplace, version);
            activity.resolveAsyncBridgeCallback(callbackId, out);
        });
    }

    @JavascriptInterface
    public void fetchPluginsCatalogAsync(String token, String callbackId) {
        if (!isAuthorized(token)) {
            activity.resolveAsyncBridgeCallback(callbackId, "");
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
        backfillExistingZrPlugins();
        long now = System.currentTimeMillis();
        String cached = cachedCatalogJson;
        if (cached != null && !cached.isEmpty() && (now - cachedCatalogAtMs) < 300_000L) {
            return cached;
        }
        try {
            final int maxCatalogBytes = 4 * 1024 * 1024;
            HttpURLConnection conn = (HttpURLConnection) new URL(BuildConfig.PLUGINS_CATALOG_URL).openConnection();
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(15_000);
            conn.setRequestProperty("User-Agent", "Antigravity-ZR/" + BuildConfig.VERSION_NAME);
            try {
                if (conn.getResponseCode() != 200) return cached != null ? cached : "";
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

    @JavascriptInterface
    public String getPonytailBandState(String token) {
        if (!isAuthorized(token)) return "{\"installed\":false,\"enabled\":false}";
        try {
            File configDir = new File(paths.geminiDir(), "config");
            File pluginDir = new File(new File(configDir, "plugins"), "zr-ponytail");
            if (!new File(pluginDir, "plugin.json").isFile()) {
                return "{\"installed\":false,\"enabled\":false}";
            }
            boolean enabled = true;
            File configFile = new File(configDir, "config.json");
            if (configFile.isFile() && configFile.length() > 0L && configFile.length() < 524288L) {
                try {
                    JSONObject cfg = new JSONObject(readFileUtf8(configFile));
                    JSONObject plugins = cfg.optJSONObject("plugins");
                    JSONObject entry = plugins != null ? plugins.optJSONObject("zr-ponytail") : null;
                    if (entry != null && entry.has("enabled")) {
                        enabled = entry.optBoolean("enabled", true);
                    }
                } catch (Throwable ignored) {
                }
            }
            if (!enabled) {
                return "{\"installed\":true,\"enabled\":false}";
            }
            JSONObject st = new JSONObject();
            File stateFile = new File(pluginDir, "band-state.json");
            if (stateFile.isFile() && stateFile.length() > 0L && stateFile.length() < 16384L) {
                try {
                    String raw = readFileUtf8(stateFile).trim();
                    if (raw.startsWith("{")) {
                        st = new JSONObject(raw);
                    }
                } catch (Throwable ignored) {
                }
            }
            st.put("installed", true);
            st.put("enabled", true);
            if (!st.has("mode")) st.put("mode", "full");
            if (!st.has("bandVisible")) st.put("bandVisible", true);
            if (!st.has("turns")) st.put("turns", 0);
            if (!st.has("reusePercent")) st.put("reusePercent", 0);
            if (!st.has("agentTimeSec")) st.put("agentTimeSec", 0);
            if (!st.has("testsStatus")) st.put("testsStatus", "none");
            if (!st.has("inputTokens")) st.put("inputTokens", 0);
            if (!st.has("outputTokens")) st.put("outputTokens", 0);
            if (!st.has("cacheReadTokens")) st.put("cacheReadTokens", 0);
            if (!st.has("totalTokens")) st.put("totalTokens", 0);
            return st.toString();
        } catch (Throwable t) {
            return "{\"installed\":false,\"enabled\":false}";
        }
    }

    @JavascriptInterface
    public synchronized String setPonytailBandOverride(String token, String mode, boolean bandVisible) {
        if (!isAuthorized(token)) return "{\"installed\":false,\"enabled\":false}";
        try {
            File configDir = new File(paths.geminiDir(), "config");
            File pluginDir = new File(new File(configDir, "plugins"), "zr-ponytail");
            if (!new File(pluginDir, "plugin.json").isFile()) {
                return "{\"installed\":false,\"enabled\":false}";
            }
            String normMode = mode == null ? "" : mode.trim().toLowerCase(Locale.US);
            if (!normMode.isEmpty()
                    && !"lite".equals(normMode)
                    && !"full".equals(normMode)
                    && !"ultra".equals(normMode)
                    && !"off".equals(normMode)) {
                normMode = "";
            }
            long seq = System.currentTimeMillis();
            JSONObject ov = new JSONObject();
            ov.put("seq", seq);
            if (!normMode.isEmpty()) ov.put("mode", normMode);
            ov.put("bandVisible", bandVisible);
            writeFileAtomic(new File(pluginDir, "ui-override.json"), ov.toString());

            // Mirror immediately into band-state.json so the UI updates with zero lag.
            File stateFile = new File(pluginDir, "band-state.json");
            JSONObject st = new JSONObject();
            if (stateFile.isFile() && stateFile.length() > 0L && stateFile.length() < 16384L) {
                try {
                    String raw = readFileUtf8(stateFile).trim();
                    if (raw.startsWith("{")) st = new JSONObject(raw);
                } catch (Throwable ignored) {
                }
            }
            if (!normMode.isEmpty()) st.put("mode", normMode);
            else if (!st.has("mode")) st.put("mode", "full");
            st.put("bandVisible", bandVisible);
            st.put("updatedAtMs", seq);
            writeFileAtomic(stateFile, st.toString());
            return getPonytailBandState(token);
        } catch (Throwable t) {
            Log.w(TAG, "setPonytailBandOverride failed: " + t.getMessage());
            return getPonytailBandState(token);
        }
    }

    private JSONObject readCachedConfigJson(File configFile) {
        if (configFile == null || !configFile.isFile()) return null;
        long len = configFile.length();
        if (len <= 0L || len >= 524288L) return null;
        long mtime = configFile.lastModified();
        JSONObject cur = cachedCfgObj;
        if (cur != null && mtime == cachedCfgMtime && len == cachedCfgLen) {
            return cur;
        }
        try {
            JSONObject parsed = new JSONObject(readFileUtf8(configFile));
            cachedCfgMtime = mtime;
            cachedCfgLen = len;
            cachedCfgObj = parsed;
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
                        String raw = (smtime == cachedRobotStateMtime && slen == cachedRobotStateLen)
                                ? cachedRobotStateRaw
                                : null;
                        if (raw == null) {
                            try {
                                raw = readFileUtf8(stateFile).trim();
                                cachedRobotStateMtime = smtime;
                                cachedRobotStateLen = slen;
                                cachedRobotStateRaw = raw;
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
        try {
            File configDir = new File(paths.geminiDir(), "config");
            File asset = new File(new File(new File(new File(configDir, "plugins"), "zr-theme"), "assets"), filename);
            if (asset.isFile() && asset.length() > 1024L && asset.length() < 4194304L) {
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
        try {
            File cfgFile = com.agy.zr.ui.ZragyLoginDialog.zragyConfigFile(activity);
            JSONObject cfg = cfgFile.isFile() ? new JSONObject(readFileUtf8(cfgFile)) : new JSONObject();
            if (!cfg.has("default_model")) cfg.put("default_model", "auto-best");
            if (!cfg.has("default_relay")) cfg.put("default_relay", false);
            cfg.put("active_account_id", id != null ? id.trim() : "");
            com.agy.zr.ui.ZragyLoginDialog.writeAtomic0600(cfgFile, cfg.toString(2));
        } catch (Throwable ignored) {
        }
        triggerZragySyncSkills();
        return getZragyState(token);
    }

    @JavascriptInterface
    public String removeZragyAccount(String token, String id) {
        if (!isAuthorized(token)) return getZragyState(token);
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
        triggerZragySyncSkills();
        return getZragyState(token);
    }

    private void triggerZragySyncSkills() {
        final File zragyBin = new File(activity.getFilesDir(), ".gemini/config/plugins/zragy/bin/zragy");
        if (!zragyBin.isFile() || !zragyBin.canExecute()) return;
        ASYNC_IO.execute(() -> {
            try {
                File prefixDir = new File(activity.getFilesDir(), "usr");
                ProcessBuilder pb = new ProcessBuilder(zragyBin.getAbsolutePath(), "sync-skills");
                pb.environment().put("HOME", activity.getFilesDir().getAbsolutePath());
                pb.environment().put("PREFIX", prefixDir.getAbsolutePath());
                pb.environment().put("PATH", prefixDir.getAbsolutePath() + "/bin:/system/bin");
                pb.redirectErrorStream(true);
                Process p = pb.start();
                p.waitFor(10, TimeUnit.SECONDS);
            } catch (Throwable ignored) {
            }
        });
    }

    @JavascriptInterface
    public String setZragyDefaultRelay(String token, boolean enabled) {
        if (!isAuthorized(token)) return getZragyState(token);
        try {
            File cfgFile = com.agy.zr.ui.ZragyLoginDialog.zragyConfigFile(activity);
            JSONObject cfg = cfgFile.isFile() ? new JSONObject(readFileUtf8(cfgFile)) : new JSONObject();
            if (!cfg.has("default_model")) cfg.put("default_model", "auto-best");
            if (!cfg.has("active_account_id")) cfg.put("active_account_id", "");
            cfg.put("default_relay", enabled);
            com.agy.zr.ui.ZragyLoginDialog.writeAtomic0600(cfgFile, cfg.toString(2));
        } catch (Throwable ignored) {
        }
        return getZragyState(token);
    }

    private static void writeFileAtomic(File target, String content) throws Exception {
        File parent = target.getParentFile();
        if (parent != null) parent.mkdirs();
        File tmp = new File(parent, target.getName() + ".tmp." + System.nanoTime());
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(bytes);
            fos.getFD().sync();
        }
        if (!tmp.renameTo(target)) {
            try (FileOutputStream fos = new FileOutputStream(target)) {
                fos.write(bytes);
            }
            tmp.delete();
        }
    }
}
