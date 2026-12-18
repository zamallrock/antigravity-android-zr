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

/** Single-task host activity for Antigravity ZR WebView, core lifecycle, and OTA intents. */
public final class MainActivity extends Activity implements CoreState.Listener {

    private static final int REQ_FILE_CHOOSER = 4001;
    private static final int REQ_RESTORE_BACKUP = 4002;
    private static final int REQ_MIC_PERM = 4003;
    private static final int REQ_NOTIF_PERM = 4004;
    private static final int REQ_STORAGE_PERM = 4005;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private WebView webView;
    private SplashOverlay splash;
    private ZrAndroidBridge bridge;
    private RuntimePaths paths;

    private volatile boolean pageLoaded = false;
    private volatile boolean uiReadySignaled = false;
    private ValueCallback<Uri[]> pendingFileCallback;
    private String pendingMicCallbackId;
    private Runnable pendingStorageAction;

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
                () -> CoreServerService.requestRelaunch(this),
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

    @Override
    protected void onDestroy() {
        CoreState.removeListener(this);
        if (webView != null) {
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

    public void scheduleFallbackSplashDismiss() {
        mainHandler.postDelayed(() -> {
            if (!uiReadySignaled && pageLoaded && webView != null) {
                webView.evaluateJavascript(
                        "(function(){var r=document.getElementById('root');return r&&r.childElementCount>0?'ok':'empty';})()",
                        val -> {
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
        pendingMicCallbackId = callbackId;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC_PERM);
        } else {
            resolveMicCallback("granted");
        }
    }

    public void runWithStoragePermission(final Runnable action) {
        mainHandler.post(() -> {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M
                    || checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
                action.run();
                return;
            }
            pendingStorageAction = action;
            requestPermissions(
                    new String[]{
                            Manifest.permission.READ_EXTERNAL_STORAGE,
                            Manifest.permission.WRITE_EXTERNAL_STORAGE
                    },
                    REQ_STORAGE_PERM);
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

    public void openBackupRestorePicker() {
        mainHandler.post(() -> {
            try {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("application/zip");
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
        } else if (requestCode == REQ_RESTORE_BACKUP && resultCode == RESULT_OK && data != null && data.getData() != null) {
            final Uri uri = data.getData();
            new Thread(() -> {
                try {
                    int n = new BackupManager(this).restoreFromUri(uri);
                    mainHandler.post(() -> {
                        Toast.makeText(this, "Restored " + n + " files. Relaunching...", Toast.LENGTH_LONG).show();
                        CoreServerService.requestRelaunch(this);
                        reloadWebUiAfterDelay(1500L);
                    });
                } catch (Throwable t) {
                    mainHandler.post(() -> Toast.makeText(this, "Restore failed: " + t.getMessage(), Toast.LENGTH_LONG).show());
                }
            }, "ZrRestore").start();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_MIC_PERM) {
            boolean ok = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            resolveMicCallback(ok ? "granted" : "denied");
        } else if (requestCode == REQ_STORAGE_PERM) {
            Runnable action = pendingStorageAction;
            pendingStorageAction = null;
            boolean ok = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (ok && action != null) {
                action.run();
            } else if (!ok) {
                Toast.makeText(this, "Storage permission is required to save backups to Downloads.", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void resolveMicCallback(final String status) {
        final String id = pendingMicCallbackId;
        pendingMicCallbackId = null;
        if (id == null || webView == null) return;
        mainHandler.post(() -> webView.evaluateJavascript(
                "window.__zrResolveMic&&window.__zrResolveMic("
                        + org.json.JSONObject.quote(id) + ","
                        + org.json.JSONObject.quote(status) + ");",
                null));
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
                && ZrUpdateManager.OTA_NONCE.equals(intent.getStringExtra(ZrUpdateManager.EXTRA_OTA_NONCE))) {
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
        File logFile = paths.coreLogFile();
        StringBuilder sb = new StringBuilder();
        if (logFile.isFile()) {
            try (BufferedReader br = new BufferedReader(new FileReader(logFile))) {
                String line;
                int count = 0;
                while ((line = br.readLine()) != null && count < 80) {
                    sb.append(line).append('\n');
                    count++;
                }
            } catch (Throwable t) {
                sb.append("Could not read core.log: ").append(t.getMessage());
            }
        } else {
            sb.append("No core.log created yet.");
        }
        new AlertDialog.Builder(this)
                .setTitle("Antigravity ZR Core Log")
                .setMessage(sb.toString())
                .setPositiveButton("Close", null)
                .show();
    }

    @SuppressLint("SetJavaScriptEnabled")
    private static void configureWebSettings(WebSettings s) {
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportMultipleWindows(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
    }
}
