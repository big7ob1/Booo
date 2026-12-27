package zs.videosaver.engine;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;

/**
 * HyperDownload 3.0 — Multi-Source Extraction Router (v7.0, §3B).
 * Chooses the most appropriate supported method per URL:
 *   DIRECT (probed media) → HLS → DASH → CLOUD (optional) → LEGACY platform
 * extractors (the proven v3–v6 chain). Never bypasses auth/DRM; PAGE URLs
 * without a working method are reported honestly.
 */
public final class Router {

    public static final String M_DIRECT = "direct";
    public static final String M_HLS = "hls";
    public static final String M_DASH = "dash";
    public static final String M_CLOUD = "cloud";
    public static final String M_LEGACY = "platform-rules";

    public static final class Plan {
        public String mode;
        public String url;              // effective media/manifest URL
        public String srcUrl;           // original page url if different
        public UrlIntel.Meta meta;      // for DIRECT
        public M3U8.MediaPlaylist hls;  // for HLS
        public MPD.Plan dash;           // for DASH
        public String error;
        public String toString() { return mode + " :: " + url; }
    }

    // ===================== public decision =====================

    public static Plan plan(Context ctx, String url) {
        long t0 = System.currentTimeMillis();
        String norm = UrlIntel.normalize(url);
        String plat = UrlIntel.platform(norm);
        Plan p = new Plan();
        p.srcUrl = url;

        int shape = UrlIntel.classifyByShape(norm);
        if (shape == UrlIntel.HLS) { p.mode = M_HLS; p.url = norm; CapRegistry.record(plat, M_HLS, true, System.currentTimeMillis() - t0); return p; }
        if (shape == UrlIntel.DASH) { p.mode = M_DASH; p.url = norm; CapRegistry.record(plat, M_DASH, true, System.currentTimeMillis() - t0); return p; }

        UrlIntel.Meta m = UrlIntel.probe(norm, false, 12000);
        if (m.error != null && m.finalUrl == null) {
            // unreachable as direct media → let platform/cloud path try
            if (tryCloud(ctx, p, norm, plat, t0)) return p;
            p.mode = M_LEGACY;
            p.error = "probe-failed:" + m.error;
            CapRegistry.record(plat, M_LEGACY, true, System.currentTimeMillis() - t0);
            return p;
        }
        if (m.kind == UrlIntel.HLS) { p.mode = M_HLS; p.url = m.finalUrl; record(plat, M_HLS, t0); return p; }
        if (m.kind == UrlIntel.DASH) { p.mode = M_DASH; p.url = m.finalUrl; record(plat, M_DASH, t0); return p; }
        if (m.kind == UrlIntel.DIRECT) {
            p.mode = M_DIRECT;
            p.url = m.finalUrl;
            p.meta = m;
            record(plat, M_DIRECT, t0);
            return p;
        }
        // PAGE → cloud resolver first (if configured), else legacy extractors
        if (tryCloud(ctx, p, m.finalUrl != null ? m.finalUrl : norm, plat, t0)) return p;
        p.mode = M_LEGACY;
        p.url = norm;
        record(plat, M_LEGACY, t0);
        return p;
    }

    private static void record(String plat, String method, long t0) {
        CapRegistry.record(plat, method, true, System.currentTimeMillis() - t0);
    }

    // ===================== HLS / DASH body fetch =====================

