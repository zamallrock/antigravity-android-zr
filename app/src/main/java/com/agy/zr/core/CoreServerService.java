package com.agy.zr.core;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import com.agy.zr.BuildConfig;
import com.agy.zr.R;
import com.agy.zr.ui.MainActivity;

/** Foreground service hosting the Antigravity ZR core supervisor. */
public final class CoreServerService extends Service {

    public static final String ACTION_START = "com.agy.zr.action.START";
    public static final String ACTION_STOP = "com.agy.zr.action.STOP";
    public static final String ACTION_RELAUNCH = "com.agy.zr.action.RELAUNCH";
    public static final String ACTION_SYNC_POWER = "com.agy.zr.action.SYNC_POWER";

    private static final String CHANNEL_ID = "zr_core_service_v2";
    private static final int NOTIFICATION_ID = 1002;
    private static final long IDLE_CHECK_INTERVAL_MS = 60_000L;
    private static final long RECENT_AGENT_ACTIVITY_GRACE_MS = 12_000L;

    private static volatile CoreProcessSupervisor supervisor;
    private static volatile CoreServerService activeService;
    private static volatile boolean mainActivityVisible = false;
    private static volatile long lastBackgroundedMs = System.currentTimeMillis();

    private final Handler serviceHandler = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock wakeLock;
    private boolean idleTimerScheduled = false;

    private final Runnable idleCheckRunnable = new Runnable() {
        @Override
        public void run() {
            if (activeService != CoreServerService.this) return;
            evaluateIdleAutoStop();
            serviceHandler.postDelayed(this, IDLE_CHECK_INTERVAL_MS);
        }
    };

