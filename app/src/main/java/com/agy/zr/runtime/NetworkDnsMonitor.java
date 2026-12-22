package com.agy.zr.runtime;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkRequest;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Tracks active Android DNS servers and keeps files/etc/resolv.conf updated in place. */
public final class NetworkDnsMonitor {

    private static final String TAG = "ZrDnsMonitor";
    private final Context appContext;
    private final RuntimePaths paths;
    private ConnectivityManager.NetworkCallback callback;

    public NetworkDnsMonitor(Context context, RuntimePaths paths) {
        this.appContext = context.getApplicationContext();
        this.paths = paths;
    }

    public synchronized void writeNow() {
        List<String> dns = collectDnsServers();
        StringBuilder sb = new StringBuilder();
        for (String ip : dns) {
            sb.append("nameserver ").append(ip).append('\n');
        }
        sb.append("nameserver 8.8.8.8\n");
        sb.append("nameserver 1.1.1.1\n");
        byte[] content = sb.toString().getBytes(StandardCharsets.UTF_8);
        atomicWrite(paths.resolvConf(), content);
        File usrEtc = new File(new File(paths.usrDir(), "etc"), "resolv.conf");
        if (paths.usrDir().isDirectory()) {
            atomicWrite(usrEtc, content);
        }
    }

    public synchronized void start() {
        writeNow();
        if (callback != null) {
            return;
        }
        try {
            ConnectivityManager cm = (ConnectivityManager) appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return;
            }
            callback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    writeNow();
                }

                @Override
                public void onLinkPropertiesChanged(Network network, LinkProperties linkProperties) {
                    writeNow();
                }
            };
            cm.registerNetworkCallback(new NetworkRequest.Builder().build(), callback);
        } catch (Throwable t) {
            Log.w(TAG, "DNS callback registration failed: " + t.getMessage());
        }
    }

    public synchronized void stop() {
        if (callback == null) {
            return;
        }
        try {
            ConnectivityManager cm = (ConnectivityManager) appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                cm.unregisterNetworkCallback(callback);
            }
        } catch (Throwable ignored) {
        }
        callback = null;
    }

    private List<String> collectDnsServers() {
        List<String> v4 = new ArrayList<>();
        List<String> v6 = new ArrayList<>();
        try {
            ConnectivityManager cm = (ConnectivityManager) appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                Network active = cm.getActiveNetwork();
                if (active != null) {
                    LinkProperties lp = cm.getLinkProperties(active);
                    if (lp != null) {
                        for (InetAddress addr : lp.getDnsServers()) {
                            if (addr.isLinkLocalAddress()) continue;
                            String host = addr.getHostAddress();
                            if (host == null || host.isEmpty()) continue;
                            int pct = host.indexOf('%');
                            if (pct > 0) host = host.substring(0, pct);
                            if (addr instanceof Inet4Address) {
                                v4.add(host);
                            } else {
                                v6.add(host);
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        v4.addAll(v6);
        return v4;
    }

    private static void atomicWrite(File target, byte[] data) {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        File tmp = new File(parent, target.getName() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(data);
            fos.getFD().sync();
        } catch (IOException e) {
            Log.w(TAG, "Failed writing " + target + ": " + e.getMessage());
            return;
        }
        if (!tmp.renameTo(target)) {
            try (FileOutputStream fos = new FileOutputStream(target)) {
                fos.write(data);
            } catch (IOException ignored) {
            }
            tmp.delete();
        }
    }
}
