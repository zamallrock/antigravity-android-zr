package com.agy.zr.ui;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.os.Build;
import android.system.Os;
import android.system.OsConstants;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.agy.zr.bridge.ZrAndroidBridge;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import android.util.Log;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Full-screen focusable WebView login dialog for Gemini Web (ZRagy).
 * Uses a dedicated Dialog (not AlertDialog) with IME flags cleared so the
 * Android soft keyboard reliably opens on Google email/password fields.
 */
public final class ZragyLoginDialog {

    private static final String LOGIN_URL =
            "https://accounts.google.com/ServiceLogin?continue=https://gemini.google.com/app";
    private static final String GEMINI_URL = "https://gemini.google.com/app";
    private static final String CLEAN_MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

    private ZragyLoginDialog() {
    }

    public static File zragyHomeDir(Context ctx) {
        return new File(new File(ctx.getFilesDir(), ".config"), "zragy");
    }

    public static File zragyAccountsDir(Context ctx) {
        return new File(zragyHomeDir(ctx), "accounts");
    }

    public static File zragyConfigFile(Context ctx) {
        return new File(zragyHomeDir(ctx), "config.json");
    }

    public static String fnv1aHex(String input) {
        long hash = 0xcbf29ce484222325L;
        byte[] bytes = input.getBytes(StandardCharsets.UTF_8);
        for (byte b : bytes) {
            hash ^= (b & 0xffL);
            hash *= 0x100000001b3L;
        }
        return String.format(Locale.US, "%016x", hash);
    }

    public static String accountIdFromEmail(String email) {
        return fnv1aHex(email.trim().toLowerCase(Locale.US));
    }