    public static void ensureStarted(Context context) {
        Intent i = new Intent(context.getApplicationContext(), CoreServerService.class);
        i.setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.getApplicationContext().startForegroundService(i);
        } else {
            context.getApplicationContext().startService(i);
        }
    }

    public static void requestRelaunch(Context context) {
        Intent i = new Intent(context.getApplicationContext(), CoreServerService.class);
        i.setAction(ACTION_RELAUNCH);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.getApplicationContext().startForegroundService(i);
        } else {
            context.getApplicationContext().startService(i);
        }
    }

    public static void requestStop(Context context) {
        try {
            context.getApplicationContext().stopService(
                    new Intent(context.getApplicationContext(), CoreServerService.class));
        } catch (Throwable ignored) {
        }
    }

    public static boolean isActive() {
        return activeService != null;
    }

    public static boolean isMainActivityVisible() {
        return mainActivityVisible;
    }

    /** Stops the core process synchronously before mutating files/.gemini (e.g. backup restore). */
    public static void stopEngineForMaintenance() {
        CoreProcessSupervisor sup = supervisor;
        if (sup != null) {
            sup.stop();
        }
    }

    public static void syncPowerSettings(Context context) {
        CoreServerService svc = activeService;
        if (svc != null) {
            svc.serviceHandler.post(svc::applyPowerPolicy);
        }
    }

    public static void setMainActivityVisible(boolean visible) {
        mainActivityVisible = visible;
        if (visible) {
            notifyAgentActivity();
        } else {
            lastBackgroundedMs = System.currentTimeMillis();
        }
        CoreServerService svc = activeService;
        if (svc != null) {
            svc.serviceHandler.post(svc::applyPowerPolicy);
        }
    }

    public static void notifyAgentActivity() {
        CoreProcessSupervisor sup = supervisor;
        if (sup != null) {
            sup.touchActivity();
        }
    }

    public static void stopAndExit(Activity activity) {
        CoreProcessSupervisor sup = supervisor;
        if (sup != null) {
            sup.stop();
        }
        Context appCtx = activity != null ? activity.getApplicationContext() : null;
        if (appCtx != null) {
            requestStop(appCtx);
        }
        if (activity != null) {
            activity.runOnUiThread(() -> {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        activity.finishAndRemoveTask();
                    } else {
                        activity.finish();
                    }
                } catch (Throwable ignored) {
                }
            });
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        activeService = this;
        if (supervisor == null) {
            supervisor = new CoreProcessSupervisor(this);
        }
        startForeground(NOTIFICATION_ID, buildNotification());
        applyPowerPolicy();
        scheduleIdleCheck();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            shutdownEngineAndStopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_SYNC_POWER.equals(action)) {
            applyPowerPolicy();
            return START_STICKY;
        }
        if (ACTION_RELAUNCH.equals(action)) {
            if (supervisor != null) {
                final CoreProcessSupervisor sup = supervisor;
                Thread t = new Thread(sup::restart, "ZrCoreRelaunch");
                t.setDaemon(true);
                t.start();
            }
            applyPowerPolicy();
            return START_STICKY;
        }
        if (supervisor != null) {
            supervisor.start();
        }
        applyPowerPolicy();
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        PowerPrefs.State prefs = PowerPrefs.load(this);
        if (prefs.stopOnSwipe && isEngineIdleForStop()) {
            shutdownEngineAndStopSelf();
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        if (activeService == this) {
            activeService = null;
        }
        idleTimerScheduled = false;
        serviceHandler.removeCallbacks(idleCheckRunnable);
        if (supervisor != null) {
            final CoreProcessSupervisor sup = supervisor;
            Thread t = new Thread(sup::stop, "ZrCoreStop");
            t.setDaemon(true);
            t.start();
        }
        releaseWakeLock();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm != null) {
            try {
                nm.cancel(1001);
                nm.deleteNotificationChannel("zr_core_service");
            } catch (Throwable ignored) {
            }
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    "Antigravity ZR Core",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }

        int piFlags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                ? (PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)
                : PendingIntent.FLAG_UPDATE_CURRENT;

        Intent openIntent = new Intent(this, MainActivity.class);
        openIntent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(this, 1, openIntent, piFlags);

        Intent stopIntent = new Intent(this, CoreServerService.class);
        stopIntent.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 2, stopIntent, piFlags);

        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return b.setSmallIcon(R.drawable.ic_notification)
                .setColor(0xFF000000)
                .setContentTitle("Antigravity ZR")
                .setContentText("Core running")
                .setContentIntent(openPi)
                .setOngoing(true)
                .addAction(0, "Stop", stopPi)
                .build();
    }

    private void shutdownEngineAndStopSelf() {
        idleTimerScheduled = false;
        serviceHandler.removeCallbacks(idleCheckRunnable);
        if (supervisor != null) {
            final CoreProcessSupervisor sup = supervisor;
            Thread t = new Thread(sup::stop, "ZrCoreShutdown");
            t.setDaemon(true);
            t.start();
        }
        releaseWakeLock();
        stopForeground(true);
        stopSelf();
    }

    private void scheduleIdleCheck() {
        if (!idleTimerScheduled) {
            idleTimerScheduled = true;
            serviceHandler.postDelayed(idleCheckRunnable, IDLE_CHECK_INTERVAL_MS);
        }
    }

    private boolean isEngineIdleForStop() {
        if (supervisor == null || !supervisor.isRunning()) return true;
        long sinceActivity = System.currentTimeMillis() - supervisor.lastActivityMs();
        return sinceActivity >= RECENT_AGENT_ACTIVITY_GRACE_MS;
    }

    private void evaluateIdleAutoStop() {
        PowerPrefs.State prefs = PowerPrefs.load(this);
        if (prefs.idleTimeoutMinutes <= 0 || prefs.keepAwakeAlways) return;
        if (mainActivityVisible) return;
        if (supervisor == null || !supervisor.isRunning()) return;
        long refMs = Math.max(supervisor.lastActivityMs(), lastBackgroundedMs);
        long idleMs = System.currentTimeMillis() - refMs;
        long limitMs = prefs.idleTimeoutMinutes * 60_000L;
        if (idleMs >= limitMs) {
            shutdownEngineAndStopSelf();
        }
    }

    private void applyPowerPolicy() {
        PowerPrefs.State prefs = PowerPrefs.load(this);
        if (prefs.keepAwakeAlways) {
            acquireWakeLock(0L);
        } else {
            releaseWakeLock();
        }
    }

    private void acquireWakeLock(long timeoutMs) {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null && wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "com.agy.zr:CoreEngine");
                wakeLock.setReferenceCounted(false);
            }
            if (wakeLock != null && !wakeLock.isHeld()) {
                if (timeoutMs > 0L) {
                    wakeLock.acquire(timeoutMs);
                } else {
                    wakeLock.acquire();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Throwable ignored) {
        }
        wakeLock = null;
    }
}
