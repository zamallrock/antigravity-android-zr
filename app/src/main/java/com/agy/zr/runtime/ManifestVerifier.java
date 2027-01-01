package com.agy.zr.runtime;

import android.system.Os;
import android.system.OsConstants;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Iterator;

/** Fail-closed SHA-256 verifier for extracted assets/runtime/manifest.json entries. */
public final class ManifestVerifier {

    private ManifestVerifier() {
    }

    private static boolean isSymlink(File f) {
        try {
            return f != null && OsConstants.S_ISLNK(Os.lstat(f.getAbsolutePath()).st_mode);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void verifyRuntime(File runtimeDir, String manifestJson) throws IOException {
        try {
            String rootCanon = runtimeDir.getCanonicalPath() + File.separator;
            JSONObject root = new JSONObject(manifestJson);
            JSONObject files = root.getJSONObject("files");
            Iterator<String> keys = files.keys();
            int count = 0;
            while (keys.hasNext()) {
                String rel = keys.next();
                if (rel.contains("..") || rel.startsWith("/") || rel.indexOf('\0') >= 0) {
                    throw new IOException("Unsafe manifest path: " + rel);
                }
                String expected = files.getString(rel).trim().toLowerCase(java.util.Locale.US);
                File target = new File(runtimeDir, rel);
                if (isSymlink(target) || !target.isFile() || !target.getCanonicalPath().startsWith(rootCanon)) {
                    throw new IOException("Missing or unsafe runtime file: " + rel);
                }
                String actual = sha256File(target);
                if (!expected.equals(actual)) {
                    throw new IOException("Checksum mismatch for " + rel);
                }
                count++;
            }
            if (count == 0) {
                throw new IOException("Empty runtime manifest");
            }
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Invalid runtime manifest: " + e.getMessage(), e);
        }
    }

    public static String sha256File(File f) throws IOException {
        try (InputStream in = new BufferedInputStream(new FileInputStream(f), 65536)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) {
                md.update(buf, 0, n);
            }
            byte[] dig = md.digest();
            StringBuilder sb = new StringBuilder(64);
            for (byte b : dig) {
                sb.append(String.format("%02x", b & 0xff));
            }
            return sb.toString();
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("SHA-256 unavailable", e);
        }
    }

    public static String readAssetString(InputStream in) throws IOException {
        byte[] buf = new byte[8192];
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        int n;
        while ((n = in.read(buf)) != -1) {
            bos.write(buf, 0, n);
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }
}
