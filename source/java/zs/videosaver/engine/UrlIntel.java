package zs.videosaver.engine;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * HyperDownload 3.0 — Universal URL Intelligence (v7.0, §3A).
 * Pure java.net — runnable both on-device and on the JVM test harness.
 *
 * Responsibilities: normalization, tracking-strip, platform id, content-type
 * detection, safe redirect following with metadata discovery (Content-Length,
 * MIME, Accept-Ranges, ETag, Last-Modified) and source classification.
 */
public final class UrlIntel {

    // ===================== classification =====================

    public static final int DIRECT = 0;   // direct media link (extension or probed MIME)
    public static final int PAGE   = 1;   // platform page needing an extractor
    public static final int HLS    = 2;   // m3u8 playlist
    public static final int DASH   = 3;   // mpd manifest
    public static final int UNKNOWN = 4;

    private static final String[] MEDIA_EXT = {
            ".mp4", ".m4v", ".webm", ".mkv", ".mov", ".m4a", ".mp3", ".ogg",
            ".opus", ".wav", ".jpg", ".jpeg", ".png", ".webp", ".gif", ".ts"};

    public static class Meta {
        public int status;
        public String finalUrl;
        public String mime;
        public long length = -1;
        public boolean ranges;
        public String etag;
        public String lastMod;
        public String retryAfter;
        public int kind = UNKNOWN;
        public String error;
    }

    // ===================== normalization =====================

    /** Trim, force https, drop common tracking parameters (§3A normalization). */
    public static String normalize(String raw) {
        if (raw == null) return "";
        String u = raw.trim();
        if (u.length() == 0) return "";
        u = u.replace("\u200f", "").replace("\u200e", ""); // RTL marks pasted from chats
        if (!u.matches("(?i)^[a-z][a-z0-9+.-]*://.*")) u = "https://" + u;
        // force https on public hosts only — local/LAN test targets stay http
        int hs = u.indexOf("//");
        String h0 = u.substring(Math.min(hs + 2, u.length())).split("[:/?,]")[0].toLowerCase();
        boolean local = h0.equals("localhost") || h0.startsWith("127.")
                || h0.startsWith("10.") || h0.startsWith("192.168.")
                || h0.startsWith("172.16.") || h0.startsWith("172.17.")
                || h0.startsWith("172.18.") || h0.startsWith("172.19.")
                || h0.startsWith("172.2") || h0.startsWith("172.30.")
                || h0.startsWith("172.31.") || h0.endsWith(".local");
        if (!local) u = u.replaceFirst("(?i)^http://", "https://");
        int h = u.indexOf("//");
        StringBuilder sb = new StringBuilder(u.substring(0, h + 2));
        String rest = u.substring(h + 2);
        int pathAt = rest.indexOf('/');
        String host = pathAt < 0 ? rest : rest.substring(0, pathAt);
        String tail = pathAt < 0 ? "" : rest.substring(pathAt);
        sb.append(host.toLowerCase());
        sb.append(tail);
        // strip tracking params
        String[] q = sb.toString().split("\\?", 2);
        if (q.length == 2) {
            String[] pairs = q[1].split("&");
            StringBuilder keep = new StringBuilder();
            for (String p : pairs) {
                String k = p.length() == 0 ? "" : p.split("=", 2)[0].toLowerCase();
                if (isTrackingKey(k)) continue;
                if (keep.length() > 0) keep.append('&');
                keep.append(p);
            }
            if (keep.length() > 0) return q[0] + "?" + keep;
            return q[0];
        }
        return sb.toString();
    }

    private static boolean isTrackingKey(String k) {
        if (k.length() == 0) return true;
        if (k.startsWith("utm_")) return true;
        return k.equals("fbclid") || k.equals("gclid") || k.equals("igsh")
                || k.equals("igshid") || k.equals("si") || k.equals("ref")
                || k.equals("ref_src") || k.equals("feature") || k.equals("mibextid")
                || k.equals("rdid") || k.equals("share_app_id") || k.equals("tt_from");
    }

