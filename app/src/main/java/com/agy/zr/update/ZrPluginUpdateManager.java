package com.agy.zr.update;

import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure detection, provenance sync, persistence, and guarded silent auto-update
 * engine for Antigravity ZR marketplace plugins.
 */
public final class ZrPluginUpdateManager {

    private static final String TAG = "ZrPluginUpdateManager";
    public static final String MARKETPLACE_ID = "antigravity-android-zr";
    public static final String CUSTOMIZATION_PREFIX = MARKETPLACE_ID + "/plugin/";
    public static final String AUTO_UPDATE_ID_PREFIX = "zr-auto:";
    public static final String AUTO_UPDATES_STATE_FILE = ".zr_plugin_auto_updates.json";

    public static final long AUTO_UPDATE_COOLDOWN_MS = 30L * 60L * 1000L;
    public static final long RECENT_TTL_MS = 14L * 24L * 3600L * 1000L;
    public static final int MAX_RECENT_RECORDS = 20;

    private static final int MAX_JSON_FILE_BYTES = 2 * 1024 * 1024;
    private static final Pattern ZR_SUFFIX_PATTERN = Pattern.compile("(?i)^(?:android-)?zr(\\d*)$");
    private static final Pattern SHA256_HEX_PATTERN = Pattern.compile("^[0-9a-f]{64}$");
    private static final Pattern PLUGIN_NAME_PATTERN = Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}$");

    private static final String[] KNOWN_ZR_PLUGINS = {
            "github", "zr-remotion", "craft-anything",
            "zr-office", "zr-theme", "zr-prime", "zragy"
    };

    private static final Set<String> KNOWN_ZR_PLUGIN_SET;
    static {
        Set<String> s = new HashSet<String>();
        for (String name : KNOWN_ZR_PLUGINS) {
            s.add(name);
        }
        KNOWN_ZR_PLUGIN_SET = Collections.unmodifiableSet(s);
    }

    private static final AtomicBoolean AUTO_UPDATE_IN_FLIGHT = new AtomicBoolean(false);
    private static volatile long lastAutoUpdateAttemptMs = 0L;
    private static final ConcurrentHashMap<String, Long> FAILED_ATTEMPT_TIMESTAMPS =
            new ConcurrentHashMap<String, Long>();
    private static final long FAILED_ATTEMPT_TTL_MS = 2L * 60L * 60L * 1000L;
    public static final Object FILE_LOCK = new Object();

    private ZrPluginUpdateManager() {
    }

    public static String[] knownZrPlugins() {
        return KNOWN_ZR_PLUGINS.clone();
    }

    public static boolean isKnownZrPlugin(String pluginName) {
        return pluginName != null && KNOWN_ZR_PLUGIN_SET.contains(pluginName);
    }

    public static boolean isValidPluginName(String pluginName) {
        return pluginName != null
                && !pluginName.contains("..")
                && PLUGIN_NAME_PATTERN.matcher(pluginName).matches();
    }

    public static String normalizeSha256(String raw) {
        if (raw == null) return "";
        String norm = raw.trim().toLowerCase(Locale.US);
        if (norm.startsWith("sha256:")) {
            norm = norm.substring(7).trim();
        }
        return norm;
    }

    public static boolean isValidSha256Hex(String raw) {
        String norm = normalizeSha256(raw);
        return !norm.isEmpty() && SHA256_HEX_PATTERN.matcher(norm).matches();
    }

    public static String stripVersionPrefix(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.length() >= 2 && (s.charAt(0) == 'v' || s.charAt(0) == 'V')) {
            char c1 = s.charAt(1);
            if (Character.isDigit(c1)) {
                return s.substring(1).trim();
            }
        }
        return s;
    }

    /**
     * Compare two plugin version strings supporting semver cores and ZR suffixes
     * (-zr, -zrN, -android-zr, -android-zrN).
     */
    public static int compareVersions(String a, String b) {
        String va = stripVersionPrefix(a);
        String vb = stripVersionPrefix(b);
        if (va.equalsIgnoreCase(vb)) return 0;
        if (va.isEmpty()) return -1;
        if (vb.isEmpty()) return 1;

        int dashA = va.indexOf('-');
        int dashB = vb.indexOf('-');
        String coreA = dashA >= 0 ? va.substring(0, dashA) : va;
        String coreB = dashB >= 0 ? vb.substring(0, dashB) : vb;
        String sufA = dashA >= 0 ? va.substring(dashA + 1).trim() : "";
        String sufB = dashB >= 0 ? vb.substring(dashB + 1).trim() : "";

        int[] numsA = parseCoreSegments(coreA);
        int[] numsB = parseCoreSegments(coreB);
        int maxLen = Math.max(numsA.length, numsB.length);
        for (int i = 0; i < maxLen; i++) {
            int na = i < numsA.length ? numsA[i] : 0;
            int nb = i < numsB.length ? numsB[i] : 0;
            if (na != nb) {
                return na < nb ? -1 : 1;
            }
        }

        if (sufA.equalsIgnoreCase(sufB)) return 0;

        Integer zrRevA = parseZrRevision(sufA);
        Integer zrRevB = parseZrRevision(sufB);
        if (zrRevA != null && zrRevB != null) {
            return Integer.compare(zrRevA.intValue(), zrRevB.intValue());
        }
        if (zrRevA != null && sufB.isEmpty()) {
            return zrRevA.intValue() > 0 ? 1 : 0;
        }
        if (zrRevB != null && sufA.isEmpty()) {
            return zrRevB.intValue() > 0 ? -1 : 0;
        }

        if (sufA.isEmpty()) return 1;
        if (sufB.isEmpty()) return -1;

        String[] partsA = sufA.split("[.-]");
        String[] partsB = sufB.split("[.-]");
        int maxP = Math.max(partsA.length, partsB.length);
        for (int i = 0; i < maxP; i++) {
            if (i >= partsA.length) return -1;
            if (i >= partsB.length) return 1;
            String pa = partsA[i];
            String pb = partsB[i];
            Integer ia = tryParseNonNegativeInt(pa);
            Integer ib = tryParseNonNegativeInt(pb);
            if (ia != null && ib != null) {
                int cmp = Integer.compare(ia.intValue(), ib.intValue());
                if (cmp != 0) return cmp;
            } else {
                int cmp = pa.toLowerCase(Locale.US).compareTo(pb.toLowerCase(Locale.US));
                if (cmp != 0) return cmp;
            }
        }
        return 0;
    }

    public static boolean isNewerVersion(String candidate, String installed) {
        String c = stripVersionPrefix(candidate);
        String i = stripVersionPrefix(installed);
        if (c.isEmpty() || i.isEmpty()) return false;
        return compareVersions(c, i) > 0;
    }

    private static int[] parseCoreSegments(String core) {
        if (core == null || core.isEmpty()) return new int[] { 0 };
        String[] rawParts = core.split("\\.");
        int[] out = new int[rawParts.length];
        for (int i = 0; i < rawParts.length; i++) {
            String p = rawParts[i].trim();
            int val = 0;
            for (int j = 0; j < p.length(); j++) {
                char ch = p.charAt(j);
                if (ch >= '0' && ch <= '9') {
                    if (val > 100_000_000) break;
                    val = val * 10 + (ch - '0');
                } else {
                    break;
                }
            }
            out[i] = val;
        }
        return out;
    }

    private static Integer parseZrRevision(String suffix) {
        if (suffix == null || suffix.isEmpty()) return null;
        Matcher m = ZR_SUFFIX_PATTERN.matcher(suffix);
        if (!m.matches()) return null;
        String digits = m.group(1);
        if (digits == null || digits.isEmpty()) return Integer.valueOf(0);
        try {
            return Integer.valueOf(Integer.parseInt(digits));
        } catch (NumberFormatException ignored) {
            return Integer.valueOf(Integer.MAX_VALUE);
        }
    }

    private static Integer tryParseNonNegativeInt(String s) {
        if (s == null || s.isEmpty()) return null;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch < '0' || ch > '9') return null;
        }
        try {
            return Integer.valueOf(Integer.parseInt(s));
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public static final class PendingPluginUpdate {
        public final String pluginName;
        public final String customizationId;
        public final String marketplace;
        public final String displayName;
        public final String logo;
        public final String installedVersion;
        public final String catalogVersion;
        public final String archiveUrl;
        public final String archiveSha256;
        public final JSONObject customizationJson;

        public PendingPluginUpdate(
                String pluginName,
                String customizationId,
                String marketplace,
                String displayName,
                String logo,
                String installedVersion,
                String catalogVersion,
                String archiveUrl,
                String archiveSha256,
                JSONObject customizationJson) {
            this.pluginName = pluginName;
            this.customizationId = customizationId;
            this.marketplace = marketplace;
            this.displayName = displayName;
            this.logo = logo;
            this.installedVersion = installedVersion;
            this.catalogVersion = catalogVersion;
            this.archiveUrl = archiveUrl;
            this.archiveSha256 = archiveSha256;
            this.customizationJson = customizationJson;
        }
    }

    public static final class UpdateComputation {
        public final List<PendingPluginUpdate> candidates;
        public final JSONObject rpcPayload;

        public UpdateComputation(List<PendingPluginUpdate> candidates, JSONObject rpcPayload) {
            this.candidates = candidates;
            this.rpcPayload = rpcPayload;
        }
    }

    public static final class AutoUpdateResult {
        public final List<JSONObject> updatedRecords;
        public final int skippedMissingSha;
        public final int failedCount;
        public final boolean skippedCooldownOrBusy;

        public AutoUpdateResult(
                List<JSONObject> updatedRecords,
                int skippedMissingSha,
                int failedCount,
                boolean skippedCooldownOrBusy) {
            this.updatedRecords = updatedRecords;
            this.skippedMissingSha = skippedMissingSha;
            this.failedCount = failedCount;
            this.skippedCooldownOrBusy = skippedCooldownOrBusy;
        }

        public JSONObject toSummaryJson() {
            JSONObject out = new JSONObject();
            JSONArray arr = new JSONArray();
            for (JSONObject r : updatedRecords) {
                arr.put(r);
            }
            try {
                out.put("updated", arr);
                out.put("updatedCount", updatedRecords.size());
                out.put("skippedMissingSha", skippedMissingSha);
                out.put("failedCount", failedCount);
                out.put("skippedCooldownOrBusy", skippedCooldownOrBusy);
            } catch (Throwable ignored) {
            }
            return out;
        }
    }

    public interface PluginInstaller {
        boolean install(PendingPluginUpdate candidate);
    }

    /** Reset cooldown & failure cache (used by tests or explicit user refresh). */
    public static void resetRuntimeStateForTests() {
        AUTO_UPDATE_IN_FLIGHT.set(false);
        lastAutoUpdateAttemptMs = 0L;
        FAILED_ATTEMPT_TIMESTAMPS.clear();
    }

    public static void clearFailedAttemptCache() {
        FAILED_ATTEMPT_TIMESTAMPS.clear();
    }

    /**
     * Synchronize installedFrom metadata in config.json for installed ZR plugins
     * without overwriting user's enabled/disabled preference or touching non-ZR plugins.
     */
    public static boolean syncInstalledPluginsMetadata(File geminiDir) {
        if (geminiDir == null) return false;
        synchronized (FILE_LOCK) {
            try {
                File configDir = new File(geminiDir, "config");
                File pluginsDir = new File(configDir, "plugins");
                if (!pluginsDir.isDirectory() || isSymlink(pluginsDir)) return false;

                File configFile = new File(configDir, "config.json");
                if (isSymlink(configFile)) {
                    Log.w(TAG, "syncInstalledPluginsMetadata refused symlink config.json");
                    return false;
                }

                JSONObject root = readJsonObjectOrEmpty(configFile);
                JSONObject pluginsObj = root.optJSONObject("plugins");
                if (pluginsObj == null) {
                    pluginsObj = new JSONObject();
                }

                File[] children = pluginsDir.listFiles();
                if (children == null || children.length == 0) return false;

                boolean changed = false;
                for (File pDir : children) {
                    String name = pDir.getName();
                    if (name == null || name.isEmpty() || name.startsWith(".")) continue;
                    if (!isValidPluginName(name)) continue;
                    if (isSymlink(pDir) || !pDir.isDirectory()) continue;

                    File pj = new File(pDir, "plugin.json");
                    if (isSymlink(pj) || !pj.isFile()) continue;

                    String diskVer = readPluginManifestVersion(pj);
                    if (diskVer.isEmpty()) continue;

                    JSONObject entry = pluginsObj.optJSONObject(name);
                    JSONObject from = entry != null ? entry.optJSONObject("installedFrom") : null;
                    String existingId = from != null ? from.optString("id", "") : "";
                    String existingMp = from != null ? from.optString("marketplace", "") : "";
                    String existingVer = from != null ? from.optString("version", "") : "";

                    boolean isZrEntry = isKnownZrPlugin(name)
                            || MARKETPLACE_ID.equals(existingMp)
                            || existingId.startsWith(MARKETPLACE_ID + "/");
                    if (!isZrEntry) continue;

                    boolean entryNeedsUpdate = false;
                    if (entry == null) {
                        entry = new JSONObject();
                        entryNeedsUpdate = true;
                    }
                    if (!entry.has("enabled")) {
                        entry.put("enabled", true);
                        entryNeedsUpdate = true;
                    }
                    String targetId = existingId.startsWith(MARKETPLACE_ID + "/")
                            ? existingId
                            : (CUSTOMIZATION_PREFIX + name);
                    if (from == null) {
                        from = new JSONObject();
                        entryNeedsUpdate = true;
                    }
                    if (!targetId.equals(existingId)) {
                        from.put("id", targetId);
                        entryNeedsUpdate = true;
                    }
                    if (!MARKETPLACE_ID.equals(existingMp)) {
                        from.put("marketplace", MARKETPLACE_ID);
                        entryNeedsUpdate = true;
                    }
                    if (!diskVer.equals(existingVer)) {
                        from.put("version", diskVer);
                        entryNeedsUpdate = true;
                    }

                    if (entryNeedsUpdate) {
                        entry.put("installedFrom", from);
                        pluginsObj.put(name, entry);
                        changed = true;
                    }
                }

                if (!changed) return false;
                root.put("plugins", pluginsObj);
                ensureDir0700(configDir);
                writeAtomic0600(configFile, root.toString(2) + "\n");
                return true;
            } catch (Throwable t) {
                Log.w(TAG, "syncInstalledPluginsMetadata failed: " + t.getMessage());
                return false;
            }
        }
    }

    public static UpdateComputation computePendingUpdates(File geminiDir, String catalogJson) {
        return computePendingUpdates(geminiDir, catalogJson, System.currentTimeMillis());
    }

    public static UpdateComputation computePendingUpdates(File geminiDir, String catalogJson, long nowMs) {
        List<PendingPluginUpdate> candidates = new ArrayList<PendingPluginUpdate>();
        JSONArray updatesArr = new JSONArray();
        Set<String> pendingPluginIds = new HashSet<String>();

        if (geminiDir != null && catalogJson != null && catalogJson.trim().startsWith("{")) {
            try {
                File configDir = new File(geminiDir, "config");
                File pluginsDir = new File(configDir, "plugins");
                File configFile = new File(configDir, "config.json");
                JSONObject cfgPlugins = null;
                if (!isSymlink(configFile) && configFile.isFile()) {
                    cfgPlugins = readJsonObjectOrEmpty(configFile).optJSONObject("plugins");
                }

                JSONObject cat = new JSONObject(catalogJson);
                JSONObject search = cat.optJSONObject("search");
                JSONArray customizations = search != null ? search.optJSONArray("customizations") : null;
                if (customizations != null && pluginsDir.isDirectory() && !isSymlink(pluginsDir)) {
                    for (int i = 0; i < customizations.length(); i++) {
                        JSONObject item = customizations.optJSONObject(i);
                        if (item == null) continue;
                        String id = item.optString("id", "").trim();
                        if (!id.startsWith(CUSTOMIZATION_PREFIX)) continue;
                        String pluginName = id.substring(CUSTOMIZATION_PREFIX.length()).trim();
                        if (!isValidPluginName(pluginName)) continue;

                        String marketplace = item.optString("marketplace", MARKETPLACE_ID).trim();
                        if (marketplace.isEmpty()) marketplace = MARKETPLACE_ID;
                        if (!MARKETPLACE_ID.equals(marketplace)) continue;

                        File pDir = new File(pluginsDir, pluginName);
                        if (isSymlink(pDir) || !pDir.isDirectory()) continue;
                        File pj = new File(pDir, "plugin.json");
                        if (isSymlink(pj) || !pj.isFile()) continue;

                        String diskVer = readPluginManifestVersion(pj);
                        String cfgVer = "";
                        if (cfgPlugins != null) {
                            JSONObject pEntry = cfgPlugins.optJSONObject(pluginName);
                            JSONObject from = pEntry != null ? pEntry.optJSONObject("installedFrom") : null;
                            if (from != null) {
                                String fromId = from.optString("id", "");
                                String fromMp = from.optString("marketplace", "");
                                if (!isKnownZrPlugin(pluginName)
                                        && !MARKETPLACE_ID.equals(fromMp)
                                        && !fromId.startsWith(MARKETPLACE_ID + "/")) {
                                    continue;
                                }
                                cfgVer = from.optString("version", "").trim();
                            } else if (!isKnownZrPlugin(pluginName)) {
                                continue;
                            }
                        } else if (!isKnownZrPlugin(pluginName)) {
                            continue;
                        }

                        String installedVer = !diskVer.isEmpty() ? diskVer : cfgVer;
                        String catalogVer = item.optString("version", "").trim();
                        if (!isNewerVersion(catalogVer, installedVer)) continue;

                        JSONObject source = item.optJSONObject("source");
                        JSONObject archive = source != null ? source.optJSONObject("archive") : null;
                        String archiveUrl = archive != null ? archive.optString("url", "").trim() : "";
                        String archiveSha = archive != null ? normalizeSha256(archive.optString("sha256", "")) : "";
                        String displayName = item.optString("displayName", pluginName).trim();
                        if (displayName.isEmpty()) displayName = pluginName;
                        String logo = item.optString("logo", "").trim();

                        JSONObject custCopy = new JSONObject(item.toString());
                        PendingPluginUpdate cand = new PendingPluginUpdate(
                                pluginName, id, marketplace, displayName, logo,
                                installedVer, catalogVer, archiveUrl, archiveSha, custCopy);
                        candidates.add(cand);
                        pendingPluginIds.add(pluginName);

                        JSONObject rpcUpdate = new JSONObject();
                        rpcUpdate.put("pluginId", pluginName);
                        rpcUpdate.put("installedVersion", stripVersionPrefix(installedVer));
                        rpcUpdate.put("customization", custCopy);
                        updatesArr.put(rpcUpdate);
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "computePendingUpdates failed: " + t.getMessage());
            }
        }

        JSONArray recentArr = readRecentAutoUpdates(geminiDir, nowMs, pendingPluginIds);
        JSONObject payload = new JSONObject();
        try {
            payload.put("updates", updatesArr);
            payload.put("recentAutoUpdates", recentArr);
        } catch (Throwable ignored) {
        }
        return new UpdateComputation(candidates, payload);
    }

    public static JSONArray readRecentAutoUpdates(File geminiDir) {
        return readRecentAutoUpdates(geminiDir, System.currentTimeMillis(), Collections.<String>emptySet());
    }

    public static JSONArray readRecentAutoUpdates(File geminiDir, long nowMs, Set<String> excludePluginIds) {
        JSONArray out = new JSONArray();
        if (geminiDir == null) return out;
        synchronized (FILE_LOCK) {
            try {
                File stateFile = new File(new File(geminiDir, "config"), AUTO_UPDATES_STATE_FILE);
                if (isSymlink(stateFile) || !stateFile.isFile()) return out;
                JSONObject root = readJsonObjectOrEmpty(stateFile);
                JSONArray records = root.optJSONArray("records");
                if (records == null) return out;
                Set<String> seenIds = new HashSet<String>();
                for (int i = 0; i < records.length(); i++) {
                    JSONObject rec = records.optJSONObject(i);
                    if (rec == null) continue;
                    String id = rec.optString("id", "").trim();
                    String pluginId = rec.optString("pluginId", "").trim();
                    if (id.isEmpty() || pluginId.isEmpty() || seenIds.contains(id)) continue;
                    if (excludePluginIds != null && excludePluginIds.contains(pluginId)) continue;
                    long ts = rec.optLong("updatedAtUnixMs", 0L);
                    if (ts > 0L && nowMs - ts > RECENT_TTL_MS) continue;
                    seenIds.add(id);
                    out.put(rec);
                }
            } catch (Throwable t) {
                Log.w(TAG, "readRecentAutoUpdates failed: " + t.getMessage());
            }
        }
        return out;
    }

    public static JSONObject recordAutoUpdate(File geminiDir, PendingPluginUpdate cand, long nowMs) {
        JSONObject rec = new JSONObject();
        try {
            String recId = AUTO_UPDATE_ID_PREFIX + cand.pluginName + ":" + cand.catalogVersion;
            rec.put("id", recId);
            rec.put("pluginId", cand.pluginName);
            rec.put("customizationId", cand.customizationId);
            rec.put("marketplace", cand.marketplace);
            rec.put("displayName", cand.displayName);
            rec.put("logo", cand.logo);
            rec.put("previousVersion", stripVersionPrefix(cand.installedVersion));
            rec.put("newVersion", stripVersionPrefix(cand.catalogVersion));
            rec.put("kind", 1);
            rec.put("bundleNames", new JSONArray());
            rec.put("updatedAtUnixMs", nowMs);
            rec.put("needsSetup", false);
        } catch (Throwable ignored) {
            return rec;
        }
        if (geminiDir == null) return rec;
        synchronized (FILE_LOCK) {
            try {
                File configDir = new File(geminiDir, "config");
                ensureDir0700(configDir);
                File stateFile = new File(configDir, AUTO_UPDATES_STATE_FILE);
                if (isSymlink(stateFile)) {
                    Log.w(TAG, "recordAutoUpdate refused symlink state file");
                    return rec;
                }
                JSONArray next = new JSONArray();
                next.put(rec);
                if (stateFile.isFile()) {
                    JSONArray existing = readJsonObjectOrEmpty(stateFile).optJSONArray("records");
                    if (existing != null) {
                        for (int i = 0; i < existing.length() && next.length() < MAX_RECENT_RECORDS; i++) {
                            JSONObject old = existing.optJSONObject(i);
                            if (old == null) continue;
                            if (cand.pluginName.equals(old.optString("pluginId", ""))) continue;
                            long ts = old.optLong("updatedAtUnixMs", 0L);
                            if (ts > 0L && nowMs - ts > RECENT_TTL_MS) continue;
                            next.put(old);
                        }
                    }
                }
                JSONObject root = new JSONObject();
                root.put("schema", 1);
                root.put("records", next);
                writeAtomic0600(stateFile, root.toString(2) + "\n");
            } catch (Throwable t) {
                Log.w(TAG, "recordAutoUpdate failed: " + t.getMessage());
            }
        }
        return rec;
    }

    public static void removeRecentAutoUpdateForPlugin(File geminiDir, String pluginName) {
        if (geminiDir == null || pluginName == null || pluginName.isEmpty()) return;
        synchronized (FILE_LOCK) {
            try {
                File configDir = new File(geminiDir, "config");
                File stateFile = new File(configDir, AUTO_UPDATES_STATE_FILE);
                if (isSymlink(stateFile) || !stateFile.isFile()) return;
                JSONArray existing = readJsonObjectOrEmpty(stateFile).optJSONArray("records");
                if (existing == null) return;
                JSONArray next = new JSONArray();
                boolean changed = false;
                for (int i = 0; i < existing.length(); i++) {
                    JSONObject rec = existing.optJSONObject(i);
                    if (rec == null) continue;
                    if (pluginName.equals(rec.optString("pluginId", ""))) {
                        changed = true;
                        continue;
                    }
                    next.put(rec);
                }
                if (!changed) return;
                JSONObject root = new JSONObject();
                root.put("schema", 1);
                root.put("records", next);
                writeAtomic0600(stateFile, root.toString(2) + "\n");
            } catch (Throwable t) {
                Log.w(TAG, "removeRecentAutoUpdateForPlugin failed: " + t.getMessage());
            }
        }
    }

    public static boolean dismissAutoUpdates(File geminiDir, Set<String> ids) {
        if (geminiDir == null || ids == null || ids.isEmpty()) return false;
        synchronized (FILE_LOCK) {
            try {
                File configDir = new File(geminiDir, "config");
                File stateFile = new File(configDir, AUTO_UPDATES_STATE_FILE);
                if (isSymlink(stateFile) || !stateFile.isFile()) return false;
                JSONArray existing = readJsonObjectOrEmpty(stateFile).optJSONArray("records");
                if (existing == null) return false;
                JSONArray next = new JSONArray();
                boolean changed = false;
                for (int i = 0; i < existing.length(); i++) {
                    JSONObject rec = existing.optJSONObject(i);
                    if (rec == null) continue;
                    String id = rec.optString("id", "");
                    if (ids.contains(id)) {
                        changed = true;
                        continue;
                    }
                    next.put(rec);
                }
                if (!changed) return false;
                JSONObject root = new JSONObject();
                root.put("schema", 1);
                root.put("records", next);
                writeAtomic0600(stateFile, root.toString(2) + "\n");
                return true;
            } catch (Throwable t) {
                Log.w(TAG, "dismissAutoUpdates failed: " + t.getMessage());
                return false;
            }
        }
    }

    public static AutoUpdateResult runAutoUpdates(
            File geminiDir, String catalogJson, boolean force, long nowMs, PluginInstaller installer) {
        if (!AUTO_UPDATE_IN_FLIGHT.compareAndSet(false, true)) {
            return new AutoUpdateResult(Collections.<JSONObject>emptyList(), 0, 0, true);
        }
        try {
            if (!force && lastAutoUpdateAttemptMs > 0L
                    && (nowMs - lastAutoUpdateAttemptMs) < AUTO_UPDATE_COOLDOWN_MS) {
                return new AutoUpdateResult(Collections.<JSONObject>emptyList(), 0, 0, true);
            }
            lastAutoUpdateAttemptMs = nowMs;
            if (force) {
                FAILED_ATTEMPT_TIMESTAMPS.clear();
            }
            if (geminiDir == null || catalogJson == null || catalogJson.trim().isEmpty() || installer == null) {
                return new AutoUpdateResult(Collections.<JSONObject>emptyList(), 0, 0, false);
            }

            syncInstalledPluginsMetadata(geminiDir);
            UpdateComputation comp = computePendingUpdates(geminiDir, catalogJson, nowMs);
            List<JSONObject> updated = new ArrayList<JSONObject>();
            int skippedMissingSha = 0;
            int failed = 0;

            for (PendingPluginUpdate cand : comp.candidates) {
                String failKey = cand.pluginName + "@" + cand.catalogVersion;
                if (!force) {
                    Long failedAt = FAILED_ATTEMPT_TIMESTAMPS.get(failKey);
                    if (failedAt != null && (nowMs - failedAt.longValue()) < FAILED_ATTEMPT_TTL_MS) {
                        continue;
                    }
                    if (failedAt != null) {
                        FAILED_ATTEMPT_TIMESTAMPS.remove(failKey, failedAt);
                    }
                }
                if (!isValidSha256Hex(cand.archiveSha256)) {
                    skippedMissingSha++;
                    Log.w(TAG, "Skipping silent auto-update for " + cand.pluginName
                            + " (missing or invalid sha256 digest)");
                    continue;
                }
                if (cand.archiveUrl == null || cand.archiveUrl.isEmpty()) {
                    FAILED_ATTEMPT_TIMESTAMPS.put(failKey, Long.valueOf(nowMs));
                    failed++;
                    continue;
                }
                boolean ok = false;
                try {
                    ok = installer.install(cand);
                } catch (Throwable t) {
                    Log.w(TAG, "Auto-update install threw for " + cand.pluginName + ": " + t.getMessage());
                    ok = false;
                }
                if (ok) {
                    FAILED_ATTEMPT_TIMESTAMPS.remove(failKey);
                    updated.add(recordAutoUpdate(geminiDir, cand, nowMs));
                } else {
                    FAILED_ATTEMPT_TIMESTAMPS.put(failKey, Long.valueOf(nowMs));
                    failed++;
                }
            }

            return new AutoUpdateResult(updated, skippedMissingSha, failed, false);
        } catch (Throwable t) {
            Log.w(TAG, "runAutoUpdates failed: " + t.getMessage());
            return new AutoUpdateResult(Collections.<JSONObject>emptyList(), 0, 1, false);
        } finally {
            AUTO_UPDATE_IN_FLIGHT.set(false);
        }
    }

    public static Map<String, String> readInstalledVersionsMap(File geminiDir) {
        Map<String, String> out = new HashMap<String, String>();
        if (geminiDir == null) return out;
        File pluginsDir = new File(new File(geminiDir, "config"), "plugins");
        if (!pluginsDir.isDirectory() || isSymlink(pluginsDir)) return out;
        File[] children = pluginsDir.listFiles();
        if (children == null) return out;
        for (File pDir : children) {
            String name = pDir.getName();
            if (name == null || name.startsWith(".") || !isValidPluginName(name)) continue;
            if (isSymlink(pDir) || !pDir.isDirectory()) continue;
            File pj = new File(pDir, "plugin.json");
            if (isSymlink(pj) || !pj.isFile()) continue;
            String ver = readPluginManifestVersion(pj);
            if (!ver.isEmpty()) out.put(name, ver);
        }
        return out;
    }

    private static String readPluginManifestVersion(File pluginJsonFile) {
        try {
            JSONObject obj = readJsonObjectOrEmpty(pluginJsonFile);
            return obj.optString("version", "").trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static JSONObject readJsonObjectOrEmpty(File f) throws Exception {
        if (f == null || !f.isFile() || isSymlink(f)) return new JSONObject();
        long len = f.length();
        if (len <= 0L || len > MAX_JSON_FILE_BYTES) return new JSONObject();
        String raw = readFileUtf8(f).trim();
        if (!raw.startsWith("{")) return new JSONObject();
        return new JSONObject(raw);
    }

    private static String readFileUtf8(File f) throws Exception {
        try (BufferedInputStream in = new BufferedInputStream(new FileInputStream(f));
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > MAX_JSON_FILE_BYTES) {
                    throw new IllegalStateException("JSON file exceeds limit: " + f.getName());
                }
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static boolean isSymlink(File f) {
        try {
            return f != null && OsConstants.S_ISLNK(Os.lstat(f.getAbsolutePath()).st_mode);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void ensureDir0700(File dir) {
        if (!dir.exists()) {
            dir.mkdirs();
        }
        try {
            Os.chmod(dir.getAbsolutePath(), 0700);
        } catch (Throwable ignored) {
        }
    }

    private static void writeAtomic0600(File target, String content) throws Exception {
        File parent = target.getParentFile();
        if (parent == null) {
            throw new IllegalArgumentException("Missing parent directory for " + target);
        }
        ensureDir0700(parent);
        if (isSymlink(target)) {
            throw new SecurityException("Refusing to overwrite symlink: " + target);
        }
        byte[] outBytes = content.getBytes(StandardCharsets.UTF_8);
        File tmp = new File(parent, "." + target.getName() + ".tmp." + System.nanoTime());
        FileDescriptor fd = Os.open(
                tmp.getAbsolutePath(),
                OsConstants.O_WRONLY | OsConstants.O_CREAT | OsConstants.O_EXCL,
                0600);
        try {
            try (FileOutputStream fos = new FileOutputStream(fd)) {
                fos.write(outBytes);
                fos.getFD().sync();
            }
        } finally {
            try {
                Os.close(fd);
            } catch (Throwable ignored) {
            }
        }
        try {
            Os.chmod(tmp.getAbsolutePath(), 0600);
        } catch (Throwable ignored) {
        }
        if (isSymlink(target)) {
            tmp.delete();
            throw new SecurityException("Refusing to overwrite symlink: " + target);
        }
        if (!tmp.renameTo(target)) {
            tmp.delete();
            throw new IllegalStateException("Atomic rename failed for " + target);
        }
        try {
            Os.chmod(target.getAbsolutePath(), 0600);
        } catch (Throwable ignored) {
        }
    }
}
