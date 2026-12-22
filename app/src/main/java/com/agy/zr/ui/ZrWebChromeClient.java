package com.agy.zr.ui;

import android.net.Uri;
import android.util.Log;
import android.webkit.ConsoleMessage;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebView;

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
            String[] res = request.getResources();
            if (res != null && res.length > 0) {
                request.grant(res);
            } else {
                request.deny();
            }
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
