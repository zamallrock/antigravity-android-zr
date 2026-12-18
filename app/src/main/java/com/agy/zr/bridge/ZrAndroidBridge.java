package com.agy.zr.bridge;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.system.Os;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.widget.Toast;

import com.agy.zr.BuildConfig;
import com.agy.zr.backup.BackupManager;
import com.agy.zr.core.CoreServerService;
import com.agy.zr.core.CoreState;
import com.agy.zr.runtime.RuntimeInstaller;
import com.agy.zr.runtime.RuntimePaths;
import com.agy.zr.ui.MainActivity;
import com.agy.zr.update.ZrUpdateManager;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Capability-wrapped JS <-> Android bridge guarded by a per-session random auth token. */
public final class ZrAndroidBridge {

    private static final String TAG = "ZrAndroidBridge";
    private static final String PREFS = "zr_prefs";

    private final MainActivity activity;
    private final String nativeBindingName = "__zrNative_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    private final String authToken = UUID.randomUUID().toString();
    private final RuntimePaths paths;
    private volatile String cachedCatalogJson = null;
    private volatile long cachedCatalogAtMs = 0L;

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
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(i);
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
    public String exportBackup(String token) {
        if (!isAuthorized(token)) return "{\"ok\":false,\"error\":\"unauthorized\"}";
        try {
            File out = new BackupManager(activity).exportBackupToDownloads();
            activity.runOnUiThread(() -> Toast.makeText(
                    activity, "Backup saved: " + out.getName(), Toast.LENGTH_LONG).show());
            JSONObject obj = new JSONObject();
            obj.put("ok", true);
            obj.put("path", out.getAbsolutePath());
            return obj.toString();
        } catch (Throwable t) {
            return "{\"ok\":false,\"error\":" + JSONObject.quote(String.valueOf(t.getMessage())) + "}";
        }
    }

    @JavascriptInterface
    public void requestRestoreBackup(String token) {
        if (!isAuthorized(token)) return;
        activity.openBackupRestorePicker();
    }

    @JavascriptInterface
    public String installMarketplacePlugin(String token, String pluginName, String archiveUrl) {
        if (!isAuthorized(token)) return "{\"success\":false,\"message\":\"unauthorized\"}";
        if (pluginName == null || !pluginName.matches("[a-zA-Z0-9._-]+")) {
            return "{\"success\":false,\"message\":\"invalid plugin name\"}";
        }
        if (archiveUrl == null || !archiveUrl.startsWith("https://")) {
            return "{\"success\":false,\"message\":\"invalid archive URL\"}";
        }
        File tempZip = null;
        File stageDir = null;
        try {
            File pluginsRoot = new File(new File(paths.geminiDir(), "config"), "plugins");
            pluginsRoot.mkdirs();
            File targetDir = new File(pluginsRoot, pluginName);
            File stageBase = new File(paths.cacheDir(), "plugin_stage");
            stageBase.mkdirs();
            tempZip = new File(stageBase, pluginName + "-" + System.currentTimeMillis() + ".zip");

            // Download full ZIP to cache first so partial network failures never touch plugins/.
            HttpURLConnection conn = (HttpURLConnection) new URL(archiveUrl).openConnection();
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(60_000);
            conn.setRequestProperty("User-Agent", "Antigravity-ZR/" + BuildConfig.VERSION_NAME);
            int code = conn.getResponseCode();
            if (code != 200) {
                conn.disconnect();
                throw new IllegalStateException("Plugin download HTTP " + code);
            }
            byte[] buf = new byte[65536];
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

            try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new java.io.FileInputStream(tempZip), 65536))) {
                ZipEntry e;
                while ((e = zis.getNextEntry()) != null) {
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
                            while ((n = zis.read(buf)) != -1) bos.write(buf, 0, n);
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

            RuntimeInstaller.deleteRecursive(targetDir);
            if (!stageDir.renameTo(targetDir)) {
                throw new IllegalStateException("Failed to activate staged plugin " + pluginName);
            }
            stageDir = null;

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

    @JavascriptInterface
    public String fetchPluginsCatalogJson(String token) {
        if (!isAuthorized(token)) return "";
        long now = System.currentTimeMillis();
        String cached = cachedCatalogJson;
        if (cached != null && !cached.isEmpty() && (now - cachedCatalogAtMs) < 300_000L) {
            return cached;
        }
        try {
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
                    while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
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
}
