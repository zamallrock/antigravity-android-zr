package com.agy.zr.ui;

import android.net.Uri;
import android.webkit.WebResourceResponse;

import com.agy.zr.bridge.ZrAndroidBridge;
import com.agy.zr.core.CoreServerService;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Serves static web bundle assets directly from flash storage and injects the ZR bridge into index.html. */
public final class LocalAssetServer {

    private final File webDir;
    private final ZrAndroidBridge bridge;

    public LocalAssetServer(File webDir, ZrAndroidBridge bridge) {
        this.webDir = webDir;
        this.bridge = bridge;
    }

    public WebResourceResponse tryServe(String rawPath) {
        if (rawPath == null || rawPath.isEmpty()) {
            rawPath = "/";
        }
        String path = rawPath;
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        path = Uri.decode(path);
        if (path == null || path.contains("..") || path.indexOf('\0') >= 0) return null;

        // Pass API, ConnectRPC, crash reporting, and auth callbacks directly to language_server.
        if (path.startsWith("/exa.") || path.startsWith("/jetski.")
                || path.startsWith("/google.") || path.startsWith("/auth/")
                || path.startsWith("/_") || path.contains("Service/")
                || path.contains("connect-websocket")) {
            if (path.startsWith("/exa.") || path.startsWith("/jetski.") || path.contains("connect-websocket")) {
                CoreServerService.notifyAgentActivity();
            }
            return null;
        }

        if ("/".equals(path) || "/index.html".equals(path)) {
            File index = new File(webDir, "index.html");
            if (!index.isFile()) return null;
            try {
                String html = readUtf8(index);
                String injected = AppHtmlInjector.inject(html, bridge);
                byte[] bytes = injected.getBytes(StandardCharsets.UTF_8);
                Map<String, String> headers = new HashMap<>();
                headers.put("Cache-Control", "no-store");
                headers.put("X-Frame-Options", "DENY");
                return new WebResourceResponse(
                        "text/html", "utf-8", 200, "OK", headers, new ByteArrayInputStream(bytes));
            } catch (IOException e) {
                return null;
            }
        }

        if ("/zr/live-2b.webp".equals(path) || "/zr/live-2b-think.webp".equals(path) || "/zr/home-0.webp".equals(path)) {
            File asset = bridge == null ? null
                    : ("/zr/home-0.webp".equals(path)
                            ? bridge.getZrHomeAssetFile()
                            : ("/zr/live-2b-think.webp".equals(path)
                                    ? bridge.getZrRobotThinkAssetFile()
                                    : bridge.getZrRobotAssetFile()));
            if (asset == null || !asset.isFile()) return null;
            try {
                Map<String, String> headers = new HashMap<>();
                headers.put("Cache-Control", "no-store, no-cache, must-revalidate");
                headers.put("Content-Length", String.valueOf(asset.length()));
                return new WebResourceResponse("image/webp", null, 200, "OK", headers, new FileInputStream(asset));
            } catch (IOException e) {
                return null;
            }
        }

        String rel = path.startsWith("/") ? path.substring(1) : path;
        File target = new File(webDir, rel);
        try {
            String rootCanon = webDir.getCanonicalPath() + File.separator;
            if (!target.isFile() || !target.getCanonicalPath().startsWith(rootCanon)) {
                return null;
            }
            String mime = guessMime(rel);
            String enc = mime.startsWith("text/") || mime.contains("javascript") || mime.contains("json") || mime.contains("svg")
                    ? "utf-8" : null;
            Map<String, String> headers = new HashMap<>();
            headers.put("Cache-Control", rel.startsWith("zr/") ? "no-store, no-cache, must-revalidate" : "public, max-age=31536000, immutable");
            return new WebResourceResponse(mime, enc, 200, "OK", headers, new FileInputStream(target));
        } catch (IOException e) {
            return null;
        }
    }

    private static String readUtf8(File f) throws IOException {
        try (FileInputStream fis = new FileInputStream(f);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = fis.read(buf)) != -1) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String guessMime(String name) {
        String lower = name.toLowerCase();
        if (lower.endsWith(".js") || lower.endsWith(".mjs")) return "application/javascript";
        if (lower.endsWith(".css")) return "text/css";
        if (lower.endsWith(".html")) return "text/html";
        if (lower.endsWith(".json")) return "application/json";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".woff2")) return "font/woff2";
        if (lower.endsWith(".woff")) return "font/woff";
        if (lower.endsWith(".ttf")) return "font/ttf";
        if (lower.endsWith(".mp3")) return "audio/mpeg";
        if (lower.endsWith(".mp4")) return "video/mp4";
        if (lower.endsWith(".wasm")) return "application/wasm";
        return "application/octet-stream";
    }
}