    /** Platform id from host — mirrors LinkDetector's scope without android deps. */
    public static String platform(String url) {
        String u = url == null ? "" : url.toLowerCase();
        if (u.contains("instagram.com") || u.contains("instagr.am")) return "instagram";
        if (u.contains("facebook.com") || u.contains("fb.watch") || u.contains("fb.com")) return "facebook";
        if (u.contains("tiktok.com")) return "tiktok";
        if (u.contains("pinterest.") || u.contains("pin.it")) return "pinterest";
        if (u.contains("reddit.com") || u.contains("redd.it")) return "reddit";
        if (u.contains("twitter.com") || u.contains("x.com")) return "twitter";
        if (u.contains("tumblr.com")) return "tumblr";
        if (u.contains("youtube.com") || u.contains("youtu.be")) return "youtube";
        return "direct";
    }

    /** Extension-based pre-classification (probe refines it). */
    public static int classifyByShape(String url) {
        String u = url == null ? "" : url.toLowerCase();
        String path = u.split("\\?", 2)[0];
        if (path.endsWith(".m3u8")) return HLS;
        if (path.endsWith(".mpd")) return DASH;
        for (String e : MEDIA_EXT) if (path.endsWith(e) && !path.endsWith(".m3u8")) return DIRECT;
        return -1; // needs probe
    }

    /** Filename guess from URL path (fallback chain with Content-Disposition lives in the service). */
    public static String suggestName(String url) {
        try {
            String path = new URL(url).getPath();
            int i = path.lastIndexOf('/');
            String n = i >= 0 ? path.substring(i + 1) : path;
            if (n.length() == 0 || n.length() > 120) return "";
            return n;
        } catch (Exception e) { return ""; }
    }

    // ===================== probe (metadata discovery + safe redirects) =====================