    private static String resolveAppLang(Context ctx) {
        try {
            String mode = ctx.getSharedPreferences("zr_prefs", Context.MODE_PRIVATE)
                    .getString("language_mode", "auto");
            if (mode != null && !"auto".equals(mode) && !mode.trim().isEmpty()) {
                return mode.trim().toLowerCase(Locale.US);
            }
        } catch (Throwable ignored) {}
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

    private static String trClose(String lang) {
        switch (lang) {
            case "id": return "Tutup";
            case "es": return "Cerrar";
            case "ru": return "Закрыть";
            case "ar": return "إغلاق";
            case "zh-cn": return "关闭";
            case "zh-tw": return "關閉";
            default: return "Close";
        }
    }

    private static String trConnected(String lang) {
        switch (lang) {
            case "id": return "ZRagy terhubung: ";
            case "es": return "ZRagy conectado: ";
            case "ru": return "ZRagy подключён: ";
            case "ar": return "تم ربط ZRagy: ";
            case "zh-cn": return "ZRagy 已连接：";
            case "zh-tw": return "ZRagy 已連線：";
            default: return "ZRagy connected: ";
        }
    }

    private static String trSaveFailed(String lang) {
        switch (lang) {
            case "id": return "Gagal menyimpan akun: ";
            case "es": return "Error al guardar la cuenta: ";
            case "ru": return "Не удалось сохранить аккаунт: ";
            case "ar": return "تعذر حفظ الحساب: ";
            case "zh-cn": return "保存账号失败：";
            case "zh-tw": return "儲存帳號失敗：";
            default: return "Failed to save account: ";
        }
    }

    private static final java.util.regex.Pattern AUTH_COOKIE_PAT =
            java.util.regex.Pattern.compile("(^|;\\s*)(__Secure-1PSID|SID)=");

    private static String extractHttpsHost(String rawUrl) {
        if (rawUrl == null) return null;
        String trimmed = rawUrl.trim();
        if (trimmed.isEmpty()) return null;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c < 0x20 || c == 0x7f) return null;
        }
        if (!trimmed.regionMatches(true, 0, "https://", 0, 8)) return null;
        int end = trimmed.length();
        for (int i = 8; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                end = i;
                break;
            }
        }
        String authority = trimmed.substring(8, end);
        if (authority.isEmpty()) return null;
        for (int i = 0; i < authority.length(); i++) {
            char c = authority.charAt(i);
            if (c == '@' || c == '\\' || c <= 0x20 || c == 0x7f || c == '[' || c == ']') {
                return null;
            }
        }
        int colon = authority.indexOf(':');
        String hostPart;
        if (colon >= 0) {
            if (authority.indexOf(':', colon + 1) >= 0) return null;
            hostPart = authority.substring(0, colon);
            String portStr = authority.substring(colon + 1);
            if (portStr.isEmpty() || portStr.length() > 5) return null;
            int port = 0;
            for (int i = 0; i < portStr.length(); i++) {
                char c = portStr.charAt(i);
                if (c < '0' || c > '9') return null;
                port = port * 10 + (c - '0');
            }
            if (port < 1 || port > 65535) return null;
        } else {
            hostPart = authority;
        }
        String lower = hostPart.toLowerCase(Locale.US);
        if (lower.isEmpty() || lower.length() > 253) return null;
        String check = lower.endsWith(".") ? lower.substring(0, lower.length() - 1) : lower;
        if (check.isEmpty() || check.startsWith(".") || check.contains("..")) return null;
        int labelStart = 0;
        for (int i = 0; i <= check.length(); i++) {
            if (i == check.length() || check.charAt(i) == '.') {
                int labelLen = i - labelStart;
                if (labelLen <= 0 || labelLen > 63) return null;
                char first = check.charAt(labelStart);
                char last = check.charAt(i - 1);
                if (first == '-' || last == '-') return null;
                labelStart = i + 1;
            } else {
                char c = check.charAt(i);
                boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-';
                if (!ok) return null;
            }
        }
        return lower;
    }

    public static boolean isAllowedLoginUrl(String rawUrl) {
        String host = extractHttpsHost(rawUrl);
        if (host == null) return false;
        String check = host.endsWith(".") ? host.substring(0, host.length() - 1) : host;
        if (check.isEmpty() || check.indexOf('.') < 0) return false;
        if ("localhost".equals(check)
                || check.endsWith(".localhost")
                || check.endsWith(".local")
                || check.endsWith(".internal")
                || check.endsWith(".home.arpa")) {
            return false;
        }
        String tld = check.substring(check.lastIndexOf('.') + 1);
        if (tld.isEmpty() || (tld.charAt(0) >= '0' && tld.charAt(0) <= '9')) {
            return false;
        }
        return true;
    }

    public static boolean isGeminiAppUrl(String rawUrl) {
        return "gemini.google.com".equals(extractHttpsHost(rawUrl));
    }

    private static String redactUrlForLog(String rawUrl) {
        if (rawUrl == null) return "<null>";
        String trimmed = rawUrl.trim();
        if (trimmed.isEmpty()) return "<empty>";
        int schemeSep = trimmed.indexOf("://");
        if (schemeSep < 0) {
            int colon = trimmed.indexOf(':');
            if (colon > 0 && colon <= 24) {
                return trimmed.substring(0, colon).toLowerCase(Locale.US) + ":<redacted>";
            }
            return "<redacted>";
        }
        String scheme = trimmed.substring(0, schemeSep).toLowerCase(Locale.US);
        int authStart = schemeSep + 3;
        int authEnd = trimmed.length();
        for (int i = authStart; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                authEnd = i;
                break;
            }
        }
        String authority = trimmed.substring(authStart, authEnd);
        int at = authority.lastIndexOf('@');
        if (at >= 0) {
            authority = "<redacted>@" + authority.substring(at + 1);
        }
        if (authority.length() > 128) {
            authority = authority.substring(0, 128) + "...";
        }
        return scheme + "://" + authority;
    }

    public static boolean shouldBlockNavigation(String rawUrl, boolean isMainFrame) {
        if (!isMainFrame && rawUrl != null) {
            String trimmed = rawUrl.trim();
            if ("about:blank".equalsIgnoreCase(trimmed) || "about:srcdoc".equalsIgnoreCase(trimmed)) {
                return false;
            }
        }
        if (isAllowedLoginUrl(rawUrl)) return false;
        try {
            Log.w("ZragyLoginDialog", "Blocked " + (isMainFrame ? "main" : "sub")
                    + " navigation: " + redactUrlForLog(rawUrl));
        } catch (Throwable ignored) {
        }
        return true;
    }

    @SuppressLint({"SetJavaScriptEnabled", "ClickableViewAccessibility"})
    @SuppressWarnings("deprecation")
    public static void show(final MainActivity activity, final Runnable onSaved) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;

            final String appLang = resolveAppLang(activity);
            final boolean[] captured = new boolean[]{false};
            final CookieManager cm = CookieManager.getInstance();
            cm.setAcceptCookie(true);

            final Dialog dialog = new Dialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

            final float density = activity.getResources().getDisplayMetrics().density;
            int padH = Math.round(14 * density);
            int padV = Math.round(10 * density);

            LinearLayout container = new LinearLayout(activity);
            container.setOrientation(LinearLayout.VERTICAL);
            container.setBackgroundColor(Color.parseColor("#0E1117"));
            container.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            LinearLayout header = new LinearLayout(activity);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.setBackgroundColor(Color.parseColor("#161B22"));
            header.setPadding(padH, padV, padH, padV);

            TextView title = new TextView(activity);
            title.setText("ZRagy (Gemini Web)");
            title.setTextColor(Color.WHITE);
            title.setTextSize(15f);
            LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            header.addView(title, titleLp);

            Button closeBtn = new Button(activity);
            closeBtn.setText(trClose(appLang));
            closeBtn.setAllCaps(false);
            closeBtn.setTextColor(Color.WHITE);
            closeBtn.setBackgroundColor(Color.TRANSPARENT);
            closeBtn.setMinHeight(Math.round(44 * density));
            closeBtn.setOnClickListener(v -> dialog.dismiss());
            header.addView(closeBtn, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            container.addView(header, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            final ProgressBar progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
            progress.setIndeterminate(false);
            progress.setMax(100);
            progress.setProgress(0);
            container.addView(progress, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.round(3 * density)));

            final WebView loginView = new WebView(activity);
            loginView.setBackgroundColor(Color.WHITE);
            loginView.setFocusable(true);
            loginView.setFocusableInTouchMode(true);
            loginView.setOnTouchListener((v, ev) -> {
                if (!v.hasFocus()) {
                    v.requestFocus();
                }
                return false;
            });

            WebSettings ws = loginView.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setDatabaseEnabled(true);
            ws.setAllowFileAccess(false);
            ws.setAllowContentAccess(false);
            ws.setAllowFileAccessFromFileURLs(false);
            ws.setAllowUniversalAccessFromFileURLs(false);
            ws.setGeolocationEnabled(false);
            ws.setSaveFormData(false);
            ws.setSupportMultipleWindows(false);
            ws.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            ws.setUserAgentString(CLEAN_MOBILE_UA);
            cm.setAcceptThirdPartyCookies(loginView, true);

            container.addView(loginView, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            dialog.setContentView(container);
            activity.setActiveZragyDialog(dialog);

            Window win = dialog.getWindow();
            if (win != null) {
                win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
                win.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
                // Ensure AlertDialog/Dialog never blocks soft keyboard inside WebView.
                win.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
                win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                        | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
                win.setStatusBarColor(Color.parseColor("#161B22"));
                win.setNavigationBarColor(Color.parseColor("#0E1117"));
            }

            dialog.setOnKeyListener((d, keyCode, event) -> {
                if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                    if (loginView.canGoBack()) {
                        loginView.goBack();
                        return true;
                    }
                    dialog.dismiss();
                    return true;
                }
                return false;
            });

            loginView.setWebChromeClient(new WebChromeClient() {
                @Override
                public void onProgressChanged(WebView view, int newProgress) {
                    if (newProgress >= 100) {
                        progress.setVisibility(View.GONE);
                    } else {
                        progress.setVisibility(View.VISIBLE);
                        progress.setProgress(newProgress);
                    }
                }

                @Override
                public boolean onConsoleMessage(android.webkit.ConsoleMessage consoleMessage) {
                    return true;
                }
            });

            loginView.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    String target = (request != null && request.getUrl() != null) ? request.getUrl().toString() : null;
                    boolean isMainFrame = request == null || request.isForMainFrame();
                    return shouldBlockNavigation(target, isMainFrame);
                }

                @Override
                @SuppressWarnings("deprecation")
                public boolean shouldOverrideUrlLoading(WebView view, String url) {
                    return shouldBlockNavigation(url, true);
                }

                @Override
                public void onPageFinished(WebView view, String url) {
                    progress.setVisibility(View.GONE);
                    tryCaptureSession(view, url);
                }

                @Override
                public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                    super.doUpdateVisitedHistory(view, url, isReload);
                    if (!captured[0] && isGeminiAppUrl(url)) {
                        view.postDelayed(() -> {
                            if (!captured[0] && !activity.isFinishing() && !activity.isDestroyed() && dialog.isShowing()) {
                                String current = view.getUrl();
                                tryCaptureSession(view, current != null ? current : url);
                            }
                        }, 800L);
                    }
                }

                private void tryCaptureSession(WebView view, String url) {
                    if (captured[0] || url == null) return;
                    if (isGeminiAppUrl(url)) {
                        String cookie = cm.getCookie(GEMINI_URL);
                        if (cookie == null || cookie.isEmpty()) {
                            cookie = cm.getCookie("https://gemini.google.com");
                        }
                        if (cookie != null && AUTH_COOKIE_PAT.matcher(cookie).find()) {
                            captured[0] = true;
                            final String finalCookie = cookie;
                            view.evaluateJavascript(
                                    "(function(){try{" +
                                    "var els=document.querySelectorAll('[aria-label*=\"@\"],[data-email]');" +
                                    "for(var i=0;i<els.length;i++){" +
                                    "var a=(els[i].getAttribute('data-email')||els[i].getAttribute('aria-label')||'');" +
                                    "var m=a.match(/[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}/);" +
                                    "if(m)return m[0].toLowerCase();" +
                                    "}" +
                                    "var t=(document.documentElement&&document.documentElement.innerHTML)||'';" +
                                    "var m2=t.match(/\"oPEP7c\":\"([A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})\"/);" +
                                    "if(m2)return m2[1].toLowerCase();" +
                                    "var m3=t.match(/\"email\":\"([A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})\"/);" +
                                    "if(m3)return m3[1].toLowerCase();" +
                                    "}catch(e){}return '';})()",
                                    rawEmail -> {
                                        final String email = (rawEmail != null && !rawEmail.equals("null"))
                                                ? rawEmail.replace("\"", "").trim().toLowerCase(Locale.US)
                                                : "";
                                        new Thread(() -> {
                                            String label = null;
                                            String errMsg = null;
                                            try {
                                                label = saveAccount(activity, email, finalCookie);
                                            } catch (Throwable t) {
                                                errMsg = t.getMessage();
                                            }
                                            final String fLabel = label;
                                            final String fErr = errMsg;
                                            activity.runOnUiThread(() -> {
                                                if (!activity.isFinishing() && !activity.isDestroyed()) {
                                                    if (fErr == null) {
                                                        Toast.makeText(activity, trConnected(appLang) + fLabel, Toast.LENGTH_LONG).show();
                                                        if (onSaved != null) onSaved.run();
                                                        triggerBackgroundSync(activity, onSaved);
                                                    } else {
                                                        Toast.makeText(activity, trSaveFailed(appLang) + fErr, Toast.LENGTH_LONG).show();
                                                    }
                                                    if (dialog.isShowing()) dialog.dismiss();
                                                }
                                            });
                                        }, "zr-zragy-save").start();
                                    });
                        }
                    }
                }
            });

            dialog.setOnDismissListener(d -> {
                activity.setActiveZragyDialog(null);
                deleteNonEngineWebStorage();
                try {
                    cm.removeAllCookies(cleared -> {
                        try {
                            cm.flush();
                        } catch (Throwable ignored) {
                        }
                    });
                } catch (Throwable ignored) {
                }
                try {
                    loginView.clearCache(true);
                    loginView.clearFormData();
                    loginView.clearHistory();
                    loginView.stopLoading();
                    container.removeView(loginView);
                    loginView.destroy();
                } catch (Throwable ignored) {
                }
            });

            dialog.show();
            loginView.requestFocus();
            try {
                deleteNonEngineWebStorage();
                cm.removeAllCookies(cleared -> {
                    try {
                        cm.flush();
                    } catch (Throwable ignored) {
                    }
                    if (!activity.isFinishing() && !activity.isDestroyed() && dialog.isShowing()) {
                        loginView.loadUrl(LOGIN_URL);
                        loginView.requestFocus();
                    }
                });
            } catch (Throwable t) {
                loginView.loadUrl(LOGIN_URL);
                loginView.requestFocus();
            }
        });
    }

    private static void deleteNonEngineWebStorage() {
        try {
            final WebStorage storage = WebStorage.getInstance();
            storage.getOrigins(origins -> {
                if (origins == null) return;
                for (Object key : origins.keySet()) {
                    if (!(key instanceof String)) continue;
                    String origin = (String) key;
                    if (!origin.startsWith("http://127.0.0.1:") && !origin.startsWith("http://localhost:")) {
                        try {
                            storage.deleteOrigin(origin);
                        } catch (Throwable ignored) {
                        }
                    }
                }
            });
        } catch (Throwable ignored) {
        }
    }

    public static void triggerBackgroundSync(final Context ctx, final Runnable onDone) {
        final Context appCtx = ctx.getApplicationContext();
        final File zragyBin = new File(appCtx.getFilesDir(), ".gemini/config/plugins/zragy/bin/zragy");
        if (isSymlink(zragyBin) || !zragyBin.isFile() || !zragyBin.canExecute()) return;
        new Thread(() -> {
            Process p = null;
            try {
                File prefixDir = new File(appCtx.getFilesDir(), "usr");
                ProcessBuilder pb = new ProcessBuilder(zragyBin.getAbsolutePath(), "sync");
                pb.environment().put("HOME", appCtx.getFilesDir().getAbsolutePath());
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
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    if (!p.waitFor(15L, java.util.concurrent.TimeUnit.SECONDS) && p.isAlive()) {
                        p.destroy();
                        if (!p.waitFor(2L, java.util.concurrent.TimeUnit.SECONDS) && p.isAlive()) {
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
                if (onDone != null) {
                    try { onDone.run(); } catch (Throwable ignored) {}
                }
            } catch (Throwable ignored) {
                if (p != null) {
                    try { p.destroy(); } catch (Throwable ignored2) {}
                }
            }
        }, "zr-zragy-sync").start();
    }

    public static String saveAccountFromCookiesTxt(Context ctx, String rawText) throws Exception {
        if (rawText == null || rawText.trim().isEmpty()) {
            throw new IllegalArgumentException("File cookies.txt kosong.");
        }
        StringBuilder sb = new StringBuilder();
        String[] lines = rawText.split("\\r?\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            String clean;
            if (trimmed.startsWith("#HttpOnly_")) {
                clean = trimmed.substring("#HttpOnly_".length());
            } else if (trimmed.startsWith("#")) {
                continue;
            } else {
                clean = trimmed;
            }
            String[] cols = clean.split("\t");
            if (cols.length < 7) continue;
            String domain = cols[0].trim().toLowerCase(Locale.US);
            if (domain.endsWith(".google.com") || domain.equals("google.com") || domain.equals("gemini.google.com")) {
                String name = cols[5].trim();
                String val = cols[6].trim();
                if (!name.isEmpty() && !val.isEmpty()
                        && name.indexOf('\r') < 0 && name.indexOf('\n') < 0 && name.indexOf('\0') < 0 && name.indexOf(';') < 0
                        && val.indexOf('\r') < 0 && val.indexOf('\n') < 0 && val.indexOf('\0') < 0 && val.indexOf(';') < 0) {
                    if (sb.length() > 0) sb.append("; ");
                    sb.append(name).append('=').append(val);
                }
            }
        }
        if (sb.length() == 0) {
            throw new IllegalArgumentException("Tidak ditemukan cookie google.com di file.");
        }
        return saveAccount(ctx, "", sb.toString());
    }

    public static String saveAccount(Context ctx, String email, String cookie) throws Exception {
        String normEmail = email != null ? email.trim().toLowerCase(Locale.US) : "";
        String idSeed = !normEmail.isEmpty()
                ? normEmail
                : cookie.substring(0, Math.min(32, cookie.length()));
        String id = accountIdFromEmail(idSeed);
        long dayKey = System.currentTimeMillis() / 86_400_000L;

        File homeDir = zragyHomeDir(ctx);
        File accDir = zragyAccountsDir(ctx);
        ensureDir0700(homeDir);
        ensureDir0700(accDir);

        JSONObject obj = new JSONObject();
        obj.put("id", id);
        obj.put("email", normEmail);
        obj.put("cookie", cookie);
        obj.put("available_models", new JSONArray());
        obj.put("active_mode_id", "");
        obj.put("cooldown_until_ms", 0);
        obj.put("requests_today", 0);
        obj.put("chars_sent_today", 0);
        obj.put("chars_recv_today", 0);
        obj.put("day_key", String.valueOf(dayKey));

        File accFile = new File(accDir, id + ".json");
        writeAtomic0600(accFile, obj.toString(2));

        File cfgFile = zragyConfigFile(ctx);
        synchronized (ZrAndroidBridge.ZRAGY_CONFIG_LOCK) {
            JSONObject cfg = new JSONObject();
            if (cfgFile.isFile() && !isSymlink(cfgFile)) {
                try (java.io.FileInputStream fis = new java.io.FileInputStream(cfgFile);
                     java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream()) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = fis.read(buf)) != -1 && bos.size() < 262144) {
                        bos.write(buf, 0, n);
                    }
                    if (bos.size() > 0) {
                        cfg = new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
                    }
                } catch (Throwable ignored) {
                }
            }
            if (!cfg.has("default_model")) cfg.put("default_model", "auto-best");
            if (!cfg.has("default_relay")) cfg.put("default_relay", false);
            cfg.put("active_account_id", id);
            writeAtomic0600(cfgFile, cfg.toString(2));
        }

        return !normEmail.isEmpty() ? normEmail : ("akun-" + id.substring(0, 6));
    }

    public static void ensureDir0700(File dir) {
        if (!dir.exists()) dir.mkdirs();
        try {
            Os.chmod(dir.getAbsolutePath(), 0700);
        } catch (Throwable ignored) {
        }
    }

    private static boolean isSymlink(File f) {
        try {
            return f != null && OsConstants.S_ISLNK(Os.lstat(f.getAbsolutePath()).st_mode);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void writeAtomic0600(File target, String content) throws Exception {
        if (isSymlink(target)) {
            throw new SecurityException("Refusing to overwrite symlink: " + target);
        }
        File parent = target.getParentFile();
        if (parent != null) ensureDir0700(parent);
        File tmp = new File(parent, target.getName() + ".tmp." + System.nanoTime());
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        boolean wrote = false;
        try {
            FileDescriptor fd = Os.open(
                    tmp.getAbsolutePath(),
                    OsConstants.O_WRONLY | OsConstants.O_CREAT | OsConstants.O_EXCL | OsConstants.O_NOFOLLOW,
                    0600);
            try {
                try (FileOutputStream fos = new FileOutputStream(fd)) {
                    fos.write(bytes);
                    fos.getFD().sync();
                    wrote = true;
                }
            } finally {
                try {
                    Os.close(fd);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable openErr) {
            tmp.delete();
            throw new java.io.IOException("Refusing non-atomic credential write: " + openErr.getMessage(), openErr);
        }
        if (!wrote) {
            tmp.delete();
            throw new IllegalStateException("Failed writing temp file: " + tmp);
        }
        try {
            Os.chmod(tmp.getAbsolutePath(), 0600);
        } catch (Throwable ignored) {
        }
        if (!tmp.renameTo(target)) {
            tmp.delete();
            throw new java.io.IOException("Failed atomic rename into " + target);
        }
        try {
            Os.chmod(target.getAbsolutePath(), 0600);
        } catch (Throwable ignored) {
        }
    }
}
