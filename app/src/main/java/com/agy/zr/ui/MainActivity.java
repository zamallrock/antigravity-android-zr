package com.agy.zr.ui;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.view.View;
import android.view.Window;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.Toast;

import com.agy.zr.backup.BackupManager;
import com.agy.zr.bridge.ZrAndroidBridge;
import com.agy.zr.core.CoreServerService;
import com.agy.zr.core.CoreState;
import com.agy.zr.runtime.RuntimePaths;
import com.agy.zr.update.ZrUpdateManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayDeque;
import java.util.Deque;

/** Single-task host activity for Antigravity ZR WebView, core lifecycle, and OTA intents. */
public final class MainActivity extends Activity implements CoreState.Listener {

    private static final int REQ_FILE_CHOOSER = 4001;
    private static final int REQ_RESTORE_BACKUP = 4002;
    private static final int REQ_MIC_PERM = 4003;
    private static final int REQ_NOTIF_PERM = 4004;
    private static final int REQ_EXPORT_BACKUP = 4006;
    private static final int REQ_ZRAGY_COOKIES = 4007;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private WebView webView;
    private SplashOverlay splash;
    private ZrAndroidBridge bridge;
    private RuntimePaths paths;

    private volatile boolean pageLoaded = false;
    private volatile boolean uiReadySignaled = false;
    private volatile boolean startupPluginUpdateScheduled = false;
    private ValueCallback<Uri[]> pendingFileCallback;
    private String pendingMicCallbackId;
    private boolean[] pendingExportOpts = new boolean[] { true, true, true };

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        paths = new RuntimePaths(this);
        bridge = new ZrAndroidBridge(this);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#0E1117"));

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#0E1117"));
        configureWebSettings(webView.getSettings());
        webView.addJavascriptInterface(bridge, bridge.bindingName());
        webView.setWebViewClient(new ZrWebViewClient(this, new LocalAssetServer(paths.webDir(), bridge)));
        webView.setWebChromeClient(new ZrWebChromeClient(this));

        splash = new SplashOverlay(
                this,
                () -> {
                    pageLoaded = false;
                    uiReadySignaled = false;
                    CoreServerService.requestRelaunch(this);
                },
                this::showCoreLogDialog);

