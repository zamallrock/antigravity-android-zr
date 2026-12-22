package com.agy.zr.backup;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Environment;

import com.agy.zr.runtime.RuntimePaths;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Portable category-selective backup and restore manager for files/.gemini user data.
 * Excludes OAuth tokens, private keys, certificates, and ephemeral caches.
 */
public final class BackupManager {

    public interface StateListener {
        void onStateChanged(String stateJson);
    }

    private static final String PREFS = "zr_backup_prefs";
    private static final String KEY_OPT_CONV = "opt_conv";
    private static final String KEY_OPT_SKILLS = "opt_skills";
    private static final String KEY_OPT_PROJ = "opt_proj";

    private static final int CAT_EXCLUDE = 0;
    private static final int CAT_CONV = 1;
    private static final int CAT_SKILLS = 2;
    private static final int CAT_PROJ = 3;

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Object STATE_LOCK = new Object();

    private static volatile boolean sBusy = false;
    private static volatile String sPhase = "idle";
    private static volatile int sProgressPercent = 0;
    private static volatile String sStatusText = "";
    private static volatile String sLastPath = "";
    private static volatile String sError = "";

    private static volatile long sConvBytes = 0L;
    private static volatile int sConvFiles = 0;
    private static volatile long sSkillsBytes = 0L;
    private static volatile int sSkillsFiles = 0;
    private static volatile long sProjBytes = 0L;
    private static volatile int sProjFiles = 0;
    private static volatile long sStatsComputedAtMs = 0L;

    private static final class FileItem {
        final File file;
        final String relPath;
        final int category;
        final long size;

        FileItem(File file, String relPath, int category, long size) {
            this.file = file;
            this.relPath = relPath;
            this.category = category;
            this.size = size;
        }
    }

    private final Context appContext;
    private final RuntimePaths paths;

    public BackupManager(Context context) {
        this.appContext = context.getApplicationContext();
        this.paths = new RuntimePaths(this.appContext);
    }

    public boolean[] getSavedOptions() {
        SharedPreferences sp = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return new boolean[] {
                sp.getBoolean(KEY_OPT_CONV, true),
                sp.getBoolean(KEY_OPT_SKILLS, true),
                sp.getBoolean(KEY_OPT_PROJ, true)
        };
    }

