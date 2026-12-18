package com.agy.zr.backup;

import android.content.Context;
import android.net.Uri;
import android.os.Environment;

import com.agy.zr.runtime.RuntimePaths;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Exports and restores files/.gemini user data (chats, auth, config, plugins) as ZIP archives. */
public final class BackupManager {

    private final Context appContext;
    private final RuntimePaths paths;

    public BackupManager(Context context) {
        this.appContext = context.getApplicationContext();
        this.paths = new RuntimePaths(this.appContext);
    }

    public File exportBackupToDownloads() throws IOException {
        File downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        if (downloads == null || (!downloads.exists() && !downloads.mkdirs())) {
            downloads = appContext.getExternalFilesDir(null);
        }
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        File outFile = new File(downloads, "Antigravity-ZR-Backup-" + stamp + ".zip");
        File gemini = paths.geminiDir();
        if (!gemini.isDirectory()) {
            throw new IOException("No user data found in .gemini");
        }
        try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(outFile), 65536))) {
            addDirRecursive(zos, gemini, "");
        }
        return outFile;
    }

    public int restoreFromUri(Uri uri) throws IOException {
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
                    String name = e.getName().replaceFirst("^/+", "");
                    if (name.isEmpty() || name.contains("..")) continue;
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
        return restored;
    }

    private static void addDirRecursive(ZipOutputStream zos, File dir, String prefix) throws IOException {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        byte[] buf = new byte[65536];
        for (File f : kids) {
            String rel = prefix.isEmpty() ? f.getName() : prefix + "/" + f.getName();
            if (f.isDirectory()) {
                addDirRecursive(zos, f, rel);
            } else if (f.isFile()) {
                zos.putNextEntry(new ZipEntry(rel));
                try (BufferedInputStream bis = new BufferedInputStream(new FileInputStream(f), 65536)) {
                    int n;
                    while ((n = bis.read(buf)) != -1) zos.write(buf, 0, n);
                }
                zos.closeEntry();
            }
        }
    }
}
