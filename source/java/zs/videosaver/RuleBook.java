package zs.videosaver;

import android.content.Context;

/**
 * v6.5 — OTA rules engine (the "platform rules" layer).
 *
 * Every data-like knob of the extraction layer — tikwm mirrors, the X bearer
 * token, Instagram doc/app ids, UA strings, Piped/Invidious hosts, pacing —
 * lives in rules.json instead of compiled constants. The file ships bundled
 * in assets/ and a newer copy can land on GitHub at any time; the app pulls
 * it in the background and hot-swaps it. A platform that breaks upstream is
 * repaired with a few hundred bytes of rules — no APK update, no reinstall.
 *
 * Contract:
 *  - init() loads the bundled rules, then any cached live copy with a ≥
 *    version AND a sha256 matching the pinned trust marker wins. Never
 *    throws — a broken cache degrades to bundled.
 *  - str()/arr() address nodes like "platforms.instagram.doc_id" and fall
 *    back to the compiled default when the node is missing (forward
 *    compatibility: old apps ignore unknown fields, new fields are additive).
 *  - refresh() downloads, VALIDATES (parses, version strictly greater and
 *    within a sane jump cap, the platforms node present) and only then
 *    atomically swaps. Validation failure keeps the current rules and
 *    reports why.
 *  - v7.1.4 — SECOND TRUST MARKER (sha pinning): every accepted rules
 *    payload — bundled at first boot, OTA after validation — has its sha256
 *    pinned next to the cache. A cached rules_live.json is honored only if
 *    its bytes hash to the pinned value; a tampered/corrupt/hand-edited
 *    cache is discarded and the app degrades to the bundled copy until the
 *    next refresh. This closes the old hole where any cache file with a big
 *    enough "v" was trusted blind. A jump cap (v <= current+1000) also
 *    rejects absurd version jumps from a compromised publish channel.
 *    Fail-open: if hashing or the marker file is unavailable, behavior
 *    degrades to the pre-pin policy rather than throwing.
 */
public final class RuleBook {

    private static volatile org.json.JSONObject ROOT = null;
    private static volatile long version = 0;
    private static volatile String date = "";
    private static volatile long lastCheck = 0;
    private static volatile String lastResult = null;   // settings card status
    private static volatile String cacheFile = null;
    private static volatile String pinFile = null;      // second trust marker: sha256 of accepted rules bytes

    /** Sane upper bound for one OTA version jump (tripwire, not a security wall). */
    private static final long MAX_VERSION_JUMP = 1000;

    private RuleBook() {}

    private static final Object LOCK = new Object();

    /** Load bundled rules + any newer cached live copy. Call once at boot. */
    public static void init(Context c) {
        synchronized (LOCK) {
            cacheFile = new java.io.File(c.getFilesDir(), "rules_live.json").getAbsolutePath();
            pinFile = new java.io.File(c.getFilesDir(), "rules_pinned.sha").getAbsolutePath();
            try {
                if (ROOT == null) {
                    byte[] raw = slurp(c.getAssets().open("rules.json"));
                    ROOT = new org.json.JSONObject(new String(raw, "UTF-8"));
                    version = ROOT.optLong("v", 1);
                    date = ROOT.optString("date", "");
                    // The bundled copy is the trust root: pin it if no marker exists yet.
                    if (pinnedSha() == null) {
                        writePin(sha256Hex(raw), version);
                    }
                }
            } catch (Exception ignored) {}
            try {
                java.io.File f = new java.io.File(cacheFile);
                if (f.exists()) {
                    byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
                    String marker = pinnedSha();
                    // SECOND TRUST MARKER: cache bytes must hash to the pinned value.
                    // No marker (fresh upgrade) or mismatch → discard the cache.
                    if (marker != null && marker.equals(sha256Hex(b))) {
                        org.json.JSONObject live = new org.json.JSONObject(new String(b, "UTF-8"));
                        if (live.optLong("v", 0) >= version) {
                            ROOT = live;
                            version = live.optLong("v", version);
                            date = live.optString("date", date);
                        }
                    } else {
                        // tampered / corrupt / written by an older app — fail safe to bundled
                        try { f.delete(); } catch (Exception ignored2) {}
                    }
                }
            } catch (Exception ignored) {}
        }
    }

