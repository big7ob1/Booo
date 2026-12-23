package zs.videosaver;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * v5.0 (ج1) — persistence for watched accounts. One JSON array in prefs:
 * [{plat, handle, on, seen:[...urls], addedAt}]. The "seen" ring keeps the
 * last 10 page URLs so a check can tell "new" from "already downloaded" even
 * across service kills.
 */
final class WatchStore {
    static final String KEY = "watch_accounts";
    static final int SEEN_MAX = 10;

    private WatchStore() {}

    static android.content.SharedPreferences sp(android.content.Context c) {
        return c.getSharedPreferences(OverlayService.PREFS, android.content.Context.MODE_PRIVATE);
    }

    static synchronized List<JSONObject> list(android.content.Context c) {
        List<JSONObject> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(sp(c).getString(KEY, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) out.add(o);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static void save(android.content.Context c, List<JSONObject> all) {
        JSONArray arr = new JSONArray();
        for (JSONObject o : all) arr.put(o);
        sp(c).edit().putString(KEY, arr.toString()).apply();
    }

    /** Adds an account; false when the same plat+handle already exists. */
    static synchronized boolean add(android.content.Context c, String plat, String handle) {
        List<JSONObject> all = list(c);
        String h = normalize(plat, handle);
        if (h.length() == 0) return false;
        for (JSONObject o : all) {
            if (o.optString("plat", "").equals(plat)
                    && o.optString("handle", "").equalsIgnoreCase(h)) return false;
        }
        try {
            JSONObject o = new JSONObject();
            o.put("plat", plat);
            o.put("handle", h);
            o.put("on", 1);
            o.put("addedAt", System.currentTimeMillis());
            o.put("seen", new JSONArray());
            all.add(o);
            save(c, all);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static synchronized void remove(android.content.Context c, String plat, String handle) {
        List<JSONObject> all = list(c);
        List<JSONObject> out = new ArrayList<>();
        for (JSONObject o : all) {
            if (!(o.optString("plat", "").equals(plat)
                    && o.optString("handle", "").equalsIgnoreCase(handle))) out.add(o);
        }
        save(c, out);
    }

    static synchronized void setOn(android.content.Context c, String plat, String handle, boolean on) {
        List<JSONObject> all = list(c);
        try {
            for (JSONObject o : all) {
                if (o.optString("plat", "").equals(plat)
                        && o.optString("handle", "").equalsIgnoreCase(handle)) {
                    o.put("on", on ? 1 : 0);
                }
            }
            save(c, all);
        } catch (Exception ignored) {}
    }

    /** Merges the freshly fetched URLs into the seen ring; returns true on change. */
    static synchronized boolean remember(android.content.Context c, String plat,
            String handle, List<String> latest) {
        List<JSONObject> all = list(c);
        try {
            for (JSONObject o : all) {
                if (o.optString("plat", "").equals(plat)
                        && o.optString("handle", "").equalsIgnoreCase(handle)) {
                    JSONArray seen = o.optJSONArray("seen");
                    List<String> old = new ArrayList<>();
                    if (seen != null) for (int i = 0; i < seen.length(); i++) old.add(seen.optString(i));
                    JSONArray ring = new JSONArray();
                    int n = Math.min(latest.size(), SEEN_MAX);
                    for (int i = 0; i < n; i++) ring.put(latest.get(i));
                    // keep unseen old entries too (fetches can be partial)
                    for (String u : old) {
                        if (ring.length() >= SEEN_MAX) break;
                        if (!latest.contains(u)) ring.put(u);
                    }
                    boolean changed = ring.length() != old.size();
                    if (!changed) {
                        for (int i = 0; i < ring.length() && !changed; i++) {
                            changed = !old.contains(ring.optString(i));
                        }
                    }
                    o.put("seen", ring);
                    save(c, all);
                    return changed;
                }
            }
        } catch (Exception ignored) {}
        return false;
    }

    static synchronized List<String> seen(android.content.Context c, String plat, String handle) {
        List<String> out = new ArrayList<>();
        for (JSONObject o : list(c)) {
            if (o.optString("plat", "").equals(plat)
                    && o.optString("handle", "").equalsIgnoreCase(handle)) {
                JSONArray seen = o.optJSONArray("seen");
                if (seen != null) for (int i = 0; i < seen.length(); i++) out.add(seen.optString(i));
            }
        }
        return out;
    }

    /** Strips @, full URLs and trims — stores the bare handle/blog name. */
    static String normalize(String plat, String handle) {
        String h = handle == null ? "" : handle.trim();
        if (h.startsWith("@")) h = h.substring(1);
        int slash = h.lastIndexOf('/');
        if (slash >= 0) h = h.substring(slash + 1);
        if (plat.equals("TUMBLR") && h.contains(".")) h = h.substring(0, h.indexOf('.'));
        h = h.replaceAll("[^A-Za-z0-9._-]", "");
        return h;
    }
}
