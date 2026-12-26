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
 *    version wins. Never throws — a broken cache degrades to bundled.
 *  - str()/arr() address nodes like "platforms.instagram.doc_id" and fall
 *    back to the compiled default when the node is missing (forward
 *    compatibility: old apps ignore unknown fields, new fields are additive).
 *  - refresh() downloads, VALIDATES (parses, version strictly greater, the
 *    platforms node present) and only then atomically swaps. Validation
 *    failure keeps the current rules and reports why.
 */
public final class RuleBook {

    private static volatile org.json.JSONObject ROOT = null;
    private static volatile long version = 0;
    private static volatile String date = "";
    private static volatile long lastCheck = 0;
    private static volatile String lastResult = null;   // settings card status
    private static volatile String cacheFile = null;

    private RuleBook() {}

    private static final Object LOCK = new Object();

    /** Load bundled rules + any newer cached live copy. Call once at boot. */
    public static void init(Context c) {
        synchronized (LOCK) {
            try {
                if (ROOT == null) {
                    ROOT = read(c.getAssets().open("rules.json"));
                    version = ROOT.optLong("v", 1);
                    date = ROOT.optString("date", "");
                }
            } catch (Exception ignored) {}
            try {
                cacheFile = new java.io.File(c.getFilesDir(), "rules_live.json").getAbsolutePath();
                java.io.File f = new java.io.File(cacheFile);
                if (f.exists()) {
                    byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
                    org.json.JSONObject live = new org.json.JSONObject(new String(b, "UTF-8"));
                    if (live.optLong("v", 0) >= version) {
                        ROOT = live;
                        version = live.optLong("v", version);
                        date = live.optString("date", date);
                    }
                }
            } catch (Exception ignored) {}
        }
    }

    private static org.json.JSONObject read(java.io.InputStream in) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        return new org.json.JSONObject(new String(bos.toByteArray(), "UTF-8"));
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
                org.json.JSONObject fresh = new org.json.JSONObject(r.text());
                long v = fresh.optLong("v", 0);
                synchronized (LOCK) {
                    if (v <= version) {
                        lastResult = v == version && version > 0
                                ? "القواعد محدثة بالفعل (v" + version + ")"
                                : "ملف قواعد غير صالح — تم الرفض";
                        if (cb != null) cb.done(v > version, lastResult);
                        return;
                    }
                    if (!fresh.has("platforms")) {
                        lastResult = "ملف قواعد ناقص — تم الرفض";
                        if (cb != null) cb.done(false, lastResult);
                        return;
                    }
                    // validated — cache atomically, then hot-swap
                    if (cacheFile == null) {
                        cacheFile = new java.io.File(app.getFilesDir(), "rules_live.json")
                                .getAbsolutePath();
                    }
                    java.io.File f = new java.io.File(cacheFile);
                    java.io.File tmp = new java.io.File(cacheFile + ".tmp");
                    java.nio.file.Files.write(tmp.toPath(),
                            fresh.toString().getBytes("UTF-8"));
                    if (!tmp.renameTo(f)) {
                        java.nio.file.Files.write(f.toPath(),
                                fresh.toString().getBytes("UTF-8"));
                    }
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
