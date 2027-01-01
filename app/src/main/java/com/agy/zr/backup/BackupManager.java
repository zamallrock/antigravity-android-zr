package com.agy.zr.backup;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;

import com.agy.zr.runtime.RuntimePaths;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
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

    public interface RestoreCallback {
        void onComplete(int restoredCount, String errorMessage);
    }

    private static final int MAX_RESTORE_ENTRIES = 50_000;
    private static final long MAX_RESTORE_BYTES = 2L * 1024L * 1024L * 1024L;

    private static final String PREFS = "zr_backup_prefs";
    private static final String KEY_OPT_CONV = "opt_conv";
    private static final String KEY_OPT_SKILLS = "opt_skills";
    private static final String KEY_OPT_PROJ = "opt_proj";
    private static final String KEY_LAST_URI = "last_uri";
    private static final String KEY_LAST_NAME = "last_name";
    private static final String KEY_LAST_FOLDER = "last_folder";
    private static final String DEFAULT_DOWNLOADS_DOC_URI =
            "content://com.android.externalstorage.documents/document/primary%3ADownload";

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

    public String suggestedBackupFileName() {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        return "Antigravity-ZR-Backup-" + stamp + ".zip";
    }

    public Uri getInitialPickerUri() {
        SharedPreferences sp = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String saved = sp.getString(KEY_LAST_URI, "");
        if (saved != null && !saved.isEmpty()) {
            try {
                return Uri.parse(saved);
            } catch (Throwable ignored) {
            }
        }
        return Uri.parse(DEFAULT_DOWNLOADS_DOC_URI);
    }

    private void persistLastBackup(Uri uri, String displayName, String folderLabel) {
        SharedPreferences.Editor ed = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
        if (uri != null) ed.putString(KEY_LAST_URI, uri.toString());
        if (displayName != null) ed.putString(KEY_LAST_NAME, displayName);
        if (folderLabel != null) ed.putString(KEY_LAST_FOLDER, folderLabel);
        ed.apply();
    }

    private String queryDisplayName(Uri uri) {
        if (uri == null) return "";
        try (Cursor c = appContext.getContentResolver().query(
                uri, new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String n = c.getString(idx);
                    if (n != null && !n.trim().isEmpty()) return n.trim();
                }
            }
        } catch (Throwable ignored) {
        }
        String last = uri.getLastPathSegment();
        if (last == null) return "Antigravity-ZR-Backup.zip";
        int slash = last.lastIndexOf('/');
        return slash >= 0 ? last.substring(slash + 1) : last;
    }

    private String deriveFolderLabel(Uri uri) {
        if (uri == null) return "Download";
        try {
            String decoded = URLDecoder.decode(uri.toString(), "UTF-8");
            int idx = decoded.indexOf("primary:");
            if (idx >= 0) {
                String rel = decoded.substring(idx + "primary:".length());
                int slash = rel.lastIndexOf('/');
                if (slash > 0) return rel.substring(0, slash);
                return "Internal Storage";
            }
            String auth = uri.getAuthority();
            if (auth != null) {
                if (auth.contains("downloads")) return "Download";
                if (auth.contains("docs.storage") || auth.contains("drive")) return "Google Drive";
                if (auth.contains("externalstorage")) return "Storage";
            }
        } catch (Throwable ignored) {
        }
        return "Selected folder";
    }

    public String getStateJson() {
        boolean[] opts = getSavedOptions();
        SharedPreferences sp = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String savedName = sp.getString(KEY_LAST_NAME, "");
        String savedFolder = sp.getString(KEY_LAST_FOLDER, "");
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
                o.put("lastName", savedName != null ? savedName : "");
                o.put("lastFolder", savedFolder != null ? savedFolder : "");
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

    public void exportBackupToUriAsync(final Uri destUri, final boolean conv, final boolean skills, final boolean proj, final StateListener listener) {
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
                exportBackupToUriSync(destUri, conv, skills, proj, listener);
                String name = queryDisplayName(destUri);
                String folder = deriveFolderLabel(destUri);
                persistLastBackup(destUri, name, folder);
                synchronized (STATE_LOCK) {
                    sBusy = false;
                    sPhase = "done";
                    sProgressPercent = 100;
                    sStatusText = "Saved " + name + " (" + folder + ")";
                    sLastPath = name;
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

    private void exportBackupToUriSync(Uri destUri, boolean conv, boolean skills, boolean proj, StateListener listener) throws IOException {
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
        OutputStream rawOut = appContext.getContentResolver().openOutputStream(destUri, "w");
        if (rawOut == null) {
            throw new IOException("Cannot write to the selected location.");
        }
        long writtenBytes = 0L;
        int lastPct = -1;
        byte[] buf = new byte[65536];
        try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(rawOut, 65536))) {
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
        }
    }

    public boolean restoreFromUriAsync(final Uri uri, final Runnable beforeRestore, final RestoreCallback cb) {
        synchronized (STATE_LOCK) {
            if (sBusy) return false;
            sBusy = true;
            sPhase = "restoring";
            sProgressPercent = 0;
            sStatusText = "Restoring backup...";
            sError = "";
        }
        EXECUTOR.execute(() -> {
            int count = 0;
            String err = null;
            try {
                if (beforeRestore != null) beforeRestore.run();
                count = restoreFromUri(uri);
            } catch (Throwable t) {
                err = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            } finally {
                synchronized (STATE_LOCK) {
                    sBusy = false;
                    sPhase = err == null ? "done" : "error";
                    sProgressPercent = err == null ? 100 : 0;
                    sStatusText = err == null ? ("Restored " + count + " files") : "";
                    sError = err != null ? err : "";
                }
            }
            if (cb != null) cb.onComplete(count, err);
        });
        return true;
    }

    public int restoreFromUri(Uri uri) throws IOException {
        boolean[] opts = getSavedOptions();
        return restoreFromUri(uri, opts[0], opts[1], opts[2]);
    }

    public int restoreFromUri(Uri uri, boolean conv, boolean skills, boolean proj) throws IOException {
        File gemini = paths.geminiDir();
        if (!gemini.exists()) gemini.mkdirs();
        try { Os.chmod(gemini.getAbsolutePath(), 0700); } catch (Throwable ignored) {}
        File parentRoot = gemini.getParentFile();
        File stageRoot = new File(parentRoot != null ? parentRoot : paths.filesDir(),
                ".gemini.restore-stage-" + System.nanoTime());
        stageRoot.mkdirs();
        try { Os.chmod(stageRoot.getAbsolutePath(), 0700); } catch (Throwable ignored) {}
        String stageCanon = stageRoot.getCanonicalPath() + File.separator;
        String liveCanon = gemini.getCanonicalPath() + File.separator;
        Set<String> stagedRelFiles = new LinkedHashSet<>();
        int entries = 0;
        long totalBytes = 0L;
        try {
            try (InputStream raw = appContext.getContentResolver().openInputStream(uri)) {
                if (raw == null) throw new IOException("Cannot open selected backup file");
                try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(raw, 65536))) {
                    ZipEntry e;
                    byte[] buf = new byte[65536];
                    while ((e = zis.getNextEntry()) != null) {
                        if (++entries > MAX_RESTORE_ENTRIES) {
                            throw new IOException("Backup archive exceeds maximum entry limit");
                        }
                        String name = e.getName().replace('\\', '/').replaceFirst("^/+", "");
                        if (name.isEmpty() || name.indexOf('\0') >= 0) continue;
                        String[] segs = name.split("/");
                        boolean badSeg = false;
                        for (String seg : segs) {
                            if ("..".equals(seg) || ".".equals(seg)) {
                                badSeg = true;
                                break;
                            }
                        }
                        if (badSeg) continue;
                        int cat = classifyRelativePath(name);
                        if (cat == CAT_EXCLUDE) continue;
                        if ((cat == CAT_CONV && !conv)
                                || (cat == CAT_SKILLS && !skills)
                                || (cat == CAT_PROJ && !proj)) {
                            continue;
                        }
                        File staged = new File(stageRoot, name);
                        if (!staged.getCanonicalPath().startsWith(stageCanon)) continue;
                        if (hasSymlinkComponent(stageRoot, staged)) continue;
                        if (e.isDirectory()) {
                            if (staged.isFile()) {
                                throw new IOException("Archive directory collides with file: " + name);
                            }
                            staged.mkdirs();
                            try { Os.chmod(staged.getAbsolutePath(), 0700); } catch (Throwable ignored) {}
                        } else {
                            if (staged.isDirectory()) {
                                throw new IOException("Archive file collides with directory: " + name);
                            }
                            File parent = staged.getParentFile();
                            if (parent != null) {
                                parent.mkdirs();
                                try { Os.chmod(parent.getAbsolutePath(), 0700); } catch (Throwable ignored) {}
                            }
                            if (hasSymlinkComponent(stageRoot, parent != null ? parent : stageRoot)) continue;
                            FileDescriptor fd = Os.open(
                                    staged.getAbsolutePath(),
                                    OsConstants.O_WRONLY | OsConstants.O_CREAT | OsConstants.O_TRUNC | OsConstants.O_NOFOLLOW,
                                    0600);
                            try {
                                try (BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(fd), 65536)) {
                                    int n;
                                    while ((n = zis.read(buf)) != -1) {
                                        totalBytes += n;
                                        if (totalBytes > MAX_RESTORE_BYTES) {
                                            throw new IOException("Backup archive exceeds maximum uncompressed size");
                                        }
                                        bos.write(buf, 0, n);
                                    }
                                    bos.flush();
                                }
                            } finally {
                                try { Os.close(fd); } catch (Throwable ignored) {}
                            }
                            stagedRelFiles.add(name);
                        }
                    }
                }
            }
            if (stagedRelFiles.isEmpty()) {
                throw new IOException("Selected file is not a valid backup or has no matching entries.");
            }
            // Apply staged files with backup/rollback so partial failures never corrupt live .gemini/
            List<File[]> moved = new ArrayList<>();
            List<File> backups = new ArrayList<>();
            int restored = 0;
            try {
                for (String rel : stagedRelFiles) {
                    File src = new File(stageRoot, rel);
                    File dst = new File(gemini, rel);
                    if (!dst.getCanonicalPath().startsWith(liveCanon)) continue;
                    if (hasSymlinkComponent(gemini, dst) || isSymlink(dst)) continue;
                    File parent = dst.getParentFile();
                    if (parent != null) {
                        if (parent.isFile()) {
                            throw new IOException("Live file blocks directory: " + rel);
                        }
                        parent.mkdirs();
                        try { Os.chmod(parent.getAbsolutePath(), 0700); } catch (Throwable ignored) {}
                    }
                    if (dst.isDirectory()) {
                        throw new IOException("Live directory blocks file: " + rel);
                    }
                    File bak = null;
                    if (dst.exists()) {
                        bak = new File(parent != null ? parent : gemini, "." + dst.getName() + ".zr-rbk." + System.nanoTime());
                        if (!dst.renameTo(bak)) {
                            throw new IOException("Failed to back up existing file: " + rel);
                        }
                        backups.add(bak);
                    }
                    if (!src.renameTo(dst)) {
                        try {
                            FileDescriptor fd = Os.open(dst.getAbsolutePath(),
                                    OsConstants.O_WRONLY | OsConstants.O_CREAT | OsConstants.O_TRUNC | OsConstants.O_NOFOLLOW, 0600);
                            try {
                                try (BufferedInputStream bis = new BufferedInputStream(new FileInputStream(src), 65536);
                                     BufferedOutputStream bos = new BufferedOutputStream(new FileOutputStream(fd), 65536)) {
                                    byte[] buf = new byte[65536];
                                    int n;
                                    while ((n = bis.read(buf)) != -1) bos.write(buf, 0, n);
                                    bos.flush();
                                }
                            } finally {
                                try { Os.close(fd); } catch (Throwable ignored) {}
                            }
                        } catch (Exception copyErr) {
                            if (bak != null && bak.exists()) bak.renameTo(dst);
                            throw copyErr;
                        }
                    }
                    moved.add(new File[]{dst, bak});
                    int mode = shouldBeExecutable(rel) ? 0700 : 0600;
                    try {
                        Os.chmod(dst.getAbsolutePath(), mode);
                    } catch (Throwable ignored) {
                        if (mode == 0700) dst.setExecutable(true, true);
                    }
                    restored++;
                }
            } catch (Exception applyErr) {
                for (int i = moved.size() - 1; i >= 0; i--) {
                    File dst = moved.get(i)[0];
                    File bak = moved.get(i)[1];
                    try { if (dst.exists()) dst.delete(); } catch (Throwable ignored) {}
                    try { if (bak != null && bak.exists()) bak.renameTo(dst); } catch (Throwable ignored) {}
                }
                throw applyErr instanceof IOException ? (IOException) applyErr : new IOException(applyErr.getMessage(), applyErr);
            }
            for (File b : backups) {
                try { if (b != null && b.exists()) b.delete(); } catch (Throwable ignored) {}
            }
            sStatsComputedAtMs = 0L;
            return restored;
        } catch (android.system.ErrnoException ee) {
            throw new IOException("Restore failed: " + ee.getMessage(), ee);
        } finally {
            com.agy.zr.runtime.RuntimeInstaller.deleteRecursive(stageRoot);
        }
    }

    private static boolean shouldBeExecutable(String relPath) {
        String lower = relPath.toLowerCase(Locale.US);
        return lower.startsWith("config/plugins/")
                && (lower.contains("/bin/") || lower.endsWith(".sh"));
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

    private static boolean hasSymlinkComponent(File root, File target) {
        if (root == null || target == null) return false;
        File cur = target;
        while (cur != null && !cur.equals(root)) {
            if (isSymlink(cur)) return true;
            cur = cur.getParentFile();
        }
        return false;
    }

    private static boolean isSymlink(File f) {
        try {
            StructStat st = Os.lstat(f.getAbsolutePath());
            return st != null && OsConstants.S_ISLNK(st.st_mode);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void collectRecursive(File dir, String prefix, List<FileItem> out) {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File f : kids) {
            if (isSymlink(f)) continue;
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
                || wrapped.contains("/plugin_data/")
                || wrapped.contains("/plugin_bin/")
                || wrapped.contains("/builtin/")
                || wrapped.contains("/media_cas/")
                || wrapped.contains("/mcp/")
                || wrapped.contains("/accounts/")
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
                || base.contains("secret")
                || base.contains("credential")
                || base.contains("cookie")
                || base.contains("apikey")
                || base.contains("api_key")
                || base.equals("auth.json")
                || base.equals("session.json")
                || base.equals("antigravity_state.pbtxt")
                || lower.equals("config/mcp_config.json")
                || base.equals(".env")
                || base.startsWith(".env.")
                || base.equals("hosts.yml")
                || base.equals(".netrc")
                || base.equals("_netrc")
                || base.equals(".npmrc")
                || base.equals(".pypirc")
                || base.equals("keychain.db")
                || base.endsWith(".jks")
                || base.endsWith(".keystore")
                || base.endsWith(".p12")
                || base.endsWith(".pfx")
                || base.endsWith(".p8")
                || base.endsWith(".pem")
                || base.endsWith(".key")
                || base.endsWith(".ovpn")
                || base.endsWith(".kdbx")
                || base.endsWith(".pass")
                || base.equals("known_hosts")
                || base.equals("id_rsa")
                || base.equals("id_ed25519")
                || base.equals("id_ed25519_sk")
                || base.equals("id_ecdsa")
                || base.equals("id_ecdsa_sk")
                || base.equals("id_dsa")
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
                || lower.equals("config/settings.json")
                || lower.startsWith("antigravity-app/global_workflows")
                || lower.startsWith("antigravity-app/code_tracker")
                || lower.startsWith("antigravity-app/user_settings")
                || lower.equals("antigravity-app/installation_id")) {
            return CAT_PROJ;
        }
        return CAT_EXCLUDE;
    }
}