    public void setOptions(boolean conv, boolean skills, boolean proj) {
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_OPT_CONV, conv)
                .putBoolean(KEY_OPT_SKILLS, skills)
                .putBoolean(KEY_OPT_PROJ, proj)
                .apply();
    }

    public String getStateJson() {
        boolean[] opts = getSavedOptions();
        synchronized (STATE_LOCK) {
            long selBytes = (opts[0] ? sConvBytes : 0L)
                    + (opts[1] ? sSkillsBytes : 0L)
                    + (opts[2] ? sProjBytes : 0L);
            int selFiles = (opts[0] ? sConvFiles : 0)
                    + (opts[1] ? sSkillsFiles : 0)
                    + (opts[2] ? sProjFiles : 0);
            try {
                JSONObject o = new JSONObject();
                o.put("busy", sBusy);
                o.put("phase", sPhase);
                o.put("progressPercent", sProgressPercent);
                o.put("statusText", sStatusText);
                o.put("lastPath", sLastPath);
                o.put("error", sError);
                o.put("optConv", opts[0]);
                o.put("optSkills", opts[1]);
                o.put("optProj", opts[2]);
                o.put("totalBytes", selBytes);
                o.put("totalFiles", selFiles);
                o.put("convBytes", sConvBytes);
                o.put("convFiles", sConvFiles);
                o.put("skillsBytes", sSkillsBytes);
                o.put("skillsFiles", sSkillsFiles);
                o.put("projBytes", sProjBytes);
                o.put("projFiles", sProjFiles);
                o.put("statsReady", sStatsComputedAtMs > 0L);
                return o.toString();
            } catch (Throwable t) {
                return "{\"busy\":false,\"phase\":\"idle\",\"optConv\":true,\"optSkills\":true,\"optProj\":true}";
            }
        }
    }

    public void refreshStatsAsync(final boolean force, final StateListener listener) {
        long age = System.currentTimeMillis() - sStatsComputedAtMs;
        if (!force && sStatsComputedAtMs > 0L && age < 25_000L) {
            if (listener != null) listener.onStateChanged(getStateJson());
            return;
        }
        EXECUTOR.execute(() -> {
            computeStatsInternal();
            if (listener != null) listener.onStateChanged(getStateJson());
        });
    }

    public void exportBackupAsync(final boolean conv, final boolean skills, final boolean proj, final StateListener listener) {
        setOptions(conv, skills, proj);
        if (!conv && !skills && !proj) {
            synchronized (STATE_LOCK) {
                sBusy = false;
                sPhase = "error";
                sError = "Select at least one data category to export.";
            }
            if (listener != null) listener.onStateChanged(getStateJson());
            return;
        }
        synchronized (STATE_LOCK) {
            if (sBusy) return;
            sBusy = true;
            sPhase = "scanning";
            sProgressPercent = 0;
            sStatusText = "Scanning user data...";
            sError = "";
        }
        if (listener != null) listener.onStateChanged(getStateJson());

        EXECUTOR.execute(() -> {
            try {
                File out = exportBackupSync(conv, skills, proj, listener);
                synchronized (STATE_LOCK) {
                    sBusy = false;
                    sPhase = "done";
                    sProgressPercent = 100;
                    sStatusText = "Saved " + out.getName();
                    sLastPath = out.getAbsolutePath();
                    sError = "";
                }
            } catch (Throwable t) {
                synchronized (STATE_LOCK) {
                    sBusy = false;
                    sPhase = "error";
                    sProgressPercent = 0;
                    sStatusText = "";
                    sError = String.valueOf(t.getMessage());
                }
            }
            if (listener != null) listener.onStateChanged(getStateJson());
        });
    }

    public File exportBackupToDownloads() throws IOException {
        boolean[] opts = getSavedOptions();
        return exportBackupSync(opts[0], opts[1], opts[2], null);
    }

    private File exportBackupSync(boolean conv, boolean skills, boolean proj, StateListener listener) throws IOException {
        File gemini = paths.geminiDir();
        if (!gemini.isDirectory()) {
            throw new IOException("No user data found in .gemini");
        }
        List<FileItem> all = scanItems(gemini);
        List<FileItem> selected = new ArrayList<>();
        long totalBytes = 0L;
        for (FileItem item : all) {
            if ((item.category == CAT_CONV && conv)
                    || (item.category == CAT_SKILLS && skills)
                    || (item.category == CAT_PROJ && proj)) {
                selected.add(item);
                totalBytes += Math.max(1L, item.size);
            }
        }
        if (selected.isEmpty()) {
            throw new IOException("No matching files found for the selected categories.");
        }

        File downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        if (downloads == null || (!downloads.exists() && !downloads.mkdirs())) {
            downloads = appContext.getExternalFilesDir(null);
        }
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        File outFile = new File(downloads, "Antigravity-ZR-Backup-" + stamp + ".zip");
        File tmpFile = new File(downloads, ".Antigravity-ZR-Backup-" + stamp + ".zip.part");

        long writtenBytes = 0L;
        int lastPct = -1;
        byte[] buf = new byte[65536];
        try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(tmpFile), 65536))) {
            int count = selected.size();
            for (int i = 0; i < count; i++) {
                FileItem item = selected.get(i);
                zos.putNextEntry(new ZipEntry(item.relPath));
                try (BufferedInputStream bis = new BufferedInputStream(new FileInputStream(item.file), 65536)) {
                    int n;
                    while ((n = bis.read(buf)) != -1) {
                        zos.write(buf, 0, n);
                        writtenBytes += n;
                    }
                }
                zos.closeEntry();

                int pct = totalBytes > 0 ? (int) Math.min(99L, (writtenBytes * 100L) / totalBytes) : ((i + 1) * 100 / count);
                if (pct != lastPct && listener != null) {
                    lastPct = pct;
                    synchronized (STATE_LOCK) {
                        sPhase = "compressing";
                        sProgressPercent = pct;
                        sStatusText = "Compressing (" + (i + 1) + "/" + count + " files)...";
                    }
                    listener.onStateChanged(getStateJson());
                }
            }
            zos.flush();
        } catch (IOException ex) {
            if (tmpFile.exists()) tmpFile.delete();
            throw ex;
        }
        if (outFile.exists()) outFile.delete();
        if (!tmpFile.renameTo(outFile)) {
            throw new IOException("Cannot finalize backup ZIP at " + outFile.getAbsolutePath());
        }
        try {
            MediaScannerConnection.scanFile(appContext, new String[] { outFile.getAbsolutePath() }, null, null);
        } catch (Throwable ignored) {
        }
        return outFile;
    }

    public int restoreFromUri(Uri uri) throws IOException {
        boolean[] opts = getSavedOptions();
        return restoreFromUri(uri, opts[0], opts[1], opts[2]);
    }

    public int restoreFromUri(Uri uri, boolean conv, boolean skills, boolean proj) throws IOException {
        File gemini = paths.geminiDir();
        gemini.mkdirs();
        String rootCanon = gemini.getCanonicalPath() + File.separator;
        int restored = 0;
        try (InputStream raw = appContext.getContentResolver().openInputStream(uri)) {
            if (raw == null) throw new IOException("Cannot open selected backup file");
            try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(raw, 65536))) {
                ZipEntry e;
                byte[] buf = new byte[65536];
                while ((e = zis.getNextEntry()) != null) {
                    String name = e.getName().replace('\\', '/').replaceFirst("^/+", "");
                    if (name.isEmpty() || name.contains("..")) continue;
                    int cat = classifyRelativePath(name);
                    if (cat == CAT_EXCLUDE) continue;
                    if ((cat == CAT_CONV && !conv)
                            || (cat == CAT_SKILLS && !skills)
                            || (cat == CAT_PROJ && !proj)) {
                        continue;
                    }
                    File out = new File(gemini, name);
                    if (!out.getCanonicalPath().startsWith(rootCanon)) continue;
                    if (e.isDirectory()) {
                        out.mkdirs();
                    } else {
                        File parent = out.getParentFile();
                        if (parent != null) parent.mkdirs();
                        try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(out), 65536)) {
                            int n;
                            while ((n = zis.read(buf)) != -1) bos.write(buf, 0, n);
                        }
                        restored++;
                    }
                }
            }
        }
        sStatsComputedAtMs = 0L;
        return restored;
    }

    private void computeStatsInternal() {
        File gemini = paths.geminiDir();
        List<FileItem> all = gemini.isDirectory() ? scanItems(gemini) : new ArrayList<>();
        long cb = 0L, sb = 0L, pb = 0L;
        int cf = 0, sf = 0, pf = 0;
        for (FileItem item : all) {
            if (item.category == CAT_CONV) {
                cb += item.size;
                cf++;
            } else if (item.category == CAT_SKILLS) {
                sb += item.size;
                sf++;
            } else if (item.category == CAT_PROJ) {
                pb += item.size;
                pf++;
            }
        }
        synchronized (STATE_LOCK) {
            sConvBytes = cb;
            sConvFiles = cf;
            sSkillsBytes = sb;
            sSkillsFiles = sf;
            sProjBytes = pb;
            sProjFiles = pf;
            sStatsComputedAtMs = System.currentTimeMillis();
        }
    }

    private static List<FileItem> scanItems(File root) {
        List<FileItem> out = new ArrayList<>();
        collectRecursive(root, "", out);
        return out;
    }

    private static void collectRecursive(File dir, String prefix, List<FileItem> out) {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File f : kids) {
            String rel = prefix.isEmpty() ? f.getName() : prefix + "/" + f.getName();
            if (isExcludedRelPath(rel)) continue;
            if (f.isDirectory()) {
                collectRecursive(f, rel, out);
            } else if (f.isFile()) {
                int cat = classifyRelativePath(rel);
                if (cat != CAT_EXCLUDE) {
                    out.add(new FileItem(f, rel, cat, f.length()));
                }
            }
        }
    }

    private static boolean isExcludedRelPath(String rel) {
        String lower = rel.toLowerCase(Locale.US);
        String wrapped = "/" + lower + "/";
        if (wrapped.contains("/scratch/")
                || wrapped.contains("/cache/")
                || wrapped.contains("/tmp/")
                || wrapped.contains("/daemon/")
                || wrapped.contains("/crashes/")
                || wrapped.contains("/plugin_cli_shims/")
                || wrapped.contains("/__pycache__/")
                || wrapped.contains("/.zr-stage-")
                || wrapped.contains("/.stage-")
                || wrapped.contains("/target/")
                || wrapped.contains("/node_modules/")
                || wrapped.contains("/browser_recordings/")) {
            return true;
        }
        String base = lower;
        int slash = lower.lastIndexOf('/');
        if (slash >= 0) base = lower.substring(slash + 1);
        if (base.contains("oauth")
                || base.contains("token")
                || base.equals(".netrc")
                || base.endsWith(".jks")
                || base.endsWith(".keystore")
                || base.endsWith(".p12")
                || base.endsWith(".pem")
                || base.endsWith(".key")
                || base.startsWith("adbkey")
                || base.equals("known_hosts")
                || base.equals("id_rsa")
                || base.equals("id_ed25519")
                || base.endsWith(".tmp")
                || base.endsWith(".part")
                || base.endsWith(".lock")) {
            return true;
        }
        return false;
    }

    private static int classifyRelativePath(String rel) {
        if (isExcludedRelPath(rel)) return CAT_EXCLUDE;
        String lower = rel.toLowerCase(Locale.US);
        if (lower.startsWith("antigravity-app/conversations")
                || lower.startsWith("antigravity-app/brain")
                || lower.startsWith("antigravity-app/annotations")
                || lower.startsWith("antigravity-app/voice_chats")
                || lower.startsWith("antigravity-app/implicit")
                || lower.startsWith("antigravity-app/knowledge")
                || lower.startsWith("antigravity-app/conversation_summaries")) {
            return CAT_CONV;
        }
        if (lower.startsWith("config/skills")
                || lower.startsWith("config/plugins")
                || lower.startsWith("config/agents")
                || lower.startsWith("config/motion-primitives")
                || lower.startsWith("config/voice-references")
                || lower.equals("config/agents.md")
                || lower.equals("config/gemini.md")
                || lower.startsWith("antigravity-app/skills")
                || lower.startsWith("antigravity-app/memories")) {
            return CAT_SKILLS;
        }
        if (lower.startsWith("config/projects")
                || lower.equals("config/config.json")
                || lower.equals("config/mcp_config.json")
                || lower.equals("config/settings.json")
                || lower.startsWith("antigravity-app/global_workflows")
                || lower.startsWith("antigravity-app/code_tracker")
                || lower.startsWith("antigravity-app/user_settings")
                || lower.equals("antigravity-app/installation_id")) {
            return CAT_PROJ;
        }
        if (lower.startsWith("config/")) {
            return CAT_PROJ;
        }
        if (lower.startsWith("antigravity-app/")) {
            return CAT_CONV;
        }
        return CAT_PROJ;
    }
}
