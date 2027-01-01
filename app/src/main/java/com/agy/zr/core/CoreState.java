package com.agy.zr.core;

import com.agy.zr.BuildConfig;

import java.security.SecureRandom;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Shared lifecycle state of the local language_server engine. */
public final class CoreState {

    public interface Listener {
        void onCoreReady(String baseUrl);
        void onCoreStatus(String message);
        void onCoreError(String error);
    }

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final String CSRF_TOKEN = generateSecureHex(32);
    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    public static String generateSecureHex(int numBytes) {
        if (numBytes <= 0) {
            throw new IllegalArgumentException("numBytes must be positive");
        }
        byte[] buf = new byte[numBytes];
        SECURE_RANDOM.nextBytes(buf);
        char[] out = new char[numBytes * 2];
        for (int i = 0; i < numBytes; i++) {
            int v = buf[i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
    }

    private static volatile boolean ready = false;
    private static volatile String baseUrl = "http://127.0.0.1:" + BuildConfig.ENGINE_PORT;
    private static volatile String lastStatus = "Starting Antigravity ZR engine...";
    private static volatile String lastError = null;

    private CoreState() {
    }

    public static String csrfToken() {
        return CSRF_TOKEN;
    }

    public static int port() {
        return BuildConfig.ENGINE_PORT;
    }

    public static String baseUrl() {
        return baseUrl;
    }

    public static boolean isReady() {
        return ready;
    }

    public static String lastStatus() {
        return lastStatus;
    }

    public static String lastError() {
        return lastError;
    }

    public static void addListener(Listener l) {
        if (l != null && !LISTENERS.contains(l)) {
            LISTENERS.add(l);
        }
    }

    public static void removeListener(Listener l) {
        LISTENERS.remove(l);
    }

    public static void markStatus(String msg) {
        lastStatus = msg;
        lastError = null;
        for (Listener l : LISTENERS) {
            try {
                l.onCoreStatus(msg);
            } catch (Throwable ignored) {
            }
        }
    }

    public static void markReady(String url) {
        baseUrl = url;
        ready = true;
        lastError = null;
        lastStatus = "Ready";
        for (Listener l : LISTENERS) {
            try {
                l.onCoreReady(url);
            } catch (Throwable ignored) {
            }
        }
    }

    public static void markStopped() {
        ready = false;
    }

    public static void markError(String err) {
        ready = false;
        lastError = err;
        for (Listener l : LISTENERS) {
            try {
                l.onCoreError(err);
            } catch (Throwable ignored) {
            }
        }
    }
}