    /**
     * HEAD probe with 5-hop redirect cap; falls back to a 1-byte GET Range when
     * the server rejects HEAD. Private/loopback targets are refused in strict
     * mode (cloud parity, SSRF prevention, §8/§15).
     */
    public static Meta probe(String url, boolean strictPrivate, int timeoutMs) {
        Meta m = new Meta();
        String cur = normalize(url);
        for (int hop = 0; hop < 5; hop++) {
            if (strictPrivate && isPrivateHost(cur)) {
                m.error = "private-address-blocked";
                return m;
            }
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(cur).openConnection();
                c.setConnectTimeout(timeoutMs);
                c.setReadTimeout(timeoutMs);
                c.setInstanceFollowRedirects(false);
                c.setRequestMethod("HEAD");
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) BooooAurora/7.0");
                int sc = c.getResponseCode();
                m.status = sc;
                if (sc >= 300 && sc < 400) {
                    String loc = c.getHeaderField("Location");
                    if (loc == null || loc.length() == 0) break;
                    cur = new URL(new URL(cur), loc).toString();
                    c.disconnect();
                    continue;
                }
                if (sc == 405 || sc == 501 || sc == 400) {
                    // server refuses HEAD → fall into the 1-byte range probe
                    c.disconnect();
                    throw new IOException("HEAD refused: " + sc);
                }
                readMeta(m, c, cur);
                c.disconnect();
                return m;
            } catch (IOException head) {
                if (c != null) c.disconnect();
                // HEAD may be blocked → 1-byte range GET
                try {
                    c = (HttpURLConnection) new URL(cur).openConnection();
                    c.setConnectTimeout(timeoutMs);
                    c.setReadTimeout(timeoutMs);
                    c.setInstanceFollowRedirects(false);
                    c.setRequestProperty("Range", "bytes=0-0");
                    c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) BooooAurora/7.0");
                    int sc = c.getResponseCode();
                    m.status = sc;
                    if (sc >= 300 && sc < 400) {
                        String loc = c.getHeaderField("Location");
                        if (loc == null || loc.length() == 0) break;
                        cur = new URL(new URL(cur), loc).toString();
                        c.disconnect();
                        continue;
                    }
                    if (sc == 206) {
                        String cr = c.getHeaderField("Content-Range");
                        if (cr != null && cr.contains("/")) {
                            try {
                                long total = Long.parseLong(cr.substring(cr.lastIndexOf('/') + 1).trim());
                                if (total > 0) m.length = total;
                            } catch (Exception ignore) {}
                        }
                        m.ranges = true;
                    }
                    readMeta(m, c, cur);
                    c.disconnect();
                    return m;
                } catch (IOException g) {
                    m.error = String.valueOf(g);
                    if (c != null) c.disconnect();
                    return m;
                }
            }
        }
        m.error = "redirect-cap-reached";
        return m;
    }

    private static void readMeta(Meta m, HttpURLConnection c, String finalUrl) {
        m.finalUrl = finalUrl;
        m.mime = c.getContentType();
        String len = c.getHeaderField("Content-Length");
        if (len != null) {
            try {
                long l2 = Long.parseLong(len.trim());
                if (m.length <= 0) m.length = l2; // keep the Content-Range total
            } catch (Exception ignore) {}
        }
        String ar = c.getHeaderField("Accept-Ranges");
        m.ranges = "bytes".equalsIgnoreCase(ar) || m.ranges;
        m.etag = c.getHeaderField("ETag");
        m.lastMod = c.getHeaderField("Last-Modified");
        m.retryAfter = c.getHeaderField("Retry-After");
        int byShape = classifyByShape(finalUrl);
        if (byShape >= 0) { m.kind = byShape; return; }
        String mm = (m.mime == null ? "" : m.mime).toLowerCase();
        if (mm.contains("mpegurl") || mm.contains("m3u")) m.kind = HLS;
        else if (mm.contains("dash+xml") || mm.contains("mpd")) m.kind = DASH;
        else if (mm.startsWith("video/") || mm.startsWith("audio/") || mm.startsWith("image/")) m.kind = DIRECT;
        else m.kind = PAGE;
    }

    // ===================== SSRF guard (§8/§15) =====================

    public static boolean isPrivateHost(String url) {
        try {
            String host = new URL(url).getHost();
            if (host == null) return true;
            String h = host.toLowerCase();
            if (h.equals("localhost") || h.endsWith(".local") || h.equals("0.0.0.0")) return true;
            for (InetAddress a : InetAddress.getAllByName(host)) {
                if (a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress()
                        || a.isAnyLocalAddress() || a.isMulticastAddress()) return true;
                byte[] b = a.getAddress();
                if (b.length == 4) {
                    if (b[0] == 10 || b[0] == 127) return true;
                    if (b[0] == 100 && b[1] >= 64 && b[1] <= 127) return true; // CGNAT
                    if (b[0] == 169 && b[1] == 254) return true;
                    if ((b[0] & 0xFF) == 192 && (b[1] & 0xFF) == 168) return true;
                    if ((b[0] & 0xFF) == 172 && (b[1] & 0xFF) >= 16 && (b[1] & 0xFF) <= 31) return true;
                }
                if (b.length == 16 && (b[0] & 0xFE) == 0xFC) return true; // ULA fc00::/7
            }
            return false;
        } catch (Exception e) {
            return true; // unresolvable → treat as unsafe
        }
    }

    /** Compact capability stamp for the registry (§3D). */
    public static String probeStamp(Meta m) {
        Map<String, String> o = new LinkedHashMap<>();
        o.put("status", String.valueOf(m.status));
        o.put("mime", m.mime == null ? "?" : m.mime);
        o.put("len", m.length < 0 ? "?" : String.valueOf(m.length));
        o.put("ranges", String.valueOf(m.ranges));
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, String> e : o.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append('"').append(e.getKey()).append("\":\"").append(e.getValue()).append('"');
        }
        return sb.append('}').toString();
    }

    private UrlIntel() {}
}
