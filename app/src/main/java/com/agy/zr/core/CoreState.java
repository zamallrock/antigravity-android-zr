package com.agy.zr.core;

import com.agy.zr.BuildConfig;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/** Shared lifecycle state of the local language_server engine. */
public final class CoreState {

    public interface Listener {
        void onCoreReady(String baseUrl);
        void onCoreStatus(String message);
        void onCoreError(String error);
    }

    private static final String CSRF_TOKEN = UUID.randomUUID().toString();
    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();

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
