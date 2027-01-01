package com.agy.zr.ui;

import android.net.Uri;
import android.util.Log;
import android.webkit.ConsoleMessage;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebView;

import com.agy.zr.core.CoreState;

import java.util.regex.Pattern;

/** Handles microphone permissions for Live Voice and file pickers inside the WebView. */
public final class ZrWebChromeClient extends WebChromeClient {

    private static final String TAG = "ZrWebChrome";
    private static final int MAX_LOG_LEN = 512;
    private static final Pattern BEARER_PAT = Pattern.compile("(?i)Bearer\\s+[A-Za-z0-9._~+/=-]{8,}");
    private static final Pattern COOKIE_PAT = Pattern.compile(
            "(__Secure-(?:1|3)PSID(?:TS|CC)?|SID|HSID|SSID|SAPISID|APISID|NID)=[^\\s;,\"']+");
    private static final Pattern TOKEN_PAT = Pattern.compile(
            "(?:gh[pousr]_[A-Za-z0-9]{16,}|github_pat_[A-Za-z0-9_]{16,}|AIza[0-9A-Za-z_-]{20,}|ya29\\.[A-Za-z0-9._-]{16,})");
    private static final Pattern KV_PAT = Pattern.compile(
            "(?i)(csrf_token|access_token|refresh_token|id_token|api_key|authorization)([=:]\\s*)([^\\s&,\"']+)");

    private final MainActivity activity;

    public static String sanitizeLogMessage(String raw) {
        if (raw == null) return "";
        String s = BEARER_PAT.matcher(raw).replaceAll("Bearer [REDACTED]");
        s = COOKIE_PAT.matcher(s).replaceAll("$1=[REDACTED]");
        s = TOKEN_PAT.matcher(s).replaceAll("[REDACTED]");
        s = KV_PAT.matcher(s).replaceAll("$1$2[REDACTED]");
        if (s.length() > MAX_LOG_LEN) {
            s = s.substring(0, MAX_LOG_LEN) + "...";
        }
        return s;
    }

    private static String sanitizeSourceId(String raw) {
        if (raw == null) return "";
        int q = raw.indexOf('?');
        String clean = q >= 0 ? raw.substring(0, q) : raw;
        int f = clean.indexOf('#');
        if (f >= 0) clean = clean.substring(0, f);
        return sanitizeLogMessage(clean);
    }

    public ZrWebChromeClient(MainActivity activity) {
        this.activity = activity;
    }

    @Override
    public void onPermissionRequest(final PermissionRequest request) {
        activity.runOnUiThread(() -> {
            Uri origin = request.getOrigin();
            String scheme = origin != null ? origin.getScheme() : null;
            String host = origin != null ? origin.getHost() : null;
            int port = origin != null ? origin.getPort() : -1;
            String userInfo = origin != null ? origin.getUserInfo() : null;
            boolean trustedOrigin = "http".equalsIgnoreCase(scheme)
                    && (userInfo == null || userInfo.isEmpty())
                    && ("127.0.0.1".equals(host) || "localhost".equals(host))
                    && port == CoreState.port();
            if (!trustedOrigin) {
                request.deny();
                return;
            }
            String[] res = request.getResources();
            if (res != null) {
                for (String r : res) {
                    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) {
                        request.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                        return;
                    }
                }
            }
            request.deny();
        });
    }

    @Override
    public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> filePathCallback,
                                     FileChooserParams fileChooserParams) {
        return activity.openWebFileChooser(filePathCallback, fileChooserParams);
    }

    @Override
    public boolean onConsoleMessage(ConsoleMessage consoleMessage) {
        if (consoleMessage != null && consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
            Log.e(TAG, sanitizeSourceId(consoleMessage.sourceId())
                    + ":" + consoleMessage.lineNumber()
                    + " " + sanitizeLogMessage(consoleMessage.message()));
        }
        return true;
    }
}