    private static byte[] slurp(java.io.InputStream in) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        return bos.toByteArray();
    }

    /** sha256 hex of raw bytes — the second trust marker. Pure Java, never throws. */
    static String sha256Hex(byte[] b) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            StringBuilder sb = new StringBuilder(64);
            for (byte x : md.digest(b)) {
                sb.append(Character.forDigit((x >> 4) & 0xf, 16));
                sb.append(Character.forDigit(x & 0xf, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;   // fail-open: pinning unavailable → old policy applies
        }
    }

    private static String pinnedSha() {
        try {
            java.io.File p = new java.io.File(pinFile);
            if (p.exists()) {
                String s = new String(java.nio.file.Files.readAllBytes(p.toPath()), "UTF-8").trim();
                if (s.length() == 64) return s;
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static void writePin(String shaHex, long v) {
        try {
            java.nio.file.Files.write(new java.io.File(pinFile).toPath(),
                    (shaHex + "\n" + v).getBytes("UTF-8"));
        } catch (Exception ignored) {}
    }

    /** Resolved rules version (live > bundled). */
    public static long version() { return version; }

    /** Rules release date, for the settings card. */
    public static String date() { return date; }

    /** Epoch ms of the last refresh attempt, 0 = never. */
    public static long lastCheck() { return lastCheck; }

    /** Human status of the last refresh for the settings card. */
    public static String lastResult() {
        return lastResult == null ? "لم يُفحص بعد" : lastResult;
    }

    /** True when the live copy (not the bundled fallback) is active. */
    public static boolean isLive() {
        return cacheFile != null && new java.io.File(cacheFile).exists();
    }

    /** Dot-path lookup, e.g. str("platforms.instagram.doc_id", def). */
    public static String str(String path, String def) {
        try {
            Object o = node(path);
            return o == null ? def : String.valueOf(o);
        } catch (Exception e) {
            return def;
        }
    }

    /** Dot-path string array, e.g. arr("platforms.youtube.piped"). */
    public static String[] arr(String path, String[] def) {
        try {
            Object o = node(path);
            if (o instanceof org.json.JSONArray) {
                org.json.JSONArray a = (org.json.JSONArray) o;
                String[] out = new String[a.length()];
                for (int i = 0; i < a.length(); i++) out[i] = a.optString(i, "");
                return out;
            }
        } catch (Exception ignored) {}
        return def;
    }

    private static Object node(String path) {
        org.json.JSONObject r = ROOT;
        if (r == null || path == null) return null;
        Object cur = r;
        for (String part : path.split("\\.")) {
            if (!(cur instanceof org.json.JSONObject)) return null;
            cur = ((org.json.JSONObject) cur).opt(part);
            if (cur == null) return null;
        }
        return cur;
    }

    /** Callback for refresh(). */
    public interface Done { void done(boolean ok, String msg); }

    /**
     * Background fetch of the newest rules.json from the same GitHub repo that
     * serves update.json. Validates before swapping; safe to call often.
     */
    public static void refresh(Context c, Done cb) {
        lastCheck = System.currentTimeMillis();
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                String url = UpdateChecker.UPDATE_URL.replace("update.json", "rules.json");
                HttpUtil.FetchResult r = HttpUtil.get(url, HttpUtil.UA_MOBILE);
                String body = r.text();
                org.json.JSONObject fresh = new org.json.JSONObject(body);
                long v = fresh.optLong("v", 0);
                synchronized (LOCK) {
                    if (v <= version) {
                        lastResult = v == version && version > 0
                                ? "القواعد محدثة بالفعل (v" + version + ")"
                                : "ملف قواعد غير صالح — تم الرفض";
                        if (cb != null) cb.done(v > version, lastResult);
                        return;
                    }
                    if (v > version + MAX_VERSION_JUMP) {
                        // absurd jump from the publish channel — refuse until it makes sense
                        lastResult = "قفزة نسخة غير منطقية (v" + v + ") — تم الرفض";
                        if (cb != null) cb.done(false, lastResult);
                        return;
                    }
                    if (!fresh.has("platforms")) {
                        lastResult = "ملف قواعد ناقص — تم الرفض";
                        if (cb != null) cb.done(false, lastResult);
                        return;
                    }
                    // validated — cache atomically, pin its bytes, then hot-swap.
                    // The marker is written from the SAME bytes that land in the
                    // cache file, so a later boot can authenticate them.
                    byte[] payload = fresh.toString().getBytes("UTF-8");
                    String marker = sha256Hex(payload);
                    if (cacheFile == null) {
                        cacheFile = new java.io.File(app.getFilesDir(), "rules_live.json")
                                .getAbsolutePath();
                    }
                    if (pinFile == null) {
                        pinFile = new java.io.File(app.getFilesDir(), "rules_pinned.sha")
                                .getAbsolutePath();
                    }
                    java.io.File f = new java.io.File(cacheFile);
                    java.io.File tmp = new java.io.File(cacheFile + ".tmp");
                    java.nio.file.Files.write(tmp.toPath(), payload);
                    if (!tmp.renameTo(f)) {
                        java.nio.file.Files.write(f.toPath(), payload);
                    }
                    writePin(marker, v);
                    ROOT = fresh;
                    version = v;
                    date = fresh.optString("date", date);
                    lastResult = "تم تحديث القواعد إلى v" + v + " (" + date + ")";
                    if (cb != null) cb.done(true, lastResult);
                }
            } catch (Exception e) {
                lastResult = "فشل جلب القواعد — هيتجرب تاني تلقائيًا";
                if (cb != null) cb.done(false, lastResult);
            }
        }, "boooo-rules-fetch").start();
    }

    /** Auto-check at most every 6 hours (called from App boot). */
    public static void autoCheck(Context c) {
        long now = System.currentTimeMillis();
        if (lastCheck > 0 && now - lastCheck < 6 * 3600_000L) return;
        refresh(c, null);
    }
}