        root.addView(webView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(splash, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);

        applySystemBarTheme(bridge.getTheme());
        requestStartupPermissions();

        CoreState.addListener(this);
        CoreServerService.ensureStarted(this);
        ZrUpdateManager.getInstance(this).attachWebView(webView);

        if (CoreState.isReady()) {
            loadEngineUrl(CoreState.baseUrl());
        } else if (CoreState.lastError() != null) {
            splash.showError(CoreState.lastError());
        } else {
            splash.showLoading(CoreState.lastStatus());
        }

        handleOtaIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleOtaIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!CoreServerService.isActive()) {
            if (!CoreState.isReady()) {
                pageLoaded = false;
                if (splash != null) splash.showLoading("Resuming Antigravity ZR core...");
            }
            CoreServerService.ensureStarted(this);
        }
        CoreServerService.setMainActivityVisible(true);
        if (webView != null) {
            webView.onResume();
            webView.evaluateJavascript("window.dispatchEvent(new Event('agy:host-resume'));", null);
        }
        ZrUpdateManager.getInstance(this).onActivityResumed(this, webView);
    }

    @Override
    protected void onPause() {
        CoreServerService.setMainActivityVisible(false);
        if (webView != null) {
            webView.onPause();
        }
        super.onPause();
    }

    private android.app.Dialog activeZragyDialog = null;

    @Override
    protected void onDestroy() {
        CoreState.removeListener(this);
        mainHandler.removeCallbacksAndMessages(null);
        if (activeZragyDialog != null) {
            try {
                if (activeZragyDialog.isShowing()) {
                    activeZragyDialog.dismiss();
                }
            } catch (Throwable ignored) {
            }
            activeZragyDialog = null;
        }
        if (webView != null) {
            try {
                android.view.ViewParent parent = webView.getParent();
                if (parent instanceof android.view.ViewGroup) {
                    ((android.view.ViewGroup) parent).removeView(webView);
                }
            } catch (Throwable ignored) {
            }
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (webView != null) {
            webView.evaluateJavascript(
                    "(function(){try{return window.__zrHandleBack?window.__zrHandleBack():'unhandled';}catch(e){return 'unhandled';}})()",
                    val -> {
                        if (isFinishing() || isDestroyed()) return;
                        if ("\"handled\"".equals(val)) {
                            return;
                        }
                        if (webView != null && webView.canGoBack()) {
                            webView.goBack();
                            return;
                        }
                        moveTaskToBack(true);
                    });
            return;
        }
        moveTaskToBack(true);
    }

    @Override
    public void onCoreReady(final String baseUrl) {
        mainHandler.post(() -> {
            if (!pageLoaded) {
                loadEngineUrl(baseUrl);
            }
        });
    }

    @Override
    public void onCoreStatus(final String message) {
        mainHandler.post(() -> {
            if (!uiReadySignaled && splash != null) {
                splash.showLoading(message);
            }
        });
    }

    @Override
    public void onCoreError(final String error) {
        mainHandler.post(() -> {
            if (!uiReadySignaled && splash != null) {
                splash.showError(error);
            }
        });
    }

    public void onWebUiReady() {
        uiReadySignaled = true;
        mainHandler.post(() -> {
            if (splash != null) {
                splash.dismiss();
            }
        });
        if (!startupPluginUpdateScheduled) {
            startupPluginUpdateScheduled = true;
            mainHandler.postDelayed(() -> {
                if (!isFinishing() && !isDestroyed() && bridge != null) {
                    bridge.triggerStartupPluginAutoUpdate();
                }
            }, 5000L);
        }
    }

    public void onWebUiError(final String msg) {
        mainHandler.post(() -> {
            if (!uiReadySignaled && splash != null) {
                splash.showError("UI error: " + (msg != null ? msg : "unknown"));
            }
        });
    }

    public void pushBackupStateToWeb(final String stateJson) {
        if (webView == null || stateJson == null) return;
        mainHandler.post(() -> {
            if (webView == null) return;
            webView.evaluateJavascript(
                    "window.__zrOnBackupStateChanged&&window.__zrOnBackupStateChanged("
                            + org.json.JSONObject.quote(stateJson) + ");",
                    null);
        });
    }

    public void pushZragyStateToWeb(final String stateJson) {
        if (webView == null || stateJson == null) return;
        mainHandler.post(() -> {
            if (webView == null || isDestroyed()) return;
            webView.evaluateJavascript(
                    "window.__zrOnZragyChanged&&window.__zrOnZragyChanged("
                            + org.json.JSONObject.quote(stateJson) + ");",
                    null);
        });
    }

    public void pushPluginsAutoUpdatedToWeb(final String summaryJson) {
        if (webView == null || summaryJson == null) return;
        mainHandler.post(() -> {
            if (webView == null || isDestroyed()) return;
            webView.evaluateJavascript(
                    "(function(){try{var d=JSON.parse("
                            + org.json.JSONObject.quote(summaryJson)
                            + ");window.dispatchEvent(new CustomEvent('zr:plugins-auto-updated',{detail:d}));}catch(_e){}})();",
                    null);
        });
    }

    public void setActiveZragyDialog(android.app.Dialog dialog) {
        this.activeZragyDialog = dialog;
    }

    public void openZragyLoginDialog() {
        ZragyLoginDialog.show(this, () -> pushZragyStateToWeb(bridge.getZragyState(bridge.authToken())));
    }

    public void openZragyCookiesPicker() {
        mainHandler.post(() -> {
            try {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                startActivityForResult(i, REQ_ZRAGY_COOKIES);
            } catch (Throwable t) {
                Toast.makeText(this, "Cannot open file picker", Toast.LENGTH_SHORT).show();
            }
        });
    }

    public void scheduleFallbackSplashDismiss() {
        mainHandler.postDelayed(() -> {
            if (!isFinishing() && !isDestroyed() && !uiReadySignaled && pageLoaded && webView != null) {
                webView.evaluateJavascript(
                        "(function(){var r=document.getElementById('root');return r&&r.childElementCount>0?'ok':'empty';})()",
                        val -> {
                            if (isFinishing() || isDestroyed()) return;
                            if ("\"ok\"".equals(val)) {
                                onWebUiReady();
                            } else if (!uiReadySignaled && splash != null) {
                                splash.showError("Web UI did not mount. Tap Retry or check View Log.");
                            }
                        });
            }
        }, 12_000L);
    }

    public void reloadWebUiAfterDelay(long delayMs) {
        pageLoaded = false;
        uiReadySignaled = false;
        if (splash != null) {
            splash.showLoading("Relaunching engine...");
        }
        mainHandler.postDelayed(() -> {
            if (CoreState.isReady()) {
                loadEngineUrl(CoreState.baseUrl());
            }
        }, delayMs);
    }

    public void applySystemBarTheme(final String theme) {
        mainHandler.post(() -> {
            Window w = getWindow();
            if (w == null) return;
            boolean isLight = "light".equals(theme);
            int bg = Color.parseColor(isLight ? "#FFFFFF" : "#0E1117");
            w.setStatusBarColor(bg);
            w.setNavigationBarColor(bg);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                View decor = w.getDecorView();
                int flags = decor.getSystemUiVisibility();
                if (isLight) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                } else {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                }
                decor.setSystemUiVisibility(flags);
            }
        });
    }

    public void requestMicrophonePermission(String callbackId) {
        mainHandler.post(() -> {
            pendingMicCallbackId = callbackId;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC_PERM);
            } else {
                resolveMicCallback("granted");
            }
        });
    }

    public boolean openWebFileChooser(ValueCallback<Uri[]> cb, WebChromeClient.FileChooserParams params) {
        if (pendingFileCallback != null) {
            pendingFileCallback.onReceiveValue(null);
        }
        pendingFileCallback = cb;
        try {
            Intent i = params.createIntent();
            startActivityForResult(i, REQ_FILE_CHOOSER);
            return true;
        } catch (Throwable t) {
            pendingFileCallback = null;
            return false;
        }
    }

    public void openBackupExportPicker(boolean conv, boolean skills, boolean proj) {
        mainHandler.post(() -> {
            BackupManager bm = new BackupManager(this);
            bm.setOptions(conv, skills, proj);
            if (!conv && !skills && !proj) {
                Toast.makeText(this, "Select at least one data category to export.", Toast.LENGTH_SHORT).show();
                return;
            }
            pendingExportOpts = new boolean[] { conv, skills, proj };
            try {
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("application/zip");
                i.putExtra(Intent.EXTRA_TITLE, bm.suggestedBackupFileName());
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, bm.getInitialPickerUri());
                }
                startActivityForResult(i, REQ_EXPORT_BACKUP);
            } catch (Throwable t) {
                Toast.makeText(this, "Cannot open save picker", Toast.LENGTH_SHORT).show();
            }
        });
    }

    public void openBackupRestorePicker() {
        mainHandler.post(() -> {
            try {
                BackupManager bm = new BackupManager(this);
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("application/zip");
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, bm.getInitialPickerUri());
                }
                startActivityForResult(i, REQ_RESTORE_BACKUP);
            } catch (Throwable t) {
                Toast.makeText(this, "Cannot open file picker", Toast.LENGTH_SHORT).show();
            }
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_FILE_CHOOSER) {
            ValueCallback<Uri[]> cb = pendingFileCallback;
            pendingFileCallback = null;
            if (cb != null) {
                Uri[] res = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
                cb.onReceiveValue(res);
            }
        } else if (requestCode == REQ_EXPORT_BACKUP && resultCode == RESULT_OK && data != null && data.getData() != null) {
            final Uri uri = data.getData();
            final boolean[] opts = pendingExportOpts != null ? pendingExportOpts : new boolean[] { true, true, true };
            BackupManager bm = new BackupManager(this);
            bm.exportBackupToUriAsync(uri, opts[0], opts[1], opts[2], stateJson -> {
                pushBackupStateToWeb(stateJson);
                try {
                    org.json.JSONObject o = new org.json.JSONObject(stateJson);
                    if ("done".equals(o.optString("phase")) && !o.optString("lastName").isEmpty()) {
                        String msg = "Backup saved: " + o.optString("lastName")
                                + (!o.optString("lastFolder").isEmpty() ? " (" + o.optString("lastFolder") + ")" : "");
                        mainHandler.post(() -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
                    }
                } catch (Throwable ignored) {
                }
            });
        } else if (requestCode == REQ_RESTORE_BACKUP && resultCode == RESULT_OK && data != null && data.getData() != null) {
            final Uri uri = data.getData();
            BackupManager bm = new BackupManager(this);
            boolean started = bm.restoreFromUriAsync(
                    uri,
                    () -> {
                        mainHandler.post(() -> {
                            if (splash != null) splash.showLoading("Stopping engine and restoring backup...");
                        });
                        // Stop engine before overwriting files/.gemini to prevent live DB corruption.
                        CoreServerService.stopEngineForMaintenance();
                    },
                    (restoredCount, errorMessage) -> {
                        CoreServerService.requestRelaunch(this);
                        mainHandler.post(() -> {
                            if (errorMessage == null) {
                                Toast.makeText(this, "Restored " + restoredCount + " files. Relaunching...", Toast.LENGTH_LONG).show();
                                reloadWebUiAfterDelay(1500L);
                            } else {
                                Toast.makeText(this, "Restore failed: " + errorMessage, Toast.LENGTH_LONG).show();
                                reloadWebUiAfterDelay(1000L);
                            }
                        });
                    });
            if (!started) {
                Toast.makeText(this, "Backup or restore already in progress", Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQ_ZRAGY_COOKIES && resultCode == RESULT_OK && data != null && data.getData() != null) {
            final Uri uri = data.getData();
            new Thread(() -> {
                final int maxCookiesBytes = 2 * 1024 * 1024;
                try (java.io.InputStream is = getContentResolver().openInputStream(uri)) {
                    if (is == null) throw new IllegalStateException("Cannot read selected file");
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    int total = 0;
                    while ((n = is.read(buf)) > 0) {
                        total += n;
                        if (total > maxCookiesBytes) {
                            throw new IllegalStateException("File cookies.txt terlalu besar (maks 2 MB)");
                        }
                        bos.write(buf, 0, n);
                    }
                    String text = bos.toString("UTF-8");
                    String label = ZragyLoginDialog.saveAccountFromCookiesTxt(MainActivity.this, text);
                    String state = bridge.getZragyState(bridge.authToken());
                    mainHandler.post(() -> {
                        Toast.makeText(MainActivity.this, "ZRagy cookies diimpor: " + label, Toast.LENGTH_LONG).show();
                        pushZragyStateToWeb(state);
                        ZragyLoginDialog.triggerBackgroundSync(
                                MainActivity.this,
                                () -> pushZragyStateToWeb(bridge.getZragyState(bridge.authToken())));
                    });
                } catch (Throwable t) {
                    mainHandler.post(() -> Toast.makeText(MainActivity.this,
                            "Gagal impor cookies.txt: " + t.getMessage(), Toast.LENGTH_LONG).show());
                }
            }, "zr-zragy-cookies-import").start();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_MIC_PERM) {
            boolean ok = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            resolveMicCallback(ok ? "granted" : "denied");
        }
    }

    private void resolveMicCallback(final String status) {
        final String id = pendingMicCallbackId;
        pendingMicCallbackId = null;
        if (id == null || webView == null) return;
        mainHandler.post(() -> {
            if (webView == null || isDestroyed()) return;
            webView.evaluateJavascript(
                    "window.__zrResolveMic&&window.__zrResolveMic("
                            + org.json.JSONObject.quote(id) + ","
                            + org.json.JSONObject.quote(status) + ");",
                    null);
        });
    }

    public void resolveAsyncBridgeCallback(final String callbackId, final String payload) {
        if (callbackId == null || callbackId.isEmpty() || webView == null) return;
        mainHandler.post(() -> {
            if (webView == null || isDestroyed()) return;
            webView.evaluateJavascript(
                    "window.__zrResolveAsync&&window.__zrResolveAsync("
                            + org.json.JSONObject.quote(callbackId) + ","
                            + org.json.JSONObject.quote(payload != null ? payload : "") + ");",
                    null);
        });
    }

    private void loadEngineUrl(String baseUrl) {
        if (webView == null) return;
        pageLoaded = true;
        String theme = bridge.getTheme();
        webView.loadUrl(baseUrl + "/?hostTheme=" + theme);
    }

    private void handleOtaIntent(Intent intent) {
        if (intent == null) return;
        if (intent.getBooleanExtra(ZrUpdateManager.EXTRA_APPLY_OTA, false)
                && ZrUpdateManager.getInstance(this).consumeOtaNonce(
                        intent.getStringExtra(ZrUpdateManager.EXTRA_OTA_NONCE))) {
            intent.removeExtra(ZrUpdateManager.EXTRA_APPLY_OTA);
            ZrUpdateManager.getInstance(this).applyUpdate(this);
        }
    }

    private void requestStartupPermissions() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF_PERM);
        }
    }

    private void showCoreLogDialog() {
        final File logFile = paths.coreLogFile();
        new Thread(() -> {
            final StringBuilder sb = new StringBuilder();
            if (logFile.isFile()) {
                try (BufferedReader br = new BufferedReader(new FileReader(logFile))) {
                    Deque<String> tail = new ArrayDeque<>(80);
                    String line;
                    while ((line = br.readLine()) != null) {
                        if (tail.size() >= 80) tail.removeFirst();
                        tail.addLast(line);
                    }
                    for (String s : tail) {
                        sb.append(s).append('\n');
                    }
                } catch (Throwable t) {
                    sb.append("Could not read core.log: ").append(t.getMessage());
                }
            } else {
                sb.append("No core.log created yet.");
            }
            final String msg = sb.toString();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Antigravity ZR Core Log")
                        .setMessage(msg)
                        .setPositiveButton("Close", null)
                        .show();
            });
        }, "zr-core-log-reader").start();
    }

    @SuppressLint("SetJavaScriptEnabled")
    @SuppressWarnings("deprecation")
    private static void configureWebSettings(WebSettings s) {
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportMultipleWindows(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
    }
}