    public static String fetchBody(String url, int timeoutMs) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(timeoutMs);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) BooooAurora/7.0");
        int sc = c.getResponseCode();
        if (sc >= 400) { c.disconnect(); throw new Exception("HTTP " + sc); }
        StringBuilder sb = new StringBuilder();
        try (InputStream in = c.getInputStream()) {
            byte[] b = new byte[16 * 1024];
            int r;
            while ((r = in.read(b)) >= 0) sb.append(new String(b, 0, r, "UTF-8"));
        }
        c.disconnect();
        return sb.toString();
    }

    /** Resolve an HLS URL into a concrete best media playlist (§6). */
    public static Plan resolveHls(String playlistUrl) throws Exception {
        String body = fetchBody(playlistUrl, 12000);
        if (!M3U8.looksLike(body)) throw new Exception("not an m3u8 body");
        M3U8.MediaPlaylist mp = M3U8.resolveBest(playlistUrl, body, u -> fetchBody(u, 12000));
        if (mp.segments.isEmpty()) throw new Exception("empty media playlist");
        Plan p = new Plan();
        p.mode = M_HLS;
        p.url = playlistUrl;
        p.hls = mp;
        return p;
    }

    /** Resolve a DASH URL into a concrete plan with the best representation (§6). */
    public static Plan resolveDash(String mpdUrl) throws Exception {
        MPD.Plan d = MPD.parse(fetchBody(mpdUrl, 12000), mpdUrl);
        if (d.bestVideo == null) throw new Exception("no video representation");
        Plan p = new Plan();
        p.mode = M_DASH;
        p.url = mpdUrl;
        p.dash = d;
        return p;
    }

    // ===================== Aurora Cloud Resolver (§8, optional) =====================

    public static boolean cloudEnabled(Context ctx) {
        return ctx.getSharedPreferences("boooo_prefs", Context.MODE_PRIVATE)
                .getInt("cloud_on", 0) == 1
                && ctx.getSharedPreferences("boooo_prefs", Context.MODE_PRIVATE)
                .getString("cloud_url", "").length() > 0;
    }

    /**
     * POST {url} to the user-configured resolver; expects {"kind":"direct",
     * "url":"..."} — the backend enforces SSRF/rate/auth; client trusts only
     * https back. Returns true when the plan was upgraded to a direct media URL.
     */
    private static boolean tryCloud(Context ctx, Plan p, String url, String plat, long t0) {
        if (!cloudEnabled(ctx)) return false;
        try {
            String base = ctx.getSharedPreferences("boooo_prefs", Context.MODE_PRIVATE)
                    .getString("cloud_url", "").trim();
            if (!base.startsWith("https://") && !base.startsWith("http://10.")
                    && !base.startsWith("http://127.") && !base.startsWith("http://192.168.")) return false;
            String token = ctx.getSharedPreferences("boooo_prefs", Context.MODE_PRIVATE)
                    .getString("cloud_token", "");
            HttpURLConnection c = (HttpURLConnection) new URL(base + "/resolve").openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(15000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            if (token.length() > 0) c.setRequestProperty("X-Token", token);
            String body = "{\"url\":\"" + url.replace("\"", "\\\"") + "\"}";
            try (OutputStream os = c.getOutputStream()) {
                os.write(body.getBytes("UTF-8"));
            }
            int sc = c.getResponseCode();
            if (sc != 200) { c.disconnect(); CapRegistry.record(plat, M_CLOUD, false, System.currentTimeMillis() - t0); return false; }
            StringBuilder sb = new StringBuilder();
            try (InputStream in = c.getInputStream()) {
                byte[] b = new byte[8 * 1024];
                int r;
                while ((r = in.read(b)) >= 0) sb.append(new String(b, 0, r, "UTF-8"));
            }
            c.disconnect();
            String res = sb.toString();
            if (res.contains("\"kind\":\"direct\"")) {
                String u = jextract(res, "url");
                if (u != null) {
                    p.mode = M_DIRECT;
                    p.url = u;
                    p.meta = UrlIntel.probe(u, false, 12000);
                    CapRegistry.record(plat, M_CLOUD, true, System.currentTimeMillis() - t0);
                    return true;
                }
            }
            CapRegistry.record(plat, M_CLOUD, false, System.currentTimeMillis() - t0);
            return false;
        } catch (Exception e) {
            CapRegistry.record(plat, M_CLOUD, false, System.currentTimeMillis() - t0);
            return false;
        }
    }

    private static String jextract(String json, String key) {
        int k = json.indexOf("\"" + key + "\":\"");
        if (k < 0) return null;
        int vs = k + key.length() + 4;
        int ve = json.indexOf('"', vs);
        return ve < 0 ? null : json.substring(vs, ve);
    }

    // ===================== helpers for the service =====================

    /** Where engine work files live (meta, chunk parts, segments). */
    public static File workDir(Context c) {
        File d = new File(c.getFilesDir(), "aurora_work");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** Platform name used for registry records when the plan came from a share. */
    public static String platOf(String url) { return UrlIntel.platform(UrlIntel.normalize(url)); }

    /** Compatibility gate: legacy chain still owns platform-page extraction. */
    public static boolean legacyOwns(Context ctx, String url) {
        String n = UrlIntel.normalize(url);
        return !UrlIntel.platform(n).equals("direct")
                && UrlIntel.classifyByShape(n) < 0;
    }

    private Router() {}
}
