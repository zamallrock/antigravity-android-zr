package com.agy.zr.ui;

import android.content.Intent;
import android.net.Uri;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import com.agy.zr.core.CoreState;
import com.agy.zr.update.ZrUpdateManager;

/** Routes loopback static assets to flash storage and external links to the Android browser. */
public final class ZrWebViewClient extends WebViewClient {

    private final MainActivity activity;
    private final LocalAssetServer assetServer;

    public ZrWebViewClient(MainActivity activity, LocalAssetServer assetServer) {
        this.activity = activity;
        this.assetServer = assetServer;
    }

    @Override
    public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
        Uri uri = request.getUrl();
        if (uri != null && isEngineOrigin(uri) && "GET".equalsIgnoreCase(request.getMethod())) {
            WebResourceResponse res = assetServer.tryServe(uri.getEncodedPath());
            if (res != null) {
                return res;
            }
        }
        return super.shouldInterceptRequest(view, request);
    }

    @Override
    public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
        Uri uri = request.getUrl();
        if (uri == null) return false;
        if (isEngineOrigin(uri)) return false;
        if (!request.isForMainFrame()) return true;
        String scheme = uri.getScheme();
        if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
            try {
                activity.startActivity(new Intent(Intent.ACTION_VIEW, uri));
            } catch (Throwable ignored) {
            }
            return true;
        }
        // Block non-engine non-http(s) navigation (file://, content://, data:, javascript:).
        return true;
    }

    @Override
    public void onPageFinished(WebView view, String url) {
        super.onPageFinished(view, url);
        ZrUpdateManager.getInstance(activity).attachWebView(view);
        activity.scheduleFallbackSplashDismiss();
    }

    private static boolean isEngineOrigin(Uri uri) {
        if (!"http".equalsIgnoreCase(uri.getScheme())) return false;
        if (uri.getUserInfo() != null && !uri.getUserInfo().isEmpty()) return false;
        String host = uri.getHost();
        if (!"127.0.0.1".equals(host) && !"localhost".equals(host)) return false;
        return uri.getPort() == CoreState.port();
    }
}
