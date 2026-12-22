package com.agy.zr.ui;

import android.net.Uri;
import android.util.Log;
import android.webkit.ConsoleMessage;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebView;

import com.agy.zr.core.CoreState;

/** Handles microphone permissions for Live Voice and file pickers inside the WebView. */
public final class ZrWebChromeClient extends WebChromeClient {

    private static final String TAG = "ZrWebChrome";
    private final MainActivity activity;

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
            boolean trustedOrigin = "http".equalsIgnoreCase(scheme)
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
            Log.e(TAG, consoleMessage.sourceId() + ":" + consoleMessage.lineNumber() + " " + consoleMessage.message());
        }
        return true;
    }
}
