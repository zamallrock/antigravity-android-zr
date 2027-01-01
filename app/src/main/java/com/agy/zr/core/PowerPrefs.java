package com.agy.zr.core;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

/** Persists background, wake-lock, and idle auto-stop settings for the local engine. */
public final class PowerPrefs {

    private static final String PREFS = "zr_power_prefs";
    private static final String KEY_KEEP_AWAKE = "keep_awake_always";
    private static final String KEY_STOP_ON_SWIPE = "stop_on_swipe";
    private static final String KEY_IDLE_MINUTES = "idle_timeout_minutes";

    public static final class State {
        public final boolean keepAwakeAlways;
        public final boolean stopOnSwipe;
        public final int idleTimeoutMinutes;

        public State(boolean keepAwakeAlways, boolean stopOnSwipe, int idleTimeoutMinutes) {
            this.keepAwakeAlways = keepAwakeAlways;
            this.stopOnSwipe = stopOnSwipe;
            this.idleTimeoutMinutes = sanitizeIdleMinutes(idleTimeoutMinutes);
        }

        public String toJsonString() {
            try {
                JSONObject o = new JSONObject();
                o.put("keepAwakeAlways", keepAwakeAlways);
                o.put("stopOnSwipe", stopOnSwipe);
                o.put("idleTimeoutMinutes", idleTimeoutMinutes);
                return o.toString();
            } catch (Throwable t) {
                return "{\"keepAwakeAlways\":false,\"stopOnSwipe\":false,\"idleTimeoutMinutes\":10}";
            }
        }
    }

    private PowerPrefs() {
    }

    public static int sanitizeIdleMinutes(int minutes) {
        if (minutes <= 0) return 0;
        if (minutes == 5 || minutes == 10 || minutes == 15 || minutes == 30 || minutes == 60) return minutes;
        if (minutes < 8) return 5;
        if (minutes < 13) return 10;
        if (minutes < 22) return 15;
        if (minutes < 45) return 30;
        return 60;
    }

    public static State load(Context context) {
        SharedPreferences sp = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return new State(
                sp.getBoolean(KEY_KEEP_AWAKE, false),
                sp.getBoolean(KEY_STOP_ON_SWIPE, false),
                sp.getInt(KEY_IDLE_MINUTES, 10));
    }

    public static State save(Context context, boolean keepAwakeAlways, boolean stopOnSwipe, int idleTimeoutMinutes) {
        int sanitized = sanitizeIdleMinutes(idleTimeoutMinutes);
        context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_KEEP_AWAKE, keepAwakeAlways)
                .putBoolean(KEY_STOP_ON_SWIPE, stopOnSwipe)
                .putInt(KEY_IDLE_MINUTES, sanitized)
                .apply();
        return new State(keepAwakeAlways, stopOnSwipe, sanitized);
    }

    public static String toJson(Context context) {
        return load(context).toJsonString();
    }
}
