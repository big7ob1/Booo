package zs.videosaver;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves a page URL into a direct media URL.
 * Architecture (v1.5, modeled on cobalt/imputnet's published methods):
 * every platform has an ordered chain of independent backends; on failure the
 * chain fails over to the next one, and the last backend that ever succeeded
 * is remembered and retried first next time. Backends that produced a
 * WhatsApp-hostile file can be banned for the session so the retry loop in
 * DownloadService always lands on a different source.
 * TikTok always prefers H.264 (avc1) streams — H.265 files are rejected by
 * WhatsApp status: candidates are codec-sniffed at selection AND the downloaded
 * file is verified afterwards (DownloadService).
 * Every VideoInfo carries a thumbnail URL for the floating panel preview and
 * qualityVariants() exposes multiple H.264 renditions for the quality picker.
 */
public final class Extractors {

    public static class VideoInfo {
        public final String url;
        public final String title;
        public final String referer;
        public final String thumbUrl;
        public String backend; // set by runChain — used for banning on bad files
        /** video | image | audio — decided by the backend that knows the truth. */
        public String kind = "video";
        /** For photo posts: every image after the first one. */
        public List<String> extraUrls;
        /** Direct audio track (MP3/M4A) when the platform exposes it (v3.3). */
        public String audioUrl;
        public String audioTitle;
        public VideoInfo(String url, String title, String referer) {
            this(url, title, referer, null);
        }
        public VideoInfo(String url, String title, String referer, String thumbUrl) {
            this.url = url; this.title = title; this.referer = referer; this.thumbUrl = thumbUrl;
        }
        public void addExtra(String u) {
            if (isBlank(u) || u.equals(url)) return;
            if (extraUrls == null) extraUrls = new ArrayList<>();
            if (!extraUrls.contains(u)) extraUrls.add(u);
        }
        public int mediaCount() { return 1 + (extraUrls == null ? 0 : extraUrls.size()); }
    }

    /** One downloadable rendition for the quality picker (H.264 only for TikTok). */
    public static class Variant {
        public final String url;
        public final String label;
        public final long size; // bytes, 0 = unknown
        public Variant(String url, String label, long size) {
            this.url = url; this.label = label; this.size = size;
        }
    }

    private interface Step { VideoInfo run() throws Exception; }

    private static class Backend {
        final String name;
        final Step step;
        Backend(String name, Step step) { this.name = name; this.step = step; }
    }

    /** Backends that produced an invalid/WhatsApp-hostile file — skipped until cleared. */
    private static final Map<String, String> BANNED = new HashMap<>();

    /** Backends that replied 403/429 — skipped until the cooldown expires. */
    private static final Map<String, Long> COOLDOWN = new HashMap<>();

    /** Minimum gap between resolve attempts — pacing keeps the device IP clean. */
    public static volatile int paceMs = 700;
    public static volatile boolean nowmPref = true;   // TikTok: prefer clean version
    public static volatile boolean fnUser = true;     // username in filename
    public static volatile boolean fnDate = true;     // timestamp in filename
    public static volatile String fnPrefix = "";      // custom filename prefix
    private static volatile long lastResolveTs = 0;
    private static final Map<String, Integer> RR = new HashMap<>();

    /** Loads the user's settings into the static engine knobs. */
    public static void applyPrefs(Context ctx) {
        if (ctx == null) return;
        SharedPreferences sp = ctx.getSharedPreferences(OverlayService.PREFS, Context.MODE_PRIVATE);
        int pace = sp.getInt("pace", 1);
        paceMs = pace == 0 ? 300 : pace == 1 ? 700 : 1500;
        nowmPref = sp.getInt("tiktok_nowm", 1) == 1;
        fnUser = sp.getInt("fn_user", 1) == 1;
        fnDate = sp.getInt("fn_date", 1) == 1;
        fnPrefix = sp.getString("fn_prefix", "");
        HttpUtil.relaysEnabled = sp.getInt("use_relays", 1) == 1;
    }

    static void banBackend(String key, String name) {
        if (name != null && name.length() > 0) synchronized (BANNED) { BANNED.put(key, name); }
    }

    static void clearBans(String key) { synchronized (BANNED) { BANNED.remove(key); } }

    /** A backend that answered 403/429 gets a growing cool-down (60s → 10min). */
    private static void coolBackend(String backend) {
        synchronized (COOLDOWN) {
            Long prev = COOLDOWN.get(backend);
            long base = (prev != null && prev > System.currentTimeMillis())
                    ? (prev - System.currentTimeMillis()) * 2 : 60_000;
            if (base > 600_000) base = 600_000;
            COOLDOWN.put(backend, System.currentTimeMillis() + base);
        }
    }

    private static boolean isCooling(String backend) {
        synchronized (COOLDOWN) {
            Long until = COOLDOWN.get(backend);
            return until != null && until > System.currentTimeMillis();
        }
    }

    private static void coolIfRateLimited(String backend, String err) {
        if (err != null && (err.contains("403") || err.contains("429") || err.contains("rate-limit"))) {
            coolBackend(backend);
        }
    }

    /** Uniform wait between resolve attempts with ±20% jitter; quiet mode ×2.5. */
    private static void waitPace(String chainKey) {
        int pace = Math.max(0, paceMs);
        if (quietMode(chainKey)) pace = (int) (pace * 2.5);
        pace = (int) (pace * (0.8 + RNG.nextDouble() * 0.4)); // human-like jitter
        long gap = System.currentTimeMillis() - lastResolveTs;
        if (gap < pace) {
            try { Thread.sleep(pace - gap); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
        }
        lastResolveTs = System.currentTimeMillis();
    }

    private static final Pattern P_VIDEO_URL = Pattern.compile("\"video_url\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern P_VIDEO_TAG = Pattern.compile("<video[^>]*src=\"([^\"]+\\.mp4[^\"]*)\"");
    private static final Pattern P_VIDEO_TAG_ANY = Pattern.compile("<video[^>]*src=\"([^\"]+)\"");
    private static final Pattern P_OG_VIDEO = Pattern.compile("property=\"og:video(?::url)?\"\\s+content=\"([^\"]+)\"");
    private static final Pattern P_OG_VIDEO_SECURE = Pattern.compile("property=\"og:video:secure_url\"\\s+content=\"([^\"]+)\"");
    private static final Pattern P_META_STREAM = Pattern.compile("property=\"twitter:player:stream\"\\s+content=\"([^\"]+)\"");
    private static final Pattern P_TT_PLAYADDR = Pattern.compile("\"playAddr\":\"([^\"]+)\"");
    private static final Pattern P_TT_DOWNLOADADDR = Pattern.compile("\"downloadAddr\":\"([^\"]+)\"");
    private static final Pattern P_TT_PLAY_BLOCK = Pattern.compile("\"play_addr\":\\{[^}]*?\"url_list\":\\[\"([^\"]+)\"");
    private static final Pattern P_TT_ORIGCOVER_WEB = Pattern.compile("\"originCover\":\"([^\"]+)\"");
    private static final Pattern P_TT_UNIVERSAL = Pattern.compile(
            "<script[^>]+id=\"__UNIVERSAL_DATA_FOR_REHYDRATION__\"[^>]*>(.*?)</script>", Pattern.DOTALL);
    private static final Pattern P_PLAYABLE = Pattern.compile("\"playable_url\":\"([^\"]+)\"");
    private static final Pattern P_PLAYABLE_HD = Pattern.compile("\"playable_url_quality_hd\":\"([^\"]+)\"");
    private static final Pattern P_EMBED_INIT = Pattern.compile("\"init\",\\[\\],\\[(.*?)\\]\\],", Pattern.DOTALL);
    /** IG embed/graphql audio track — best-effort MP3 for the audio button. */
    private static final Pattern P_IG_AUDIO = Pattern.compile("\"audio_url\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern P_MP4_ANY = Pattern.compile("https?://[^\"'\\s<>]+?\\.mp4[^\"'\\s<>]*");
    private static final Pattern P_PIN_720 = Pattern.compile("\"V_720P\"\\s*:\\s*\\{[^}]*?\"url\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern P_OG_TITLE = Pattern.compile("property=\"og:title\"\\s+content=\"([^\"]+)\"");
    private static final Pattern P_VIMEO_ID = Pattern.compile("vimeo\\.com/(?:video/)?(\\d{4,})");
    // v3.5: tumblr audio posts + direct media files
    private static final Pattern P_TUMBLR_AUDIO = Pattern.compile(
            "(https?://[A-Za-z0-9.-]*media\\.tumblr\\.com/[^\"'\\s]+\\.(?:mp3|m4a))");
    private static final Pattern P_TUMBLR_MEDIA = Pattern.compile(
            "(https?://[A-Za-z0-9.-]*media\\.tumblr\\.com/[^\"'\\s]+\\.mp4[^\"'\\s]*)");
    private static final Pattern P_TUMBLR_IFRAME = Pattern.compile(
            "tumblr\\.com/video/([^/\"']+)/([0-9]+)");

    // ---- v6.5 OTA rules: these knobs are LIVE from RuleBook (rules.json can
    //      be hot-swapped from GitHub without an APK update); the DEF values
    //      are the compiled fallback when a rules node is missing.
    private static final String UA_FBHIT_DEF =
            "facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)";
    private static final String UA_DESKTOP_DEF =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    private static final String IG_UA_DEF =
            "Instagram 275.0.0.27.98 Android (27/14; 420dpi; 1080x2340; samsung; SM-G991B; o1s; exynos2100; en_US; 458229237)";
    /** Public web-client bearer used by cobalt (twitter.js). */
    private static final String X_BEARER_DEF =
            "Bearer AAAAAAAAAAAAAAAAAAAAANRILgAAAAAAnNwIzUejRCOuH5E6I8xnZz4puTs%3D1Zv7ttfk8LF81IUq16cHjhLTvJu4FA33AGWWjCpTnA";
    /** PolarisPostActionLoadPostQueryQuery doc_id used by cobalt (instagram.js). */
    private static final String IG_DOC_ID_DEF = "8845758582119845";
    private static final String IG_APP_ID_DEF = "936619743392459";

    static String uaFbhit() { return RuleBook.str("platforms.facebook.og_ua", UA_FBHIT_DEF); }
    static String uaDesktop() { return RuleBook.str("platforms.shared.ua_desktop", UA_DESKTOP_DEF); }
    static String igUa() { return RuleBook.str("platforms.instagram.ua", IG_UA_DEF); }
    static String xBearer() { return RuleBook.str("platforms.twitter.bearer", X_BEARER_DEF); }
    static String igDocId() { return RuleBook.str("platforms.instagram.doc_id", IG_DOC_ID_DEF); }
    static String igAppId() { return RuleBook.str("platforms.instagram.app_id", IG_APP_ID_DEF); }
    static String tikwmBase() { return RuleBook.str("platforms.tiktok.tikwm_base", "https://www.tikwm.com/api/"); }
    static String tikwmBaseAlt() { return RuleBook.str("platforms.tiktok.tikwm_base_alt", "https://api.tikwm.com/api/"); }
    static String tikwmHost() { return tikwmBase().replace("/api/", "").replace("/api", ""); }
    static String[] pipedHosts() {
        return RuleBook.arr("platforms.youtube.piped", PIPED_HOSTS_DEF);
    }
    static String[] invidiousHosts() {
        return RuleBook.arr("platforms.youtube.invidious", INVIDIOUS_HOSTS_DEF);
    }

    private static final Random RNG = new Random();

    private Extractors() {}

    // ---- resolve cache: probe warms it, the download reuses it (no re-hits),
    //      and failures are remembered briefly so retry storms don't hammer IG
    private static final class CacheEntry {
        final VideoInfo info;
        final String error;
        final long ts;
        CacheEntry(VideoInfo i, String e, long t) { info = i; error = e; ts = t; }
    }
    private static final java.util.concurrent.ConcurrentHashMap<String, CacheEntry> RESOLVE_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final long POS_TTL = 600_000;  // successful resolve reused for 10 min
    private static final long NEG_TTL = 30_000;   // failures only block the probe, not downloads

    /** Resolve with cache (probe path: negative results are honored briefly). */
    public static VideoInfo resolve(LinkDetector.Platform p, String url, Context ctx) throws Exception {
        return resolveInternal(p, url, ctx, true);
    }

    /** Resolve that always really retries (download path: never trust a failure). */
    public static VideoInfo resolveFresh(LinkDetector.Platform p, String url, Context ctx) throws Exception {
        return resolveInternal(p, url, ctx, false);
    }

    private static VideoInfo resolveInternal(LinkDetector.Platform p, String url, Context ctx,
                                             boolean allowNegative) throws Exception {
        String key = p.name() + "|" + url.trim();
        long now = System.currentTimeMillis();
        CacheEntry ce = RESOLVE_CACHE.get(key);
        if (ce != null) {
            if (ce.info != null && now - ce.ts < POS_TTL) return ce.info;
            if (ce.info == null && allowNegative && now - ce.ts < NEG_TTL) throw new Exception(ce.error);
        }
        try {
            VideoInfo v = doResolve(p, url, ctx);
            RESOLVE_CACHE.put(key, new CacheEntry(v, null, now));
            return v;
        } catch (Exception e) {
            RESOLVE_CACHE.put(key, new CacheEntry(null,
                    e.getMessage() == null ? "فشل" : e.getMessage(), now));
            throw e;
        }
    }

    private static VideoInfo doResolve(LinkDetector.Platform p, String url, Context ctx) throws Exception {
        // v6.5: dispatch through the plugin registry — one interface, no ladder
        Plugin pl = Plugins.forPlatform(p);
        if (pl != null) return pl.resolve(url, ctx);
        throw new Exception("المنصة غير مدعومة — " + LinkDetector.supportedList() + " فقط");
    }

    static String chainKey(LinkDetector.Platform p) {
        switch (p) {
            case TIKTOK: return "tiktok";
            case TWITTER: return "twitter";
            case INSTAGRAM: return "instagram";
            case FACEBOOK: return "facebook";
            case VIMEO: return "vimeo";
            case PINTEREST: return "pinterest";
            case REDDIT: return "reddit";
            case LIKEE: return "likee";
            case STREAMABLE: return "streamable";
            case TUMBLR: return "tumblr";
            case YOUTUBE: return "youtube";
            default: return "unknown";
        }
    }

    /**
     * Multiple H.264 renditions for the quality picker (best first). Throws a
     * plain Exception when nothing is available — the caller falls back to the
     * default resolution flow. The v3.3 platforms resolve once (no variants):
     * their chain already picks the best playable rendition.
     */
    public static List<Variant> qualityVariants(LinkDetector.Platform p, String url, Context ctx) throws Exception {
        Plugin pl = Plugins.forPlatform(p);
        if (pl != null) return pl.variants(url, ctx);
        throw new Exception("مفيش جودات متعددة للمنصة دي — الافتراضي هو الأفضل");
    }

    // ================= v6.2: YouTube — Piped / Invidious multi-instance =================

    /** Open Piped API instances — healthy ones first, cooling hosts last. */
    private static final String[] PIPED_HOSTS_DEF = {
            "https://api.piped.private.coffee",
            "https://pipedapi.adminforge.de",
            "https://pipedapi.kavin.rocks",
            "https://pipedapi.leptons.xyz"};

    /** Open Invidious API instances — the second ring behind Piped. */
    private static final String[] INVIDIOUS_HOSTS_DEF = {
            "https://invidious.f5.si",
            "https://inv.nadeko.net",
            "https://yewtu.be"};

    /** host → backoff-until (same contract as COBALT_BACKOFF). */
    private static final java.util.Map<String, Long> YT_BACKOFF = new HashMap<>();

    private static List<String> ytOrder(String[] hosts) {
        List<String> all = new ArrayList<>();
        for (String h : hosts) all.add(h);
        java.util.Collections.sort(all, (a, b) -> Long.compare(
                ytBackoff(a), ytBackoff(b)));
        return all;
    }

    private static long ytBackoff(String host) {
        synchronized (YT_BACKOFF) {
            Long t = YT_BACKOFF.get(host);
            return t == null ? 0L : t;
        }
    }

    private static void ytCool(String host) {
        synchronized (YT_BACKOFF) {
            long prev = ytBackoff(host);
            long now = System.currentTimeMillis();
            YT_BACKOFF.put(host, Math.min(Math.max(prev, now) + 3 * 60_000L, now + 10 * 60_000L));
        }
    }

    /** "720p" → 720, "LBRY" → 1080 (odysee streams are typically 1080-class). */
    private static int ytHeight(String quality) {
        if (quality == null) return 0;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(\\d{3,4})").matcher(quality);
        if (m.find()) return Integer.parseInt(m.group(1));
        return quality.toLowerCase().contains("lbry") ? 1080 : 0;
    }

    private static String pipedUrl(JSONObject j) {
        return j.optString("url", "");
    }

    /** One Piped host: parse muxed mp4 (video+audio in one file) + best audio. */
    private static VideoInfo pipedResolve(String vid, String host) throws Exception {
        String body = HttpUtil.getString(host + "/streams/" + vid, uaDesktop());
        JSONObject j = new JSONObject(body);
        JSONArray vs = j.optJSONArray("videoStreams");
        String bestUrl = null, bestQ = "";
        int bestH = 0;
        if (vs != null) {
            for (int i = 0; i < vs.length(); i++) {
                JSONObject v = vs.optJSONObject(i);
                if (v == null) continue;
                if (v.optBoolean("videoOnly", false)) continue; // DASH — no audio track
                String mime = v.optString("mimeType", "");
                String u = pipedUrl(v);
                if (isBlank(u) || u.contains(".m3u8")) continue;
                int h = ytHeight(v.optString("quality", ""));
                // muxed mp4 first; a direct LBRY mp4 is equally complete
                boolean mp4 = mime.contains("video/mp4");
                if (!mp4 && !u.contains("odycdn.com")) continue;
                if (h >= bestH) { bestH = h; bestQ = v.optString("quality", ""); bestUrl = u; }
            }
        }
        JSONArray as = j.optJSONArray("audioStreams");
        String audio = null;
        long aBit = 0;
        if (as != null) {
            for (int i = 0; i < as.length(); i++) {
                JSONObject a = as.optJSONObject(i);
                if (a == null) continue;
                String u = pipedUrl(a);
                String mime = a.optString("mimeType", "");
                if (isBlank(u)) continue;
                if (!mime.contains("mp4") && !mime.contains("m4a")) continue;
                long b = a.optLong("bitrate", 0);
                if (b >= aBit) { aBit = b; audio = u; }
            }
        }
        if (isBlank(bestUrl) && isBlank(audio))
            throw new Exception("يوتيوب: مفيش نسخة قابلة للتحميل من المثيل");
        VideoInfo vi = new VideoInfo(isBlank(bestUrl) ? audio : bestUrl,
                j.optString("title", ""), null, j.optString("thumbnailUrl", ""));
        if (!isBlank(bestUrl)) {
            vi.audioUrl = audio;
        } else {
            vi.kind = "audio";
        }
        return vi;
    }

    /** One Invidious host: formatStreams = muxed (itag 18/22 …). */
    private static VideoInfo invidiousResolve(String vid, String host) throws Exception {
        String body = HttpUtil.getString(host + "/api/v1/videos/" + vid, uaDesktop());
        JSONObject j = new JSONObject(body);
        if (j.optJSONArray("formatStreams") == null && j.optJSONArray("adaptiveFormats") == null)
            throw new Exception("يوتيوب: الرد بدون تنسيقات — محجوب");
        JSONArray fs = j.optJSONArray("formatStreams");
        String bestUrl = null, bestQ = "";
        int bestH = 0;
        if (fs != null) {
            for (int i = 0; i < fs.length(); i++) {
                JSONObject f = fs.optJSONObject(i);
                if (f == null) continue;
                String u = f.optString("url", "");
                if (isBlank(u)) continue;
                if (u.contains("videoplayback") && !u.contains("local=true")) u += "&local=true";
                int h = ytHeight(f.optString("resolution", ""));
                if (h >= bestH) { bestH = h; bestQ = f.optString("resolution", ""); bestUrl = u; }
            }
        }
        JSONArray af = j.optJSONArray("adaptiveFormats");
        String audio = null;
        long aBit = 0;
        if (af != null) {
            for (int i = 0; i < af.length(); i++) {
                JSONObject a = af.optJSONObject(i);
                if (a == null) continue;
                String type = a.optString("type", "");
                String u = a.optString("url", "");
                if (isBlank(u) || !type.contains("audio/mp4")) continue;
                if (u.contains("videoplayback") && !u.contains("local=true")) u += "&local=true";
                long b = a.optLong("bitrate", 0);
                if (b >= aBit) { aBit = b; audio = u; }
            }
        }
        if (isBlank(bestUrl) && isBlank(audio))
            throw new Exception("يوتيوب: مفيش نسخة مدمجة متاحة");
        String thumb = "";
        JSONArray th = j.optJSONArray("videoThumbnails");
        if (th != null && th.length() > 0) thumb = th.optJSONObject(0).optString("url", "");
        VideoInfo vi = new VideoInfo(isBlank(bestUrl) ? audio : bestUrl,
                j.optString("title", ""), null, thumb);
        if (!isBlank(bestUrl)) vi.audioUrl = audio; else vi.kind = "audio";
        return vi;
    }

    static VideoInfo youtube(String url, Context ctx) throws Exception {
        String vid = LinkDetector.youtubeId(url);
        if (vid == null) throw new Exception("يوتيوب: رابط غير مفهوم");
        List<Backend> chain = new ArrayList<>();
        for (String h : pipedHosts()) {
            final String host = h;
            chain.add(new Backend("piped:" + h, () -> pipedResolve(vid, host)));
        }
        for (String h : invidiousHosts()) {
            final String host = h;
            chain.add(new Backend("inv:" + h, () -> invidiousResolve(vid, host)));
        }
        return runChain(ctx, "youtube", chain.toArray(new Backend[0]));
    }

    /** Muxed renditions best-first — the quality picker feeds on this. */
    static List<Variant> youtubeVariants(String url) throws Exception {
        String vid = LinkDetector.youtubeId(url);
        if (vid == null) throw new Exception("يوتيوب: رابط غير مفهوم");
        Exception last = new Exception("بدون مثيل حي");
        for (String host : ytOrder(pipedHosts())) {
            try {
                String body = HttpUtil.getString(host + "/streams/" + vid, uaDesktop());
                JSONObject j = new JSONObject(body);
                JSONArray vs = j.optJSONArray("videoStreams");
                List<Variant> out = new ArrayList<>();
                if (vs != null) {
                    for (int i = 0; i < vs.length(); i++) {
                        JSONObject v = vs.optJSONObject(i);
                        if (v == null || v.optBoolean("videoOnly", false)) continue;
                        String u = pipedUrl(v);
                        if (isBlank(u) || u.contains(".m3u8")) continue;
                        if (!v.optString("mimeType", "").contains("video/mp4")
                                && !u.contains("odycdn.com")) continue;
                        String q = v.optString("quality", "فيديو");
                        out.add(new Variant(u, "YouTube " + q, 0));
                    }
                }
                if (!out.isEmpty()) {
                    out.sort((a, b) -> Integer.compare(ytHeight(b.label), ytHeight(a.label)));
                    return out;
                }
                throw new Exception("بدون نسخ مدمجة");
            } catch (Exception e) {
                last = e;
                ytCool(host);
            }
        }
        throw last;
    }

    /**
     * v6.2 audio quality: asks a cobalt instance for the post's sound track
     * re-encoded as MP3 at the chosen bitrate (128/192/320) — used before the
     * platform's own audio track in the audio-only flow.
     */
    public static String cobaltAudio(String pageUrl, int bitrate) throws Exception {
        Exception last = new Exception("بدون سيرفر وسيط");
        for (String host : cobaltOrder()) {
            try {
                Map<String, String> h = new HashMap<>();
                h.put("Accept", "application/json");
                h.put("Content-Type", "application/json");
                String body = HttpUtil.postForm(host, uaDesktop(), h,
                        "{\"url\":" + JSONObject.quote(pageUrl)
                                + ",\"downloadMode\":\"audio\",\"audioFormat\":\"mp3\""
                                + ",\"audioBitrate\":\"" + bitrate + "\"}");
                JSONObject j = new JSONObject(body);
                String st = j.optString("status", "");
                if ("tunnel".equals(st) || "redirect".equals(st)) {
                    String u = j.optString("url", "");
                    if (isBlank(u)) throw new Exception("سيرفر بدون رابط");
                    if (u.startsWith("/")) u = host + u.substring(1);
                    synchronized (COBALT_BACKOFF) { COBALT_BACKOFF.remove(host); }
                    return u;
                }
                JSONObject err = j.optJSONObject("error");
                throw new Exception("سيرفر وسيط: " + (err == null ? st : err.optString("code", st)));
            } catch (Exception e) {
                last = e;
                synchronized (COBALT_BACKOFF) {
                    long prev = cobaltBackoff(host);
                    long now = System.currentTimeMillis();
                    COBALT_BACKOFF.put(host, Math.min(
                            Math.max(prev, now) + 5 * 60_000L, now + 10 * 60_000L));
                }
            }
        }
        throw last;
    }

    /**
     * Runs backends in order; fails over. Anti-blocking: the last-good backend
     * still goes first, but consecutive no-memory runs round-robin the start so
     * one source never eats every request, backends that answered 403/429 rest
     * for a while, and every attempt is paced.
     */
    private static VideoInfo runChain(Context ctx, String key, Backend... chain) throws Exception {
        SharedPreferences sp = ctx == null ? null
                : ctx.getSharedPreferences(OverlayService.PREFS, Context.MODE_PRIVATE);
        String good = sp == null ? null : sp.getString("good_" + key, null);
        String banned;
        synchronized (BANNED) { banned = BANNED.get(key); }
        List<Backend> order = new ArrayList<>();
        if (good != null && !good.equals(banned)) {
            for (Backend b : chain) if (b.name.equals(good)) { order.add(b); break; }
        }
        // round-robin start for the non-favoured rest
        int rr;
        synchronized (RR) {
            rr = RR.containsKey(key) ? RR.get(key) : 0;
            RR.put(key, rr + 1);
        }
        for (int i = 0; i < chain.length; i++) {
            Backend b = chain[(i + rr) % chain.length];
            if (order.contains(b) || b.name.equals(banned)) continue;
            order.add(b);
        }
        // cooled backends go to the tail instead of being dropped entirely
        for (int i = 0; i < order.size(); i++) {
            if (isCooling(order.get(i).name) && order.size() > 1) {
                Backend moved = order.remove(i);
                order.add(moved);
                i--;
            }
        }
        if (order.isEmpty()) { // every backend banned — try them all anyway
            order.addAll(java.util.Arrays.asList(chain));
        }

        StringBuilder errs = new StringBuilder();
        for (Backend b : order) {
            waitPace(key);
            try {
                VideoInfo v = b.step.run();
                if (v == null || isBlank(v.url)) throw new Exception("رابط فاضي");
                v.backend = b.name;
                noteSuccess(key);
                bumpStat(sp, key, STAT_OK);
                if (sp != null) sp.edit().putString("good_" + key, b.name).apply();
                return v;
            } catch (Exception e) {
                String m = e.getMessage() == null ? "?" : e.getMessage();
                errs.append(b.name).append(':').append(shorten(m)).append(' ');
                coolIfRateLimited(b.name, m);
                bumpStat(sp, key, m.contains("403") || m.contains("429") ? STAT_BLK : STAT_FAIL);
                if (m.contains("403") || m.contains("429")) noteBlock(key);
                // pacing: tiny pause between backends looks less bot-like to IG
                try { Thread.sleep(250); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
            }
        }
        // everything failed this time — forget the stale last-good
        if (sp != null) sp.edit().remove("good_" + key).apply();
        throw new Exception("فشل الاستخراج، جرب تاني أو غير الشبكة [" + errs.toString().trim() + "]");
    }

    private static String shorten(String s) {
        if (s == null) return "?";
        s = s.replace('\n', ' ').trim();
        return s.length() > 42 ? s.substring(0, 42) + "…" : s;
    }

    // ============================ TikTok ============================

    static VideoInfo tikTok(String url, Context ctx) throws Exception {
        final String full = normalizeTikTok(url);
        return runChain(ctx, "tiktok",
                // direct TikTok page (WAF challenge solved natively — yt-dlp method)
                new Backend("tt-web", () -> tikTokViaWeb(full)),
                new Backend("tikwm", () -> tikTokViaTikwm(full)),
                new Backend("tikwm-2", () -> { Thread.sleep(1200); return tikTokViaTikwm(full); }),
                new Backend("tt-web-2", () -> { Thread.sleep(2500); return tikTokViaWeb(full); }));
    }

    /** Short links (vm.tiktok.com, /t/...) — follow the redirect to the full one. */
    private static String normalizeTikTok(String url) {
        if (LinkDetector.tikTokVideoId(url) != null) return url;
        try {
            HttpUtil.FetchResult r = HttpUtil.get(url.startsWith("http") ? url : "https://" + url, HttpUtil.UA_MOBILE);
            if (r != null && r.finalUrl != null && LinkDetector.tikTokVideoId(r.finalUrl) != null) return r.finalUrl;
        } catch (Exception ignored) {}
        return url;
    }

    /** tikwm body cache — the free API rate-limits per IP, don't call it twice. */
    private static final Map<String, Object[]> TIKWM_CACHE = new HashMap<>();

    private static JSONObject tikwmData(String url) throws Exception {
        Object[] cached = TIKWM_CACHE.get(url);
        if (cached != null && System.currentTimeMillis() - (Long) cached[0] < 45_000) {
            return (JSONObject) cached[1];
        }
        JSONObject d = tikwmDataFrom(url, tikwmBase());
        TIKWM_CACHE.put(url, new Object[]{System.currentTimeMillis(), d});
        return d;
    }

    /**
     * tikwm with two mirrors (www / api) and one automatic retry when the free
     * tier's 1 request/second limit fires — the panel probe + download used to
     * trip it back-to-back.
     */
    private static JSONObject tikwmDataFrom(String url, String base) throws Exception {
        Exception last = new Exception("tikwm فشل");
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                String api = base + "?url=" + URLEncoder.encode(url, "UTF-8") + "&hd=1";
                String body = HttpUtil.getString(api, HttpUtil.UA_MOBILE);
                JSONObject o = new JSONObject(body);
                int code = o.optInt("code", -1);
                if (code != 0) {
                    String m = o.optString("msg", "فشل التحليل");
                    if (m.contains("Free Api Limit") || m.toLowerCase().contains("limit")) {
                        if (attempt == 0) {
                            Thread.sleep(1300);
                            continue;
                        }
                        throw new Exception("rate-limit");
                    }
                    if (m.contains("Url parsing is failed")) {
                        throw new Exception("الرابط القصير غير صالح أو منتهي — انسخه من زر مشاركة تيك توك");
                    }
                    throw new Exception(m);
                }
                return o.getJSONObject("data");
            } catch (java.net.ConnectException | java.net.UnknownHostException ce) {
                last = ce;
                break; // host unreachable — caller switches mirror
            } catch (Exception e) {
                if (attempt == 1) throw e;
                last = e;
            }
        }
        if (base.contains("www.")) return tikwmDataFrom(url, tikwmBaseAlt());
        throw last;
    }

    /**
     * tikwm — WhatsApp-safe ladder verified byte-level: "play" (H.264/avc1)
     * → "wmplay" (H.264, watermarked) → "hdplay" (H.265/hvc1, WhatsApp-hostile).
     * Every candidate is sniffed; the first H.264 one wins.
     */
    private static VideoInfo tikTokViaTikwm(String url) throws Exception {
        JSONObject d = tikwmData(url);
        String title = d.optString("title", "");
        String thumb = d.optString("origin_cover", "");
        if (isBlank(thumb)) thumb = d.optString("cover", "");
        // v3.3: the sound track rides along with every TikTok post — direct MP3
        String music = cleanTikwmUrl(d.optString("music", ""));
        JSONObject mi = d.optJSONObject("music_info");
        String musicTitle = mi == null ? "" : mi.optString("title", "");
        // Photo posts (photomode): download the images, not the music file.
        JSONArray images = d.optJSONArray("images");
        if (images != null && images.length() > 0) {
            String first = cleanTikwmUrl(images.optString(0));
            VideoInfo vi = new VideoInfo(first, title, "https://www.tiktok.com/", thumb);
            vi.kind = "image";
            vi.audioUrl = music;
            vi.audioTitle = musicTitle;
            for (int i = 1; i < images.length(); i++) vi.addExtra(cleanTikwmUrl(images.optString(i)));
            return vi;
        }
        String[] cands = nowmPref
                ? new String[]{
                        cleanTikwmUrl(d.optString("play", "")),   // H.264, no watermark
                        cleanTikwmUrl(d.optString("wmplay", "")), // H.264, watermarked
                        cleanTikwmUrl(d.optString("hdplay", ""))  // H.265 — WhatsApp-hostile
                }
                : new String[]{
                        cleanTikwmUrl(d.optString("wmplay", "")), // user wants the watermark
                        cleanTikwmUrl(d.optString("play", "")),
                        cleanTikwmUrl(d.optString("hdplay", ""))
                };
        // music-only posts point at the ies-music host with no video track
        if (cands[0].contains("ies-music") || cands[0].contains("/music/")) {
            VideoInfo vi = new VideoInfo(cands[0], title, "https://www.tiktok.com/", thumb);
            vi.kind = "audio";
            return vi;
        }
        for (String u : cands) {
            if (!isBlank(u) && !sniffsHevc(u)) {
                VideoInfo vi = new VideoInfo(u, title, "https://www.tiktok.com/", thumb);
                vi.audioUrl = music;
                vi.audioTitle = musicTitle;
                return vi;
            }
        }
        for (String u : cands) {
            if (!isBlank(u)) {
                VideoInfo vi = new VideoInfo(u, title, "https://www.tiktok.com/", thumb);
                vi.audioUrl = music;
                vi.audioTitle = musicTitle;
                return vi;
            }
        }
        throw new Exception("لا يوجد رابط فيديو");
    }

    private static String cleanTikwmUrl(String u) {
        return isBlank(u) || !u.startsWith("/") ? u : tikwmHost() + u;
    }

    /**
     * Fetches the video page and returns the itemStruct from
     * __UNIVERSAL_DATA_FOR_REHYDRATION__ (cached — shared by the quality list).
     * TikTok guards the page behind a WAF proof-of-work challenge — solved
     * natively here the same way yt-dlp does, then the page is fetched again.
     */
    private static final Map<String, Object[]> TT_WEB_CACHE = new HashMap<>();

    private static JSONObject ttWebItem(String url) throws Exception {
        Object[] cached = TT_WEB_CACHE.get(url);
        if (cached != null && System.currentTimeMillis() - (Long) cached[0] < 60_000) {
            return (JSONObject) cached[1];
        }
        Exception last = new Exception("-");
        Map<String, String> h = ttBrowserHeaders();
        for (int attempt = 0; attempt < 2; attempt++) {
            HttpUtil.FetchResult r = getFollowHeaders(url, uaDesktop(), h);
            String html = r.text();
            JSONObject item = ttItemFromUniversal(html);
            if (item != null) {
                TT_WEB_CACHE.put(url, new Object[]{System.currentTimeMillis(), item});
                return item;
            }
            String cookie = solveTikTokChallenge(html);
            if (cookie == null) {
                last = new Exception(html.contains("Please wait")
                        ? "صفحة حماية بدون بيانات — تيك توك شدّد الأمان"
                        : "الصفحة بدون بيانات الفيديو");
                break;
            }
            h.put("cookie", cookie);
            last = new Exception("صفحة حماية — جارٍ إعادة المحاولة بالكوكي");
        }
        JSONObject legacy = ttItemFromLegacy(url);
        if (legacy != null) {
            TT_WEB_CACHE.put(url, new Object[]{System.currentTimeMillis(), legacy});
            return legacy;
        }
        throw last;
    }

    /** GET with redirect following + custom headers (TikTok page needs both). */
    private static HttpUtil.FetchResult getFollowHeaders(String url, String ua,
                                                         Map<String, String> headers) throws Exception {
        String current = url;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = HttpUtil.open(current, ua, 15000);
            c.setRequestProperty("Referer", "https://www.tiktok.com/");
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    c.setRequestProperty(e.getKey(), e.getValue());
                }
            }
            int code;
            try {
                code = c.getResponseCode();
            } catch (Exception e) {
                try { c.disconnect(); } catch (Exception ignored) {}
                throw new Exception("فشل الاتصال بالخادم");
            }
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new Exception("رد التوجيه بدون عنوان");
                current = new URL(new URL(current), loc).toString();
                if (current.contains("/login")) throw new Exception("تيك توك بيطلب تسجيل دخول للرابط ده");
                continue;
            }
            if (code != 200) {
                c.disconnect();
                throw new Exception("الخادم رد برمز HTTP " + code);
            }
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            c.disconnect();
            return new HttpUtil.FetchResult(bos.toByteArray(), current);
        }
        throw new Exception("عدد كبير من عمليات إعادة التوجيه");
    }

    private static Map<String, String> ttBrowserHeaders() {
        Map<String, String> h = new HashMap<>();
        h.put("accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
        h.put("accept-language", "en-US,en;q=0.9");
        h.put("sec-fetch-dest", "document");
        h.put("sec-fetch-mode", "navigate");
        h.put("sec-fetch-site", "none");
        h.put("sec-fetch-user", "?1");
        h.put("upgrade-insecure-requests", "1");
        return h;
    }

    private static JSONObject ttItemFromUniversal(String html) {
        Matcher m = P_TT_UNIVERSAL.matcher(html);
        if (!m.find()) return null;
        try {
            JSONObject root = new JSONObject(m.group(1));
            JSONObject scope = root.optJSONObject("__DEFAULT_SCOPE__");
            JSONObject detail = scope == null ? null : scope.optJSONObject("webapp.video-detail");
            if (detail == null) return null;
            JSONObject info = detail.optJSONObject("itemInfo");
            return info == null ? null : info.optJSONObject("itemStruct");
        } catch (Exception e) {
            return null;
        }
    }

    /** Old-style pages: raw playAddr / SIGI_STATE regexes, no rehydration JSON. */
    private static JSONObject ttItemFromLegacy(String url) {
        try {
            String html = HttpUtil.getString(url, HttpUtil.UA_MOBILE);
            for (Pattern p : new Pattern[]{P_TT_PLAYADDR, P_TT_PLAY_BLOCK, P_TT_DOWNLOADADDR}) {
                Matcher m = p.matcher(html);
                if (m.find()) {
                    String u = unescapeJson(m.group(1));
                    if (!isBlank(u)) {
                        JSONObject v = new JSONObject();
                        v.put("playAddr", u);
                        Matcher cm = P_TT_ORIGCOVER_WEB.matcher(html);
                        if (cm.find()) v.put("originCover", unescapeJson(cm.group(1)));
                        return v;
                    }
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    /**
     * Solves TikTok's WAF proof-of-work natively (yt-dlp method): div#cs class
     * holds base64 {v:{a:base_hash,c:expected_digest}} — find N in 0..1e6 with
     * sha256(base||N) == digest, return the _wafchallengeid cookie.
     */
    private static String solveTikTokChallenge(String html) {
        try {
            Matcher cs = Pattern.compile("<div[^>]+id=\"cs\"[^>]+class=\"([^\"]+)\"").matcher(html);
            if (!cs.find()) return null;
            String b64 = cs.group(1).trim().replace('-', '+').replace('_', '/');
            while (b64.length() % 4 != 0) b64 += "=";
            JSONObject challenge = new JSONObject(new String(
                    android.util.Base64.decode(b64, android.util.Base64.DEFAULT), "UTF-8"));
            JSONObject v = challenge.optJSONObject("v");
            if (v == null) return null;
            byte[] expected = android.util.Base64.decode(v.optString("c", ""), android.util.Base64.DEFAULT);
            byte[] baseHash = android.util.Base64.decode(v.optString("a", ""), android.util.Base64.DEFAULT);
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            String found = null;
            for (int i = 0; i <= 1_000_000; i++) {
                md.update(baseHash);
                byte[] dg = md.digest(String.valueOf(i).getBytes("UTF-8"));
                if (java.util.Arrays.equals(dg, expected)) {
                    found = String.valueOf(i);
                    break;
                }
            }
            if (found == null) return null;
            challenge.put("d", android.util.Base64.encodeToString(
                    found.getBytes("UTF-8"), android.util.Base64.NO_WRAP));
            String value = android.util.Base64.encodeToString(
                    challenge.toString().getBytes("UTF-8"), android.util.Base64.NO_WRAP);
            Matcher wci = Pattern.compile("<div[^>]+id=\"wci\"[^>]+class=\"([^\"]+)\"").matcher(html);
            String name = wci.find() ? wci.group(1) : "_wafchallengeid";
            String cookie = name + "=" + value;
            Matcher rci = Pattern.compile("<div[^>]+id=\"rci\"[^>]+class=\"([^\"]+)\"").matcher(html);
            Matcher rs = Pattern.compile("<div[^>]+id=\"rs\"[^>]+class=\"([^\"]+)\"").matcher(html);
            if (rci.find() && rs.find()) cookie += "; " + rci.group(1) + "=" + rs.group(1);
            return cookie;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Direct TikTok page path — the publisher's "disable download" flag does
     * not apply to playAddr. Selection ladder (WhatsApp-safe): h264-marked
     * bitrateInfo variant → playAddr → variant without h265 markers →
     * downloadAddr → any variant — every candidate codec-sniffed.
     */
    private static VideoInfo tikTokViaWeb(String url) throws Exception {
        JSONObject item = ttWebItem(url);
        JSONObject video = item.optJSONObject("video");
        if (video == null) {
            // photomode post — grab the images straight from the page JSON
            JSONObject ip = item.optJSONObject("imagePost");
            if (ip != null) {
                VideoInfo vi = ttImagePost(ip, item.optString("desc", ""));
                if (vi != null) return vi;
            }
            throw new Exception("المنشور صور متتابعة بدون فيديو");
        }
        List<String> cands = ttWebCandidates(video);
        if (cands.isEmpty()) throw new Exception("بدون رابط تشغيل");
        String thumb = video.optString("originCover", "");
        if (isBlank(thumb)) thumb = video.optString("cover", "");
        for (String u : cands) {
            if (!sniffsHevc(u)) {
                return new VideoInfo(u, item.optString("desc", ""), "https://www.tiktok.com/", thumb);
            }
        }
        // everything sniffs HEVC — hand over the best candidate anyway
        return new VideoInfo(cands.get(0), item.optString("desc", ""), "https://www.tiktok.com/", thumb);
    }

    /** Photo post from web itemStruct: imagePost.images[].imageData.image_urls. */
    private static VideoInfo ttImagePost(JSONObject ip, String title) {
        JSONArray images = ip.optJSONArray("images");
        if (images == null || images.length() == 0) return null;
        String first = null;
        VideoInfo vi = null;
        for (int i = 0; i < images.length(); i++) {
            JSONObject im = images.optJSONObject(i);
            if (im == null) continue;
            JSONObject id = im.optJSONObject("imageData");
            JSONObject urls = id == null ? null : id.optJSONObject("image_urls");
            JSONArray list = urls == null ? null : urls.optJSONArray("expirable_list");
            if (list == null || list.length() == 0) list = urls == null ? null : urls.optJSONArray("url_list");
            if (list == null || list.length() == 0) continue;
            String u = list.optString(0);
            if (isBlank(u)) continue;
            if (vi == null) {
                vi = new VideoInfo(u, title, "https://www.tiktok.com/", u);
                vi.kind = "image";
                first = u;
            } else {
                vi.addExtra(u);
            }
        }
        return vi;
    }

    /** Ordered WhatsApp-safe candidate list from a web itemStruct video object. */
    private static List<String> ttWebCandidates(JSONObject video) {
        String h264 = null;
        int h264B = -1;
        String noH265 = null;
        int noH265B = -1;
        String any = null;
        int anyB = -1;
        JSONArray rates = video.optJSONArray("bitrateInfo");
        if (rates != null) {
            for (int i = 0; i < rates.length(); i++) {
                JSONObject r = rates.optJSONObject(i);
                if (r == null) continue;
                JSONObject pa = r.optJSONObject("PlayAddr");
                JSONArray ul = pa == null ? null : pa.optJSONArray("UrlList");
                if (ul == null || ul.length() == 0) continue;
                String u = ul.optString(0);
                int br = r.optInt("Bitrate", 0);
                String key = (r.optString("GEAR_NAME", "") + " " + u).toLowerCase();
                boolean hevc = key.contains("h265") || key.contains("bytevc")
                        || key.contains("hevc") || key.contains("hvc");
                if (br > anyB) { any = u; anyB = br; }
                if (!hevc && br > noH265B) { noH265 = u; noH265B = br; }
                if (!hevc && key.contains("h264") && br > h264B) { h264 = u; h264B = br; }
            }
        }
        List<String> cands = new ArrayList<>();
        if (!isBlank(h264)) cands.add(h264);
        String pa = video.optString("playAddr", "");
        if (!isBlank(pa) && !cands.contains(pa)) cands.add(pa);
        if (!isBlank(noH265) && !cands.contains(noH265)) cands.add(noH265);
        String da = video.optString("downloadAddr", "");
        if (!isBlank(da) && !cands.contains(da)) cands.add(da);
        if (!isBlank(any) && !cands.contains(any)) cands.add(any);
        return cands;
    }

    /** Multiple H.264 renditions: web bitrateInfo list, tikwm fallback. */
    static List<Variant> tikTokVariants(String url) throws Exception {
        List<Variant> out = new ArrayList<>();
        String full = normalizeTikTok(url);
        LinkedHashMap<String, Variant> byHeight = new LinkedHashMap<>();
        try {
            JSONObject item = ttWebItem(full);
            JSONObject video = item.optJSONObject("video");
            JSONArray rates = video == null ? null : video.optJSONArray("bitrateInfo");
            if (rates != null) {
                for (int i = 0; i < rates.length(); i++) {
                    JSONObject r = rates.optJSONObject(i);
                    if (r == null) continue;
                    JSONObject pa = r.optJSONObject("PlayAddr");
                    JSONArray ul = pa == null ? null : pa.optJSONArray("UrlList");
                    if (ul == null || ul.length() == 0) continue;
                    String u = ul.optString(0);
                    String gear = r.optString("GEAR_NAME", "").toLowerCase();
                    boolean hevc = gear.contains("h265") || gear.contains("bytevc")
                            || gear.contains("hevc") || gear.contains("hvc");
                    if (hevc) continue; // WhatsApp-hostile — keep the list safe
                    int br = r.optInt("Bitrate", 0);
                    Matcher hm = Pattern.compile("(\\d+)p").matcher(gear);
                    String label = hm.find() ? hm.group(1) + "p" : "جودة " + (i + 1);
                    Variant prev = byHeight.get(label);
                    if (prev == null || br > 0) {
                        byHeight.put(label, new Variant(u, label, pa.optLong("DataSize", 0)));
                    }
                }
            }
        } catch (Exception ignored) {}
        for (Variant v : byHeight.values()) out.add(v);
        if (out.size() < 2) {
            try {
                JSONObject d = tikwmData(full);
                String play = cleanTikwmUrl(d.optString("play", ""));
                String wm = cleanTikwmUrl(d.optString("wmplay", ""));
                // photo posts have no video renditions — play points at the music file
                boolean photoPost = d.optJSONArray("images") != null && d.optJSONArray("images").length() > 0;
                if (!photoPost && !isBlank(play) && !play.contains("ies-music")
                        && !urlsContain(out, play) && !sniffsHevc(play)) {
                    out.add(new Variant(play, "بدون علامة مائية", d.optLong("size", 0)));
                }
                if (!photoPost && !isBlank(wm) && !wm.contains("ies-music")
                        && !urlsContain(out, wm) && !sniffsHevc(wm)) {
                    out.add(new Variant(wm, "بعلامة مائية", 0));
                }
            } catch (Exception ignored) {}
        }
        if (out.isEmpty()) throw new Exception("لا يوجد جودات متاحة");
        return out;
    }

    private static boolean urlsContain(List<Variant> list, String url) {
        for (Variant v : list) if (v.url.equals(url)) return true;
        return false;
    }

    // ============================ Twitter/X ============================

    static VideoInfo twitter(String url, Context ctx) throws Exception {
        final String id = LinkDetector.twitterStatusId(url);
        if (id == null) throw new Exception("تويتر: لم أجد رقم المنشور في الرابط");
        return runChain(ctx, "twitter",
                new Backend("fx", () -> twitterViaFx(id)),
                new Backend("vx", () -> twitterViaVx(id)),
                new Backend("fx-wait", () -> {
                    // fxtwitter 404s brand-new tweets for a few seconds — wait and retry
                    Thread.sleep(4000);
                    return twitterViaFx(id);
                }),
                new Backend("x-guest", () -> twitterViaGuestGraphql(id)),
                new Backend("synd", () -> twitterViaSyndication(id)),
                new Backend("x-bot", () -> twitterViaBotOg(url)));
    }

    private static VideoInfo twitterViaFx(String id) throws Exception {
        String body;
        try {
            body = HttpUtil.getString("https://api.fxtwitter.com/status/" + id, HttpUtil.UA_MOBILE);
        } catch (Exception e) {
            String m = e.getMessage() == null ? "" : e.getMessage();
            if (m.contains("404")) throw new Exception("المنشور غير موجود أو لسه طازة");
            throw e;
        }
        JSONObject t = new JSONObject(body).getJSONObject("tweet");
        String text = t.optString("text", "");
        JSONObject media = t.optJSONObject("media");
        if (media == null) throw new Exception("المنشور بدون ميديا");
        VideoInfo v = pickFxMedia(media, text);
        if (v == null) throw new Exception("المنشور بدون فيديو");
        return v;
    }

    private static VideoInfo pickFxMedia(JSONObject media, String text) throws Exception {
        JSONArray vids = media.optJSONArray("videos");
        if (vids != null && vids.length() > 0) {
            JSONObject v = vids.getJSONObject(0);
            String thumb = v.optString("thumbnail_url", v.optString("thumbnail", ""));
            String u = pickVideo(v.optString("url", ""), v.optJSONArray("variants"));
            if (u != null) return new VideoInfo(u, text, "https://twitter.com/", thumb);
        }
        JSONArray all = media.optJSONArray("all");
        if (all != null) {
            for (int i = 0; i < all.length(); i++) {
                JSONObject m = all.getJSONObject(i);
                if ("video".equals(m.optString("type"))) {
                    String thumb = m.optString("thumbnail_url", m.optString("thumbnail", ""));
                    String u = pickVideo(m.optString("url", ""), m.optJSONArray("variants"));
                    if (u != null) return new VideoInfo(u, text, "https://twitter.com/", thumb);
                }
            }
        }
        JSONArray imgs = media.optJSONArray("images");
        if (imgs != null && imgs.length() > 0) {
            String u = imgs.getJSONObject(0).optString("url", "");
            if (!isBlank(u)) {
                VideoInfo vi = new VideoInfo(u, text, "https://twitter.com/", u);
                vi.kind = "image";
                return vi;
            }
        }
        return null;
    }

    private static VideoInfo twitterViaVx(String id) throws Exception {
        String body = HttpUtil.getString("https://api.vxtwitter.com/Twitter/status/" + id, HttpUtil.UA_MOBILE);
        JSONObject t = new JSONObject(body);
        String thumb = t.optString("thumbnail", "");
        JSONArray me = t.optJSONArray("mediaExtended");
        if (me != null) {
            for (int i = 0; i < me.length(); i++) {
                JSONObject m = me.getJSONObject(i);
                String mThumb = m.optString("thumbnail", thumb);
                String u = m.optString("videoURL", m.optString("url", ""));
                if (!isBlank(u)) return new VideoInfo(u, t.optString("text", ""), "https://twitter.com/", mThumb);
            }
        }
        JSONArray mediaAll = t.optJSONObject("media") == null ? null
                : t.getJSONObject("media").optJSONArray("all");
        if (mediaAll != null) {
            for (int i = 0; i < mediaAll.length(); i++) {
                JSONObject m = mediaAll.optJSONObject(i);
                if (m == null) continue;
                String mThumb = m.optString("thumbnail", thumb);
                if ("video".equals(m.optString("type"))) {
                    JSONObject mv = m.optJSONObject("video");
                    JSONArray vs = mv == null ? null : mv.optJSONArray("videos");
                    if (vs != null && vs.length() > 0) {
                        String u = vs.getJSONObject(0).optString("url", "");
                        if (!isBlank(u)) return new VideoInfo(u, t.optString("text", ""), "https://twitter.com/", mThumb);
                    }
                } else if ("photo".equals(m.optString("type")) && !isBlank(m.optString("url", ""))) {
                    return new VideoInfo(m.optString("url", ""), t.optString("text", ""), "https://twitter.com/", mThumb);
                }
            }
        }
        throw new Exception("رد بدون فيديو");
    }

    /**
     * X's own API: public web bearer → guest token → TweetDetail graphql.
     * Works for normal public tweets even when third-party mirrors are down.
     * Sensitive-media tweets come back as a blurred tombstone for guests —
     * detected and reported clearly (fx/vx handle those instead).
     */
    /** Guest token cache — one activation serves ~20min of graphql calls. */
    private static volatile String guestToken = null;
    private static volatile long guestTokenTs = 0;

    private static String acquireGuestToken() throws Exception {
        String gt = guestToken;
        if (gt != null && System.currentTimeMillis() - guestTokenTs < 20 * 60_000) return gt;
        Map<String, String> h = new HashMap<>();
        h.put("authorization", xBearer());
        h.put("x-twitter-active-user", "yes");
        h.put("x-twitter-client-language", "en");
        h.put("accept-language", "en");
        String resp;
        try {
            resp = HttpUtil.postForm("https://api.x.com/1.1/guest/activate.json", uaDesktop(), h, "");
        } catch (Exception e) {
            throw new Exception("تعذر فتح جلسة ضيف");
        }
        gt = new JSONObject(resp).optString("guest_token", "");
        if (isBlank(gt)) throw new Exception("جلسة ضيف فاضية");
        guestToken = gt;
        guestTokenTs = System.currentTimeMillis();
        return gt;
    }

    private static VideoInfo twitterViaGuestGraphql(String id) throws Exception {
        Map<String, String> h = new HashMap<>();
        h.put("authorization", xBearer());
        h.put("x-twitter-active-user", "yes");
        h.put("x-twitter-client-language", "en");
        h.put("accept-language", "en");
        String gt = acquireGuestToken();
        h.put("x-guest-token", gt);

        String variables = "{\"focalTweetId\":\"" + id + "\",\"with_rux_injections\":false,"
                + "\"rankingMode\":\"Relevance\",\"includePromotedContent\":true,"
                + "\"withCommunity\":true,\"withQuickPromoteEligibilityTweetFields\":true,"
                + "\"withBirdwatchNotes\":true,\"withVoice\":true}";
        String features = "{\"rweb_tipjar_consumption_enabled\":true,"
                + "\"responsive_web_graphql_exclude_directive_enabled\":true,"
                + "\"verified_phone_label_enabled\":false,"
                + "\"creator_subscriptions_tweet_preview_api_enabled\":true,"
                + "\"responsive_web_graphql_timeline_navigation_enabled\":true,"
                + "\"responsive_web_graphql_skip_user_profile_image_extensions_enabled\":false,"
                + "\"communities_web_enable_tweet_community_results_fetch\":true,"
                + "\"c9s_tweet_anatomy_moderator_badge_enabled\":true,"
                + "\"articles_premiere_tweet_enabled\":true,"
                + "\"tweet_awards_web_tipping_enabled\":false,"
                + "\"responsive_web_edit_tweet_api_enabled\":true,"
                + "\"graphql_is_translatable_rweb_tweet_is_translatable_enabled\":true,"
                + "\"view_counts_everywhere_api_enabled\":true,"
                + "\"longform_notetweets_consumption_enabled\":true,"
                + "\"responsive_web_twitter_article_tweet_consumption_enabled\":true,"
                + "\"longform_notetweets_rich_text_read_enabled\":true,"
                + "\"longform_notetweets_inline_media_enabled\":true,"
                + "\"profile_label_improvements_pcf_label_in_post_enabled\":true,"
                + "\"rweb_video_screen_enabled\":true,\"rweb_video_tab_enabled\":true,"
                + "\"premium_content_api_read_enabled\":false,"
                + "\"freedom_of_speech_not_reach_fetch_enabled\":true,"
                + "\"standardized_nudges_misinfo\":true,"
                + "\"tweet_with_visibility_results_prefer_gql_limited_actions_policy_enabled\":true}";
        String toggles = "{\"articleRichContentToggle\":1}";
        String q = "variables=" + URLEncoder.encode(variables, "UTF-8")
                + "&features=" + URLEncoder.encode(features, "UTF-8")
                + "&fieldToggles=" + URLEncoder.encode(toggles, "UTF-8");
        String body;
        try {
            body = fetchWithHeaders(
                    "https://api.x.com/graphql/4Siu98E55GquhG52zHdY5w/TweetDetail?" + q, uaDesktop(), h);
        } catch (Exception e) {
            String m = e.getMessage() == null ? "" : e.getMessage();
            if (m.contains("401") || m.contains("403")) guestToken = null; // token died — refresh next time
            throw e;
        }
        if (body.contains("TweetTombstone")) throw new Exception("محتوى حساس — محجوب للجلسات بدون تسجيل");
        JSONObject j = new JSONObject(body);
        List<JSONObject> found = new ArrayList<>();
        collectMedia(j, found);
        for (JSONObject m : found) {
            JSONObject ee = m.optJSONObject("extended_entities");
            JSONArray media = ee == null ? null : ee.optJSONArray("media");
            if (media == null) continue;
            for (int i = 0; i < media.length(); i++) {
                JSONObject mo = media.optJSONObject(i);
                if (mo == null || !"video".equals(mo.optString("type"))) continue;
                JSONObject vi = mo.optJSONObject("video_info");
                JSONArray variants = vi == null ? null : vi.optJSONArray("variants");
                String best = null;
                int bestB = -1;
                if (variants != null) {
                    for (int k = 0; k < variants.length(); k++) {
                        JSONObject v = variants.getJSONObject(k);
                        if (!"video/mp4".equals(v.optString("content_type", ""))) continue;
                        int br = v.optInt("bitrate", 0);
                        if (br > bestB) { best = v.optString("url", ""); bestB = br; }
                    }
                }
                if (!isBlank(best)) {
                    return new VideoInfo(best, m.optString("full_text", ""), "https://twitter.com/",
                            mo.optString("media_url_https", ""));
                }
            }
        }
        throw new Exception("الرد بدون ميديا");
    }

    /** Recursively collects objects that carry extended_entities (nesting-proof). */
    private static void collectMedia(JSONObject o, List<JSONObject> out) {
        if (o == null) return;
        JSONObject ee = o.optJSONObject("extended_entities");
        if (ee != null && ee.optJSONArray("media") != null && ee.optJSONArray("media").length() > 0) {
            out.add(o);
        }
        JSONArray names = o.names();
        if (names == null) return;
        for (int i = 0; i < names.length(); i++) {
            try {
                Object v = o.opt(names.getString(i));
                if (v instanceof JSONObject) collectMedia((JSONObject) v, out);
                else if (v instanceof JSONArray) {
                    JSONArray a = (JSONArray) v;
                    for (int k = 0; k < a.length(); k++) {
                        Object x = a.opt(k);
                        if (x instanceof JSONObject) collectMedia((JSONObject) x, out);
                    }
                }
            } catch (Exception ignored) {}
        }
    }

    /** X's own syndication CDN (public JSON used by embed widgets). */
    private static VideoInfo twitterViaSyndication(String id) throws Exception {
        JSONObject o = syndicationResult(id);
        JSONArray md = o.optJSONArray("mediaDetails");
        if (md == null) throw new Exception("بدون ميديا");
        String thumb = "";
        for (int i = 0; i < md.length(); i++) {
            JSONObject m = md.getJSONObject(i);
            if (isBlank(thumb)) thumb = m.optString("media_url_https", "");
            JSONObject vi = m.optJSONObject("video_info");
            JSONArray variants = vi == null ? null : vi.optJSONArray("variants");
            if (variants == null) continue;
            String best = null;
            int bestB = -1;
            for (int j = 0; j < variants.length(); j++) {
                JSONObject v = variants.getJSONObject(j);
                if (!"video/mp4".equals(v.optString("content_type", ""))) continue;
                int br = v.optInt("bitrate", 0);
                if (br > bestB) { best = v.optString("url", ""); bestB = br; }
            }
            if (!isBlank(best)) return new VideoInfo(best, o.optString("text", ""), "https://twitter.com/", thumb);
        }
        throw new Exception("بدون فيديو");
    }

    private static JSONObject syndicationResult(String id) throws Exception {
        // yt-dlp 2026 recipe: Googlebot UA + V8-computed token (token=a is dead)
        String token = syndToken(id);
        String body = HttpUtil.getString(
                "https://cdn.syndication.twimg.com/tweet-result?id=" + id
                        + "&token=" + token + "&lang=en", "Googlebot");
        JSONObject o = new JSONObject(body);
        if (o.has("error")) throw new Exception(o.optString("error", "رد خطأ"));
        return o;
    }

    /**
     * ((Number(twid) / 1e15) * Math.PI).toString(36).replace(/(0+|\.)/g, '')
     * — jsNumberToString below is a faithful port of V8's NumberToString
     * (round-half-even carry, machine-epsilon guard), matching yt-dlp.
     */
    private static String syndToken(String twid) {
        double v = (Double.parseDouble(twid) / 1e15) * Math.PI;
        String s = jsNumberToString(v, 36);
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '0' && c != '.') out.append(c);
        }
        return out.toString();
    }

    private static final String B36 = "0123456789abcdefghijklmnopqrstuvwxyz";

    private static String jsNumberToString(double val, int radix) {
        if (val == 0) return "0";
        boolean sign = val < 0;
        val = Math.abs(val);
        double fraction = val - Math.floor(val);
        double integer = Math.floor(val);
        double delta = Math.max(Double.MIN_VALUE, Math.ulp(val) / 2);
        List<Integer> result = new ArrayList<>();
        if (fraction >= delta) result.add(-2); // '.'
        while (fraction >= delta) {
            delta *= radix;
            double mul = fraction * radix;
            fraction = Math.floor(mul);
            double digit = mul - fraction;
            result.add((int) digit);
            boolean needsRounding = fraction > 0.5 || (fraction == 0.5 && (((int) digit) & 1) == 1);
            if (needsRounding && fraction + delta > 1) {
                boolean carried = false;
                for (int index = result.size() - 1; index >= 1; index--) {
                    int d = result.get(index);
                    if (d + 1 < radix) {
                        result.set(index, d + 1);
                        carried = true;
                        break;
                    }
                    result.remove(index);
                }
                if (!carried) integer += 1;
                break;
            }
        }
        long ip = (long) integer;
        result.add(0, (int) (ip % radix));
        ip /= radix;
        while (ip > 0) {
            result.add(0, (int) (ip % radix));
            ip /= radix;
        }
        if (sign) result.add(0, -1); // '-'
        StringBuilder sb = new StringBuilder(result.size());
        for (int d : result) {
            sb.append(d == -2 ? '.' : d == -1 ? '-' : B36.charAt(d));
        }
        return sb.toString();
    }

    /** Serves og meta tags to bot user agents on some networks. */
    private static VideoInfo twitterViaBotOg(String url) throws Exception {
        String html = HttpUtil.getString(url, "Twitterbot/1.0");
        String u = firstOgVideo(html);
        if (u == null) throw new Exception("بدون og:video");
        return new VideoInfo(u, "", "https://twitter.com/");
    }

    /** Quality list from the syndication JSON (mp4 variants, best first). */
    static List<Variant> twitterVariants(String url) throws Exception {
        String id = LinkDetector.twitterStatusId(url);
        if (id == null) throw new Exception("تويتر: لم أجد رقم المنشور");
        List<Variant> out = new ArrayList<>();
        try {
            JSONObject o = syndicationResult(id);
            JSONArray md = o.optJSONArray("mediaDetails");
            if (md != null && md.length() > 0) {
                JSONObject vi = md.getJSONObject(0).optJSONObject("video_info");
                JSONArray variants = vi == null ? null : vi.optJSONArray("variants");
                if (variants != null) {
                    List<long[]> ranked = new ArrayList<>(); // bitrate, index
                    Map<Integer, String> urls = new HashMap<>();
                    for (int j = 0; j < variants.length(); j++) {
                        JSONObject v = variants.getJSONObject(j);
                        if (!"video/mp4".equals(v.optString("content_type", ""))) continue;
                        ranked.add(new long[]{v.optInt("bitrate", 0), j});
                        urls.put(j, v.optString("url", ""));
                    }
                    ranked.sort((a, b) -> Long.compare(b[0], a[0]));
                    String[] names = {"جودة عالية", "جودة متوسطة", "جودة بسيطة"};
                    for (int r = 0; r < ranked.size() && r < 3; r++) {
                        String u = urls.get((int) ranked.get(r)[1]);
                        if (!isBlank(u)) out.add(new Variant(u, r < names.length ? names[r] : "جودة " + (r + 1), ranked.get(r)[0] / 8));
                    }
                }
            }
        } catch (Exception ignored) {}
        if (out.isEmpty()) {
            try {
                String body = HttpUtil.getString("https://api.fxtwitter.com/status/" + id, HttpUtil.UA_MOBILE);
                JSONObject t = new JSONObject(body).getJSONObject("tweet");
                JSONObject media = t.optJSONObject("media");
                if (media != null) {
                    JSONArray vids = media.optJSONArray("videos");
                    if (vids != null && vids.length() > 0) {
                        String u = pickVideo(vids.getJSONObject(0).optString("url", ""),
                                vids.getJSONObject(0).optJSONArray("variants"));
                        if (!isBlank(u)) out.add(new Variant(u, "افتراضي", 0));
                    } else {
                        JSONArray imgs = media.optJSONArray("images");
                        if (imgs != null && imgs.length() > 0) {
                            out.add(new Variant(imgs.getJSONObject(0).optString("url", ""), "صورة", 0));
                        }
                    }
                }
            } catch (Exception ignored) {}
        }
        if (out.isEmpty()) throw new Exception("لا يوجد جودات متاحة");
        return out;
    }

    private static String pickVideo(String primary, JSONArray variants) {
        if (!isBlank(primary) && primary.contains(".mp4")) return primary;
        if (variants != null) {
            for (int i = 0; i < variants.length(); i++) {
                JSONObject v = variants.optJSONObject(i);
                if (v == null) continue;
                String u = v.optString("url", v.optString("src", ""));
                if (!isBlank(u) && u.contains(".mp4")) return u;
            }
        }
        return isBlank(primary) ? null : primary;
    }

    // ============================ Instagram ============================

    static VideoInfo instagram(String url, Context ctx) throws Exception {
        final String code = resolveIgCode(url);
        if (code == null) throw new Exception("انستجرام: رابط غير مفهوم");
        final String igUrl = "https://www.instagram.com/reel/" + code + "/";
        return runChain(ctx, "instagram",
                // community cobalt instance: clean server IP + fresh session —
                // the same engine behind most working web downloaders
                new Backend("cobalt-web", () -> cobaltWeb(igUrl)),
                new Backend("ig-embed", () -> embedVideo(code, uaDesktop())),
                new Backend("ig-mobile", () -> igMobile(code, ctx)),
                new Backend("ig-graphql", () -> igGraphql(code)),
                new Backend("ig-ylp", () -> igYlp(code)),
                new Backend("ig-ajax", () -> igAjax(code, ctx)),
                new Backend("ig-api", () -> igApi(code, ctx)),
                new Backend("og-fb", () -> {
                    String html = HttpUtil.getString("https://www.instagram.com/p/" + code + "/", uaFbhit());
                    String u = firstOgVideo(html);
                    if (u == null) throw new Exception(loginWall(html) ? "المنشور محتاج تسجيل دخول" : "مفيش og:video");
                    return new VideoInfo(u, "", "https://www.instagram.com/");
                }),
                new Backend("og-tg", () -> {
                    String html = HttpUtil.getString("https://www.instagram.com/p/" + code + "/", HttpUtil.UA_BOT);
                    String u = firstOgVideo(html);
                    if (u == null) throw new Exception(loginWall(html) ? "المنشور محتاج تسجيل دخول" : "مفيش og:video");
                    return new VideoInfo(u, "", "https://www.instagram.com/");
                }),
                new Backend("imginn", () -> {
                    String html = HttpUtil.getString("https://imginn.com/p/" + code + "/", uaDesktop());
                    String u = firstAnyVideoTag(html);
                    if (u == null) throw new Exception("مفيش فيديو في الصفحة");
                    return new VideoInfo(u, "", "https://imginn.com/");
                }));
    }

    /**
     * Open community cobalt instances (no API key, IG supported). Every host
     * listed was verified answering open requests live. New hosts go into
     * this array — the health layer below routes around dead ones.
     */
    private static final String[] COBALT_HOSTS = {"https://dwnld.nichind.dev/"};

    /** v3.7: host → backoff-until. A host that just failed is tried last for
     * a while instead of burning request time on every hit. */
    private static final java.util.Map<String, Long> COBALT_BACKOFF = new HashMap<>();

    private static long cobaltBackoff(String host) {
        synchronized (COBALT_BACKOFF) {
            Long t = COBALT_BACKOFF.get(host);
            return t == null ? 0L : t;
        }
    }

    /** Healthy hosts first, cooling hosts last — recomputed per request. */
    private static java.util.List<String> cobaltOrder() {
        java.util.List<String> all = new java.util.ArrayList<>();
        for (String h : COBALT_HOSTS) all.add(h);
        java.util.Collections.sort(all,
                (a, b) -> Long.compare(cobaltBackoff(a), cobaltBackoff(b)));
        return all;
    }

    /**
     * Asks a community cobalt instance to resolve the link — the server has a
     * clean IP and its own session, which survives device-IP throttling.
     */
    private static VideoInfo cobaltWeb(String igUrl) throws Exception {
        Exception last = new Exception("بدون سيرفر وسيط");
        // v3.6: /p/ posts try video mode FIRST — a carousel video must never
        // come back as its poster image. Auto only runs as a fallback for
        // photo-only posts, where video mode legitimately errors.
        String[] modes = igUrl.contains("/reel") || igUrl.contains("/tv/")
                ? new String[]{"video"} : new String[]{"video", "auto"};
        // v3.7: healthy hosts first, cooling hosts last
        for (String host : cobaltOrder()) {
            for (String mode : modes) {
                try {
                    Map<String, String> h = new HashMap<>();
                    h.put("Accept", "application/json");
                    h.put("Content-Type", "application/json");
                    String body = HttpUtil.postForm(host, uaDesktop(), h,
                            "{\"url\":" + JSONObject.quote(igUrl)
                                    + ",\"downloadMode\":\"" + mode + "\"}");
                    JSONObject j = new JSONObject(body);
                    String st = j.optString("status", "");
                    if ("tunnel".equals(st) || "redirect".equals(st)) {
                        String u = j.optString("url", "");
                        if (isBlank(u)) throw new Exception("سيرفر بدون رابط");
                        if (u.startsWith("/")) u = host + u.substring(1);
                        synchronized (COBALT_BACKOFF) { COBALT_BACKOFF.remove(host); }
                        return new VideoInfo(u, "", "https://www.instagram.com/");
                    }
                    JSONObject err = j.optJSONObject("error");
                    throw new Exception("سيرفر وسيط: " + (err == null ? st : err.optString("code", st)));
                } catch (Exception e) {
                    last = e;
                    synchronized (COBALT_BACKOFF) {
                        long prev = cobaltBackoff(host);
                        long now = System.currentTimeMillis();
                        COBALT_BACKOFF.put(host, Math.min(
                                Math.max(prev, now) + 5 * 60_000L, now + 10 * 60_000L));
                    }
                }
            }
        }
        throw last;
    }

    private static boolean loginWall(String html) {
        return html != null && (html.contains("loginwall") || html.contains("Log in to continue"));
    }

    /**
     * The embed page is the most anonymous-friendly IG surface (cobalt's
     * requestHTML path). Reels and IGTV live under their own paths — all three
     * are tried. The media sits inside a nested contextJSON blob: parsed
     * properly here, with flat-unescape + raw regex fallbacks on top.
     */
    private static VideoInfo embedVideo(String code, String ua) throws Exception {
        String[] paths = {
                "https://www.instagram.com/reel/" + code + "/embed/captioned/",
                "https://www.instagram.com/p/" + code + "/embed/captioned/",
                "https://www.instagram.com/tv/" + code + "/embed/captioned/"};
        String lastErr = "مفيش فيديو في الصفحة";
        for (String u : paths) {
            String html;
            try {
                html = fetchWithHeaders(u, ua, igBrowserHeaders());
            } catch (Exception e) {
                lastErr = e.getMessage() == null ? "فشل جلب الصفحة" : e.getMessage();
                continue;
            }
            if (loginWall(html)) { lastErr = "المنشور محتاج تسجيل دخول"; continue; }
            StringBuilder thumb = new StringBuilder();
            String v = embedContextVideo(html, thumb);
            if (v == null) v = firstHtmlVideo(html);
            if (v == null) v = firstPlayable(flatUnescape(html));
            if (v == null) v = firstPlayable(html);
            if (v == null) {
                // v6.2: photo carousel through the embed blob — display_url slides
                VideoInfo imgs = embedContextImages(html);
                if (imgs != null) return imgs;
            }
            if (v != null) {
                VideoInfo vi = new VideoInfo(v, "", "https://www.instagram.com/", thumb.toString());
                attachIgAudio(vi, html);
                return vi;
            }
        }
        throw new Exception(lastErr);
    }

    /** v6.2: photo-carousel fallback for the embed blob — same shapes as
     * embedContextVideo but collects display_url images instead of video. */
    private static VideoInfo embedContextImages(String html) {
        Matcher m = P_EMBED_INIT.matcher(html);
        if (!m.find()) return null;
        JSONObject wrapper;
        try { wrapper = new JSONObject(m.group(1)); } catch (Exception e) { return null; }
        String cj = wrapper.optString("contextJSON", "");
        if (isBlank(cj)) return null;
        JSONObject data;
        try { data = new JSONObject(cj); } catch (Exception e) { return null; }
        JSONObject g = data.optJSONObject("gql_data");
        JSONObject sm = null;
        if (g != null) {
            sm = g.optJSONObject("shortcode_media");
            if (sm == null) sm = g.optJSONObject("xdt_shortcode_media");
        }
        if (sm == null) return null;
        if (!isBlank(sm.optString("video_url", "")) || !isBlank(largestVideoVersion(sm)))
            return null; // it is a video post — the video backends own it
        List<String> imgs = new ArrayList<>();
        String first = sm.optString("display_url", "");
        if (!isBlank(first)) imgs.add(first);
        JSONObject sc = sm.optJSONObject("edge_sidecar_to_children");
        JSONArray edges = sc == null ? null : sc.optJSONArray("edges");
        if (edges != null) {
            for (int i = 0; i < edges.length(); i++) {
                JSONObject node = edges.optJSONObject(i) == null ? null
                        : edges.optJSONObject(i).optJSONObject("node");
                if (node == null) continue;
                if (!isBlank(node.optString("video_url", ""))
                        || !isBlank(largestVideoVersion(node))) return null;
                String img = node.optString("display_url", "");
                if (isBlank(img)) img = node.optString("thumbnail_src", "");
                if (!isBlank(img)) imgs.add(img);
            }
        }
        if (imgs.isEmpty()) return null;
        VideoInfo vi = new VideoInfo(imgs.get(0), igCaption(sm),
                "https://www.instagram.com/", imgs.get(0));
        vi.kind = "image";
        for (int i = 1; i < imgs.size(); i++) vi.addExtra(imgs.get(i));
        return vi;
    }

    /** Full browser header set — IG serves degraded embeds to bare-UA clients. */
    private static Map<String, String> igBrowserHeaders() {
        Map<String, String> h = new HashMap<>();
        h.put("accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8");
        h.put("accept-language", "en-GB,en;q=0.9");
        h.put("cache-control", "max-age=0");
        h.put("sec-ch-ua", "\"Chromium\";v=\"124\", \"Google Chrome\";v=\"124\", \"Not-A.Brand\";v=\"99\"");
        h.put("sec-ch-ua-mobile", "?0");
        h.put("sec-ch-ua-platform", "\"macOS\"");
        h.put("sec-fetch-dest", "document");
        h.put("sec-fetch-mode", "navigate");
        h.put("sec-fetch-site", "none");
        h.put("sec-fetch-user", "?1");
        h.put("upgrade-insecure-requests", "1");
        return h;
    }

    /**
     * contextJSON holds either the old graphql shape
     * {gql_data:{shortcode_media:{video_url|edge_sidecar_to_children}}} or the
     * new product shape {video_versions:...}.
     */
    private static String embedContextVideo(String html, StringBuilder thumb) {
        Matcher m = P_EMBED_INIT.matcher(html);
        if (!m.find()) return null;
        JSONObject wrapper;
        try { wrapper = new JSONObject(m.group(1)); } catch (Exception e) { return null; }
        String cj = wrapper.optString("contextJSON", "");
        if (isBlank(cj)) return null;
        JSONObject data;
        try { data = new JSONObject(cj); } catch (Exception e) { return null; }
        JSONObject g = data.optJSONObject("gql_data");
        JSONObject sm = null;
        if (g != null) {
            sm = g.optJSONObject("shortcode_media");
            if (sm == null) sm = g.optJSONObject("xdt_shortcode_media");
        }
        if (sm != null) {
            if (thumb.length() == 0) thumb.append(sm.optString("display_url", ""));
            String v = sm.optString("video_url", "");
            if (!isBlank(v)) return v;
            v = largestVideoVersion(sm);
            if (!isBlank(v)) return v;
            JSONObject sc = sm.optJSONObject("edge_sidecar_to_children");
            JSONArray edges = sc == null ? null : sc.optJSONArray("edges");
            if (edges != null) {
                for (int i = 0; i < edges.length(); i++) {
                    JSONObject node = edges.optJSONObject(i) == null ? null
                            : edges.optJSONObject(i).optJSONObject("node");
                    if (node == null) continue;
                    String u = node.optString("video_url", "");
                    if (isBlank(u)) u = largestVideoVersion(node);
                    if (!isBlank(u)) return u;
                }
            }
        }
        String v = largestVideoVersion(data);
        return isBlank(v) ? null : v;
    }

    /** Unescapes doubly-escaped HTML JSON (contextJSON inside contextJSON). */
    private static String flatUnescape(String html) {
        String f = html;
        for (int i = 0; i < 2 && f.contains("\\\""); i++) f = f.replace("\\\"", "\"");
        f = f.replace("\\/", "/");
        f = f.replace("\\" + "u0026", "&");
        return f;
    }

    /** Highest-resolution mp4 entry of an API video_versions list. */
    private static String largestVideoVersion(JSONObject o) {
        if (o == null) return null;
        JSONArray vv = o.optJSONArray("video_versions");
        if (vv == null) return null;
        long best = 0;
        String url = null;
        for (int i = 0; i < vv.length(); i++) {
            JSONObject v = vv.optJSONObject(i);
            if (v == null) continue;
            String u = v.optString("url", "");
            if (isBlank(u) || u.contains(".m3u8")) continue;
            long score = (long) v.optInt("width", 0) * v.optInt("height", 0);
            if (score >= best) { best = score; url = u; }
        }
        return isBlank(url) ? null : url;
    }

    private static String igProductThumb(JSONObject item) {
        try {
            JSONObject iv = item.optJSONObject("image_versions2");
            JSONArray cands = iv == null ? null : iv.optJSONArray("candidates");
            if (cands != null && cands.length() > 0) {
                return cands.getJSONObject(0).optString("url", "");
            }
        } catch (Exception ignored) {}
        return "";
    }

    private static String firstPlayable(String html) {
        for (Pattern p : new Pattern[]{P_PLAYABLE_HD, P_PLAYABLE}) {
            Matcher m = p.matcher(html);
            if (m.find()) {
                String u = unescapeJson(m.group(1));
                if (u.startsWith("http") && !u.contains(".m3u8")) return u;
            }
        }
        return null;
    }

    /** The pre-graphql AJAX viewer (?__a=1&__d=dis) — works for guests sometimes. */
    private static VideoInfo igAjax(String code, Context ctx) throws Exception {
        String[] dev = deviceIdentity(ctx);
        Map<String, String> h = new HashMap<>();
        h.put("x-ig-app-id", igAppId());
        h.put("x-requested-with", "XMLHttpRequest");
        h.put("accept", "*/*");
        h.put("x-ig-device-id", dev[1]);
        h.put("cookie", HttpUtil.mergeWebViewCookies("https://www.instagram.com/",
                "ig_did=" + dev[0])); // v3.8: login cookies from the built-in browser
        Exception last = new Exception("بدون رد");
        for (String path : new String[]{
                "https://www.instagram.com/reel/" + code + "/?__a=1&__d=dis",
                "https://www.instagram.com/p/" + code + "/?__a=1&__d=dis"}) {
            try {
                String body = fetchWithHeaders(path, uaDesktop(), h);
                if (loginWall(body)) { last = new Exception("المنشور محتاج تسجيل دخول"); continue; }
                JSONObject j = new JSONObject(body);
                JSONObject sm = j.optJSONObject("graphql") == null ? null
                        : j.getJSONObject("graphql").optJSONObject("shortcode_media");
                if (sm == null) sm = j.optJSONObject("xdt_shortcode_media");
                if (sm == null) sm = j.optJSONObject("shortcode_media");
                String vu = sm == null ? "" : sm.optString("video_url", "");
                if (isBlank(vu)) { last = new Exception("رد بدون فيديو"); continue; }
                return new VideoInfo(vu, igCaption(sm), "https://www.instagram.com/", sm.optString("display_url", ""));
            } catch (Exception e) {
                last = e;
            }
        }
        throw last;
    }

    /**
     * Instagram's graphql embed API — the canonical anonymous path used by
     * cobalt. IG rate-limits this per IP (403), so one retry with a completely
     * fresh embed session is done before giving up.
     */
    private static VideoInfo igGraphql(String code) throws Exception {
        try {
            return igGraphqlOnce(code);
        } catch (Exception e) {
            String m = e.getMessage() == null ? "" : e.getMessage();
            if (m.contains("HTTP:403") || m.contains("HTTP:429")) {
                Thread.sleep(2200);
                return igGraphqlOnce(code);
            }
            throw e;
        }
    }

    private static VideoInfo igGraphqlOnce(String code) throws Exception {
        // cobalt-style: pull the FULL session param bag from a fresh post page
        // — a bare lsd+csrf is not enough anymore, IG fingerprints the rest
        String html = fetchWithHeaders("https://www.instagram.com/p/" + code + "/",
                uaDesktop(), igBrowserHeaders());
        if (loginWall(html)) throw new Exception("المنشور محتاج تسجيل دخول");
        String lsd = regexFirst(html, "\"LSD\",\\[\\],\\{\"token\":\"([^\"]+)\"");
        if (isBlank(lsd)) lsd = randLsd();
        String csrf = regexFirst(html, "\"csrf_token\":\"([^\"]+)\"");
        String deviceId = regexFirst(html, "\"device_id\":\"([^\"]+)\"");
        String mid = regexFirst(html, "\"machine_id\":\"([^\"]+)\"");
        String haste = regexFirst(html, "\"haste_session\":\"([^\"]+)\"");
        String rev = regexFirst(html, "\"rollout_hash\":\"([^\"]+)\"");
        String hsi = regexFirst(html, "\"hsi\":\"([^\"]+)\"");
        String appId = regexFirst(html, "\"appId\":\"(\\d+)\"");
        String bloks = regexFirst(html, "\"versioningID\":\"([^\"]+)\"");
        String jazoest = regexFirst(html, "jazoest=(\\d+)");
        String comet = regexFirst(html, "__comet_req=(\\d+)");
        String spinR = regexFirst(html, "\"__spin_r\":(\\d+)");
        String spinB = regexFirst(html, "\"__spin_b\":\"([^\"]+)\"");
        String spinT = regexFirst(html, "\"__spin_t\":(\\d+)");
        if (isBlank(jazoest)) jazoest = "26438";
        if (isBlank(comet)) comet = "7";
        if (isBlank(rev)) rev = "1019933358";
        if (isBlank(hsi)) hsi = "7436540909012459023";
        if (isBlank(appId)) appId = igAppId();
        if (isBlank(spinR)) spinR = rev;
        if (isBlank(spinB)) spinB = "trunk";
        if (isBlank(spinT)) spinT = String.valueOf(System.currentTimeMillis() / 1000);

        String vars = "{\"shortcode\":\"" + code + "\",\"fetch_tagged_user_count\":null,"
                + "\"hoisted_comment_id\":null,\"hoisted_reply_id\":null}";
        String form = "__d=www&__a=1&__s=%3A%3A" + randShort(6)
                + "&__hs=" + URLEncoder.encode(isBlank(haste)
                        ? "20126.HYP:instagram_web_pkg.2.1...0" : haste, "UTF-8")
                + "&__req=b&__ccg=EXCELLENT&__rev=" + rev
                + "&__hsi=" + hsi
                + "&__dyn=" + randB64Url(154)
                + "&__csr=" + randB64Url(154)
                + "&__user=0&__comet_req=" + comet
                + "&av=0&dpr=2&lsd=" + URLEncoder.encode(lsd, "UTF-8")
                + "&jazoest=" + jazoest
                + "&__spin_r=" + spinR
                + "&__spin_b=" + URLEncoder.encode(spinB, "UTF-8")
                + "&__spin_t=" + spinT
                + "&fb_api_caller_class=RelayModern"
                + "&fb_api_req_friendly_name=PolarisPostActionLoadPostQueryQuery"
                + "&variables=" + URLEncoder.encode(vars, "UTF-8")
                + "&server_timestamps=true&doc_id=" + igDocId();
        Map<String, String> h = new HashMap<>();
        h.put("x-ig-app-id", appId);
        h.put("x-fb-lsd", lsd);
        h.put("x-asbd-id", "129477");
        if (!isBlank(bloks)) h.put("x-bloks-version-id", bloks);
        if (!isBlank(csrf)) h.put("x-csrftoken", csrf);
        h.put("sec-fetch-site", "same-origin");
        h.put("sec-fetch-mode", "cors");
        h.put("sec-fetch-dest", "empty");
        h.put("sec-gpc", "1");
        h.put("origin", "https://www.instagram.com");
        h.put("referer", "https://www.instagram.com/p/" + code + "/");
        StringBuilder ck = new StringBuilder();
        if (!isBlank(csrf)) ck.append("csrftoken=").append(csrf).append("; ");
        if (!isBlank(deviceId)) ck.append("ig_did=").append(deviceId).append("; ");
        if (!isBlank(mid)) ck.append("mid=").append(mid).append("; ");
        ck.append("wd=1280x720; dpr=2; ig_nrcb=1");
        // v3.8: a logged-in session from the built-in browser turns this
        // anonymous graphql call into an authenticated one (private posts)
        String wvCk = HttpUtil.webviewCookiesFor("https://www.instagram.com/");
        if (wvCk != null) {
            String wvCsrf = regexFirst(wvCk, "csrftoken=([^;]+)");
            if (!isBlank(wvCsrf)) h.put("x-csrftoken", wvCsrf);
        }
        h.put("cookie", HttpUtil.mergeWebViewCookies("https://www.instagram.com/graphql/query",
                ck.toString()));
        String body = HttpUtil.postForm("https://www.instagram.com/graphql/query", uaDesktop(), h, form);
        JSONObject j;
        try {
            j = new JSONObject(body);
        } catch (Exception e) {
            throw new Exception(body.contains("loginwall") ? "حجب تسجيل دخول" : "رد غير متوقع");
        }
        if (body.contains("Please wait a few minutes")) throw new Exception("rate-limit مؤقت");
        JSONObject data = j.optJSONObject("data");
        JSONObject sm = data == null ? null : data.optJSONObject("xdt_shortcode_media");
        if (sm == null) sm = data == null ? null : data.optJSONObject("shortcode_media");
        if (sm == null) throw new Exception(j.optString("message", "رد بدون بيانات"));
        String vu = sm.optString("video_url", "");
        if (!isBlank(vu)) {
            VideoInfo vi = new VideoInfo(vu, igCaption(sm), "https://www.instagram.com/", thumbFrom(sm));
            attachIgAudio(vi, body);
            return vi;
        }
        String lv = largestVideoVersion(sm);
        if (!isBlank(lv)) {
            VideoInfo vi = new VideoInfo(lv, igCaption(sm), "https://www.instagram.com/", thumbFrom(sm));
            attachIgAudio(vi, body);
            return vi;
        }
        JSONObject sc = sm.optJSONObject("edge_sidecar_to_children");
        JSONArray edges = sc == null ? null : sc.optJSONArray("edges");
        if (edges != null) {
            List<String> carImgs = new ArrayList<>();
            String firstImg = null;
            boolean hasVideo = false;
            for (int i = 0; i < edges.length(); i++) {
                JSONObject node = edges.optJSONObject(i) == null ? null
                        : edges.getJSONObject(i).optJSONObject("node");
                if (node == null) continue;
                String u = node.optString("video_url", "");
                if (isBlank(u)) u = largestVideoVersion(node);
                if (!isBlank(u)) { hasVideo = true; break; }
                String img = node.optString("display_url", "");
                if (isBlank(img)) img = node.optString("thumbnail_src", "");
                if (!isBlank(img)) {
                    if (firstImg == null) firstImg = img; else carImgs.add(img);
                }
            }
            // v6.2: photo carousel — every slide downloads as an image post
            if (!hasVideo && firstImg != null) {
                VideoInfo vi = new VideoInfo(firstImg, igCaption(sm),
                        "https://www.instagram.com/", firstImg);
                vi.kind = "image";
                for (String img : carImgs) vi.addExtra(img);
                return vi;
            }
            if (hasVideo) {
                for (int i = 0; i < edges.length(); i++) {
                    JSONObject node = edges.optJSONObject(i) == null ? null
                            : edges.getJSONObject(i).optJSONObject("node");
                    if (node == null) continue;
                    String u = node.optString("video_url", "");
                    if (isBlank(u)) u = largestVideoVersion(node);
                    if (!isBlank(u)) {
                        return new VideoInfo(u, igCaption(sm), "https://www.instagram.com/", thumbFrom(node));
                    }
                }
            }
        }
        throw new Exception("المنشور بدون فيديو");
    }

    private static String thumbFrom(JSONObject sm) {
        return sm.optString("display_url", sm.optString("thumbnail_src", ""));
    }

    /** Mobile-identity header set (cobalt mobileHeaders) for i.instagram.com. */
    private static Map<String, String> igLigerHeaders(String[] dev) {
        Map<String, String> h = new HashMap<>();
        h.put("x-ig-app-locale", "en_US");
        h.put("x-ig-device-locale", "en_US");
        h.put("x-ig-mapped-locale", "en_US");
        h.put("x-fb-http-engine", "Liger");
        h.put("x-fb-client-ip", "True");
        h.put("x-fb-server-cluster", "True");
        h.put("content-length", "0");
        h.put("accept-language", "en-US");
        h.put("x-ig-app-id", igAppId());
        h.put("x-ig-capabilities", "3brTBw==");
        h.put("x-ig-connection-type", "WIFI");
        h.put("x-ig-device-id", dev[1]);
        h.put("x-ig-android-id", dev[2]);
        h.put("x-fb-client-build", "275.0.0.27.98");
        h.put("accept", "*/*");
        h.put("cookie", HttpUtil.mergeWebViewCookies("https://i.instagram.com/",
                "ig_did=" + dev[0]));
        return h;
    }

    /**
     * cobalt's primary path: oembed resolves the numeric media_id, then the
     * mobile /media/{id}/info/ API returns video_versions — no login needed
     * when the Liger header fingerprint is present.
     */
    private static VideoInfo igMobile(String code, Context ctx) throws Exception {
        String[] dev = deviceIdentity(ctx);
        Map<String, String> mh = igLigerHeaders(dev);
        String mediaId = "";
        try {
            String oe = fetchWithHeaders("https://i.instagram.com/api/v1/oembed/?url="
                    + URLEncoder.encode("https://www.instagram.com/p/" + code + "/", "UTF-8"), igUa(), mh);
            mediaId = new JSONObject(oe).optString("media_id", "");
        } catch (Exception ignore) {}
        if (isBlank(mediaId)) mediaId = shortcodeToMediaId(code);
        String body = fetchWithHeaders("https://i.instagram.com/api/v1/media/" + mediaId + "/info/", igUa(), mh);
        JSONObject o;
        try { o = new JSONObject(body); } catch (Exception e) { throw new Exception("رد غير متوقع"); }
        JSONArray items = o.optJSONArray("items");
        if (items == null || items.length() == 0) {
            String msg = o.optString("message", "");
            throw new Exception(isBlank(msg) ? "رد بدون عناصر" : msg);
        }
        JSONObject item = items.getJSONObject(0);
        String v = largestVideoVersion(item);
        if (isBlank(v)) v = item.optString("video_url", "");
        if (isBlank(v)) throw new Exception("رد بدون فيديو");
        return new VideoInfo(v, igCaption(item), "https://www.instagram.com/", igProductThumb(item));
    }

    /**
     * yt-dlp's 2025 path: PolarisLoggedOutDesktopWWWPostRootContentQuery on
     * www.instagram.com/api/graphql with a homepage LSD token.
     */
    private static VideoInfo igYlp(String code) throws Exception {
        HttpUtil.FetchResultEx home = HttpUtil.getWithCookies("https://www.instagram.com/", uaDesktop());
        String html = home.text();
        String lsd = regexFirst(html, "\"LSD\",\\[\\],\\{\"token\":\"([^\"]+)\"");
        if (isBlank(lsd)) lsd = regexFirst(html, "\"__eqmc\".{0,300}?\"l\":\"([^\"]+)\"");
        if (isBlank(lsd)) lsd = randLsd();
        String csrf = regexFirst(home.cookies, "csrftoken=([^;]+)");
        String mediaId = shortcodeToMediaId(code);
        String vars = "{\"media_id\":\"" + mediaId + "\"}";
        String form = "lsd=" + URLEncoder.encode(lsd, "UTF-8")
                + "&fb_api_caller_class=RelayModern"
                + "&fb_api_req_friendly_name=PolarisLoggedOutDesktopWWWPostRootContentQuery"
                + "&server_timestamps=true"
                + "&variables=" + URLEncoder.encode(vars, "UTF-8")
                + "&doc_id=27130156389949648";
        Map<String, String> h = new HashMap<>();
        h.put("x-ig-app-id", igAppId());
        h.put("x-asbd-id", "359341");
        h.put("x-ig-www-claim", "0");
        h.put("x-fb-lsd", lsd);
        h.put("x-requested-with", "XMLHttpRequest");
        h.put("origin", "https://www.instagram.com");
        h.put("referer", "https://www.instagram.com/p/" + code + "/");
        if (!isBlank(csrf)) h.put("x-csrftoken", csrf);
        String ylpCk = HttpUtil.mergeWebViewCookies("https://www.instagram.com/", home.cookies);
        if (!isBlank(ylpCk)) h.put("cookie", ylpCk);
        String body = HttpUtil.postForm("https://www.instagram.com/api/graphql", uaDesktop(), h, form);
        if (body.contains("Please wait a few minutes")) throw new Exception("rate-limit مؤقت");
        JSONObject j;
        try { j = new JSONObject(body); } catch (Exception e) { throw new Exception("رد غير متوقع"); }
        JSONObject data = j.optJSONObject("data");
        JSONObject media = data == null ? null : data.optJSONObject("xig_polaris_media");
        JSONObject pi = media == null ? null : media.optJSONObject("if_not_gated_logged_out");
        if (pi == null) throw new Exception("رد بدون وسائط — ممكن المنشور خاص");
        String v = largestVideoVersion(pi);
        if (isBlank(v)) throw new Exception("رد بدون فيديو");
        return new VideoInfo(v, "", "https://www.instagram.com/", igProductThumb(pi));
    }

    private static String igCaption(JSONObject sm) {
        try {
            JSONObject cap = sm.optJSONObject("edge_media_to_caption");
            JSONArray e = cap == null ? null : cap.optJSONArray("edges");
            if (e != null && e.length() > 0) {
                return e.getJSONObject(0).getJSONObject("node").optString("text", "");
            }
        } catch (Exception ignored) {}
        return "";
    }

    private static String randLsd() {
        String chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
        StringBuilder sb = new StringBuilder(11);
        for (int i = 0; i < 11; i++) sb.append(chars.charAt(RNG.nextInt(chars.length())));
        return sb.toString();
    }

    private static String randShort(int len) {
        String chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) sb.append(chars.charAt(RNG.nextInt(chars.length())));
        return sb.toString();
    }

    private static String randB64Url(int bytes) {
        byte[] b = new byte[bytes];
        RNG.nextBytes(b);
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static String regexFirst(String s, String pattern) {
        if (s == null || s.length() == 0) return "";
        Matcher m = Pattern.compile(pattern).matcher(s);
        return m.find() ? m.group(1) : "";
    }

    private static String resolveIgCode(String url) throws Exception {
        String code = LinkDetector.instagramCode(url);
        if (code != null) return code;
        // share links like instagram.com/share/reel/XXXX redirect to the real post
        try {
            HttpUtil.FetchResult r = HttpUtil.get(url.startsWith("http") ? url : "https://" + url, HttpUtil.UA_MOBILE);
            code = LinkDetector.instagramCode(r.finalUrl);
        } catch (Exception ignored) {}
        return code;
    }

    /** A stable per-install anonymous identity — IG 403s requests with fresh ids every time. */
    private static String[] deviceIdentity(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(OverlayService.PREFS, Context.MODE_PRIVATE);
        String did = sp.getString("ig_did", null);
        if (did != null) {
            return new String[]{did,
                    sp.getString("ig_devid", did),
                    sp.getString("ig_aid", "0123456789abcdef")};
        }
        did = java.util.UUID.randomUUID().toString().toUpperCase(java.util.Locale.US);
        String devid = java.util.UUID.randomUUID().toString().toUpperCase(java.util.Locale.US);
        StringBuilder aid = new StringBuilder(16);
        for (int i = 0; i < 16; i++) aid.append("0123456789abcdef".charAt(RNG.nextInt(16)));
        sp.edit().putString("ig_did", did)
                .putString("ig_devid", devid)
                .putString("ig_aid", aid.toString()).apply();
        return new String[]{did, devid, aid.toString()};
    }

    /** Media item JSON from i.instagram.com (device identity + short cache). */
    private static final Map<String, Object[]> IG_ITEM_CACHE = new HashMap<>();

    private static JSONObject igItem(String code, Context ctx) throws Exception {
        Object[] cached = IG_ITEM_CACHE.get(code);
        if (cached != null && System.currentTimeMillis() - (Long) cached[0] < 60_000) {
            return (JSONObject) cached[1];
        }
        String[] dev = deviceIdentity(ctx);
        Map<String, String> mh = igLigerHeaders(dev);
        // oembed resolves the numeric media_id (cobalt's way); base64 math fallback
        String mediaId = "";
        try {
            String oe = fetchWithHeaders("https://i.instagram.com/api/v1/oembed/?url="
                    + URLEncoder.encode("https://www.instagram.com/p/" + code + "/", "UTF-8"), igUa(), mh);
            mediaId = new JSONObject(oe).optString("media_id", "");
        } catch (Exception ignore) {}
        if (isBlank(mediaId)) mediaId = shortcodeToMediaId(code);
        HttpURLConnection c = HttpUtil.open("https://i.instagram.com/api/v1/media/" + mediaId + "/info/", igUa(), 15000);
        for (Map.Entry<String, String> e : mh.entrySet()) c.setRequestProperty(e.getKey(), e.getValue());
        int http;
        try { http = c.getResponseCode(); }
        catch (Exception e) { c.disconnect(); throw new Exception("تعذر الاتصال"); }
        if (http != 200) { c.disconnect(); throw new Exception("HTTP " + http); }
        InputStream in = c.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close(); c.disconnect();
        JSONObject o = new JSONObject(bos.toString("UTF-8"));
        JSONArray items = o.optJSONArray("items");
        if (items == null || items.length() == 0) throw new Exception("رد بدون عناصر");
        JSONObject item = items.getJSONObject(0);
        IG_ITEM_CACHE.put(code, new Object[]{System.currentTimeMillis(), item});
        return item;
    }

    /** Calls i.instagram.com/api/v1/media/{id}/info without login (mobile headers). */
    private static VideoInfo igApi(String code, Context ctx) throws Exception {
        JSONObject item = igItem(code, ctx);
        JSONArray vv = item.optJSONArray("video_versions");
        if (vv != null && vv.length() > 0) {
            JSONObject best = vv.getJSONObject(0);
            int bestB = best.optInt("bitrate", 0);
            for (int i = 1; i < vv.length(); i++) {
                JSONObject cand = vv.getJSONObject(i);
                if (cand.optInt("bitrate", 0) > bestB) { best = cand; bestB = cand.optInt("bitrate", 0); }
            }
            String u = best.optString("url", "");
            if (!isBlank(u)) {
                return new VideoInfo(u, "", "https://www.instagram.com/", item.optString("thumbnail_url", ""));
            }
        }
        String du = item.optString("video_url", "");
        if (!isBlank(du)) return new VideoInfo(du, "", "https://www.instagram.com/", item.optString("thumbnail_url", ""));
        throw new Exception("المنشور بدون فيديو");
    }

    /** Quality list from the mobile API video_versions (bitrate-ordered). */
    static List<Variant> instagramVariants(String url, Context ctx) throws Exception {
        String code = resolveIgCode(url);
        if (code == null) throw new Exception("انستجرام: رابط غير مفهوم");
        JSONObject item = igItem(code, ctx);
        JSONArray vv = item.optJSONArray("video_versions");
        List<Variant> out = new ArrayList<>();
        if (vv != null) {
            String[] names = {"جودة عالية", "جودة متوسطة", "جودة بسيطة"};
            for (int i = 0; i < vv.length() && i < 3; i++) {
                JSONObject cand = vv.getJSONObject(i);
                String u = cand.optString("url", "");
                if (isBlank(u)) continue;
                out.add(new Variant(u, i < names.length ? names[i] : "جودة " + (i + 1), cand.optLong("size", 0)));
            }
        }
        if (out.isEmpty()) throw new Exception("لا يوجد جودات متاحة");
        return out;
    }

    /** Instagram shortcode -> media id (base64url decode, BigInteger for the 66-bit safety). */
    static String shortcodeToMediaId(String code) {
        final String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
        java.math.BigInteger n = java.math.BigInteger.ZERO;
        java.math.BigInteger B64 = java.math.BigInteger.valueOf(64);
        int len = Math.min(code.length(), 11);
        for (int i = 0; i < len; i++) {
            int idx = alphabet.indexOf(code.charAt(i));
            if (idx < 0) throw new IllegalArgumentException("bad shortcode");
            n = n.multiply(B64).add(java.math.BigInteger.valueOf(idx));
        }
        return n.toString();
    }

    // ============================ helpers ============================

    private static final int SNIFF_BYTES = 262144; // 256 KB — enough to reach the moov box

    /**
     * True if the file's first bytes carry HEVC/H.265 markers (hvc1/hev1/
     * hvcC/bytevc). WhatsApp status rejects H.265 files with
     * "لا يدعم تنسيق الملف" — this gate keeps them out. Any network error
     * returns false so sniffing never blocks a resolution.
     */
    private static boolean sniffsHevc(String url) {
        try {
            String current = url;
            for (int hop = 0; hop < 3; hop++) {
                HttpURLConnection c = HttpUtil.open(current, HttpUtil.UA_MOBILE, 12000);
                c.setRequestProperty("Range", "bytes=0-" + (SNIFF_BYTES - 1));
                int code;
                try { code = c.getResponseCode(); }
                catch (Exception e) { c.disconnect(); return false; }
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    if (loc == null) return false;
                    current = new URL(new URL(current), loc).toString();
                    continue;
                }
                if (code != 200 && code != 206) { c.disconnect(); return false; }
                InputStream in = c.getInputStream();
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int total = 0, n;
                while (total < SNIFF_BYTES && (n = in.read(buf)) > 0) {
                    bos.write(buf, 0, Math.min(n, SNIFF_BYTES - total));
                    total += n;
                }
                in.close();
                c.disconnect();
                return containsHevc(bos.toByteArray());
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    /** Full-file marker scan used by DownloadService on the saved file. */
    static boolean streamContainsHevc(InputStream in) throws Exception {
        byte[] prev = new byte[0];
        byte[] buf = new byte[1 << 20];
        int n;
        while ((n = in.read(buf)) > 0) {
            byte[] chunk = new byte[prev.length + n];
            System.arraycopy(prev, 0, chunk, 0, prev.length);
            System.arraycopy(buf, 0, chunk, prev.length, n);
            if (containsHevc(chunk)) return true;
            prev = new byte[8];
            System.arraycopy(chunk, chunk.length - 8, prev, 0, 8);
        }
        return false;
    }

    private static boolean containsHevc(byte[] b) {
        if (b == null || b.length < 512) return false;
        for (String marker : new String[]{"hvc1", "hev1", "hvcC", "bytevc"}) {
            if (indexOfBytes(b, marker) >= 0) return true;
        }
        return false;
    }

    private static int indexOfBytes(byte[] hay, String needle) {
        byte[] nd = needle.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        outer:
        for (int i = 0; i <= hay.length - nd.length; i++) {
            for (int j = 0; j < nd.length; j++) {
                if (hay[i + j] != nd[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    /** Hosts that aggressively rate-limit the device IP — routed via relays. */
    private static boolean isSensitive(String url) {
        return url != null && (url.contains("instagram.com") || url.contains("i.instagram.com")
                || url.contains("tiktok.com") || url.contains("tikwm.com")
                || url.contains("api.x.com") || url.contains("//x.com"));
    }

    /** 403/429 storm → the platform goes quiet: relay-first + slower pace. */
    private static final Map<String, Long> QUIET_UNTIL = new HashMap<>();
    private static final Map<String, Integer> BLOCK_STREAK = new HashMap<>();

    // ---- v6.5 chain health stats (#3): ok/fail/block counters persisted in
    //      prefs so the settings card shows each chain's real success rate.
    private static final int STAT_OK = 0, STAT_FAIL = 1, STAT_BLK = 2;
    private static final Map<String, int[]> STATS = new HashMap<>();

    private static void bumpStat(SharedPreferences sp, String key, int slot) {
        synchronized (STATS) {
            int[] s = STATS.get(key);
            if (s == null) { s = new int[3]; STATS.put(key, s); }
            s[slot]++;
            if (sp != null) {
                try {
                    JSONObject o = new JSONObject();
                    for (Map.Entry<String, int[]> e : STATS.entrySet()) {
                        o.put(e.getKey() + "_ok", e.getValue()[0]);
                        o.put(e.getKey() + "_fail", e.getValue()[1]);
                        o.put(e.getKey() + "_blk", e.getValue()[2]);
                    }
                    sp.edit().putString("engstats", o.toString()).apply();
                } catch (Exception ignored) {}
            }
        }
    }

    /** "تيكتوك ٩٢٪ · انستا ٨٥٪ …" for the engine-health card (this session). */
    public static String statsLine() {
        StringBuilder b = new StringBuilder();
        synchronized (STATS) {
            for (Map.Entry<String, int[]> e : STATS.entrySet()) {
                int[] s = e.getValue();
                int total = s[0] + s[1];
                if (total == 0) continue;
                if (b.length() > 0) b.append(" · ");
                b.append(prettyKey(e.getKey())).append(' ')
                 .append(Math.round(100.0 * s[0] / total)).append('٪');
            }
        }
        return b.length() == 0 ? null : b.toString();
    }

    private static String prettyKey(String k) {
        if (k.equals("tiktok")) return "تيك توك";
        if (k.equals("twitter")) return "إكس";
        if (k.equals("instagram")) return "انستجرام";
        if (k.equals("facebook")) return "فيسبوك";
        if (k.equals("youtube")) return "يوتيوب";
        if (k.equals("vimeo")) return "فيميو";
        if (k.equals("pinterest")) return "بينترست";
        return k;
    }

    private static boolean quietMode(String chainKey) {
        Long until = QUIET_UNTIL.get(chainKey);
        return until != null && until > System.currentTimeMillis();
    }

    /** Quiet-mode deadline for the sources-health card (0 = normal). */
    public static long quietUntil(String chainKey) {
        Long until = QUIET_UNTIL.get(chainKey);
        return until == null ? 0 : until;
    }

    private static void noteBlock(String chainKey) {
        synchronized (BLOCK_STREAK) {
            int s = BLOCK_STREAK.containsKey(chainKey) ? BLOCK_STREAK.get(chainKey) : 0;
            BLOCK_STREAK.put(chainKey, s + 1);
            if (s + 1 >= 2) {
                QUIET_UNTIL.put(chainKey, System.currentTimeMillis() + 180_000);
                BLOCK_STREAK.put(chainKey, 0);
            }
        }
    }

    private static void noteSuccess(String chainKey) {
        QUIET_UNTIL.remove(chainKey);
        synchronized (BLOCK_STREAK) { BLOCK_STREAK.remove(chainKey); }
    }

    private static String fetchWithHeaders(String url, String ua, Map<String, String> headers) throws Exception {
        if (HttpUtil.relaysEnabled && isSensitive(url)) {
            String chainKey = url.contains("instagram") ? "instagram"
                    : url.contains("tiktok") || url.contains("tikwm") ? "tiktok"
                    : url.contains("x.com") ? "twitter" : "x";
            return HttpUtil.getRelayed(url, ua, headers, quietMode(chainKey)).text();
        }
        HttpURLConnection c = HttpUtil.open(url, ua, 15000);
        if (headers != null) {
            for (Map.Entry<String, String> e : headers.entrySet()) c.setRequestProperty(e.getKey(), e.getValue());
        }
        int code;
        try { code = c.getResponseCode(); }
        catch (Exception e) { c.disconnect(); throw new Exception("تعذر الاتصال"); }
        HttpUtil.storeCookies(url, c); // v3.6: keep the session warm for next hits
        if (code == 429) {
            String ra = c.getHeaderField("Retry-After");
            c.disconnect();
            throw new Exception("HTTP 429" + (ra != null ? " (بعد " + ra + " ثانية)" : ""));
        }
        if (code != 200) { c.disconnect(); throw new Exception("HTTP " + code); }
        InputStream in = c.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close(); c.disconnect();
        return bos.toString("UTF-8");
    }

    private static String firstHtmlVideo(String html) {
        Matcher m = P_VIDEO_URL.matcher(html);
        if (m.find()) return unescapeJson(m.group(1));
        m = P_VIDEO_TAG.matcher(html);
        if (m.find()) return unescapeJson(m.group(1));
        return null;
    }

    private static String firstAnyVideoTag(String html) {
        Matcher m = P_VIDEO_TAG_ANY.matcher(html);
        while (m.find()) {
            String u = htmlUnescape(m.group(1));
            if (u.startsWith("http") && !u.contains(".m3u8")) return u;
        }
        return null;
    }

    private static String firstOgVideo(String html) {
        for (Pattern p : new Pattern[]{P_OG_VIDEO_SECURE, P_OG_VIDEO, P_META_STREAM}) {
            Matcher m = p.matcher(html);
            if (m.find()) return htmlUnescape(m.group(1));
        }
        return null;
    }

    /** Unescapes JSON string fragments found inside HTML (\u0026, \/, ...). */
    static String unescapeJson(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                switch (n) {
                    case 'n': sb.append('\n'); break;
                    case 't': sb.append('\t'); break;
                    case '"': sb.append('"'); break;
                    case '\'': sb.append('\''); break;
                    case '/': sb.append('/'); break;
                    case 'u':
                        if (i + 4 < s.length()) {
                            try {
                                sb.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                                i += 4;
                            } catch (NumberFormatException e) {
                                sb.append("\\u");
                            }
                        } else sb.append("\\u");
                        break;
                    default: sb.append('\\').append(n);
                }
            } else sb.append(ch);
        }
        return htmlUnescape(sb.toString());
    }

    static String htmlUnescape(String s) {
        return s.replace("&amp;", "&").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">");
    }

    // ==================== v3.3: Facebook / Vimeo / Pinterest ====================

    /** Scans an IG response for the post's audio track — silent no-op when absent. */
    private static void attachIgAudio(VideoInfo vi, String body) {
        if (vi == null || isBlank(body) || !isBlank(vi.audioUrl)) return;
        Matcher m = P_IG_AUDIO.matcher(body);
        if (m.find()) {
            String a = unescapeJson(m.group(1));
            if (!isBlank(a) && a.startsWith("http")) vi.audioUrl = a;
        }
    }

    // ---------------------------- Facebook ----------------------------

    /**
     * Facebook public videos & reels: the mbasic/crawler HTML carries
     * playable_url blocks and og:video metas. UA rotation + matching Referer
     * keep the scrape off the bot lists; short fb.watch links resolve first.
     */
    static VideoInfo facebook(String url, Context ctx) throws Exception {
        final String target = normalizeFacebook(url);
        return runChain(ctx, "facebook",
                new Backend("fb-mbasic", () ->
                        fbFromHtml(fetchWithHeaders(target, HttpUtil.rotateUa("facebook"),
                                singleHeader("referer", "https://www.facebook.com/")), target)),
                new Backend("fb-crawler", () ->
                        fbFromHtml(HttpUtil.getString(target, uaFbhit()), target)),
                new Backend("fb-relay", () -> {
                    HttpUtil.FetchResult r = HttpUtil.getRelayed(target, uaFbhit(), null,
                            quietMode("facebook"));
                    return fbFromHtml(r.text(), r.finalUrl);
                }));
    }

    /** fb.watch / fb.me short links → the real /videos/ or /reel/ page. */
    private static String normalizeFacebook(String url) {
        if (url == null) return url;
        String u = url.startsWith("http") ? url : "https://" + url;
        if (u.contains("facebook.com")) return u;
        try {
            HttpUtil.FetchResult r = HttpUtil.get(u, HttpUtil.rotateUa("facebook"));
            if (r != null && r.finalUrl != null && r.finalUrl.contains("facebook.com")) return r.finalUrl;
        } catch (Exception ignored) {}
        return u;
    }

    private static Map<String, String> singleHeader(String k, String v) {
        Map<String, String> h = new HashMap<>();
        h.put(k, v);
        return h;
    }

    private static VideoInfo fbFromHtml(String html, String pageUrl) throws Exception {
        if (isBlank(html)) throw new Exception("صفحة فيسبوك فاضية");
        String u = null;
        Matcher m = P_PLAYABLE_HD.matcher(html);
        if (m.find()) u = unescapeJson(m.group(1));
        if (isBlank(u)) { m = P_PLAYABLE.matcher(html); if (m.find()) u = unescapeJson(m.group(1)); }
        if (isBlank(u)) { m = P_VIDEO_URL.matcher(html); if (m.find()) u = unescapeJson(m.group(1)); }
        if (isBlank(u)) { m = P_OG_VIDEO_SECURE.matcher(html); if (m.find()) u = htmlUnescape(m.group(1)); }
        if (isBlank(u)) { m = P_OG_VIDEO.matcher(html); if (m.find()) u = htmlUnescape(m.group(1)); }
        if (isBlank(u)) { m = P_META_STREAM.matcher(html); if (m.find()) u = htmlUnescape(m.group(1)); }
        if (isBlank(u)) u = firstMp4In(html);
        if (isBlank(u)) {
            String low = html.toLowerCase();
            if (low.contains("log in") || low.contains("loginwall") || html.contains("تسجيل الدخول")) {
                throw new Exception("البوست خاص أو محتاج تسجيل دخول");
            }
            throw new Exception("فشل الاستخراج من فيسبوك — اتأكد إن الفيديو/الريل عام");
        }
        VideoInfo vi = new VideoInfo(u, ogTitle(html), "https://www.facebook.com/");
        Matcher am = P_IG_AUDIO.matcher(html);
        if (am.find()) vi.audioUrl = unescapeJson(am.group(1));
        return vi;
    }

    /** og:title / <title> as a readable filename source. */
    private static String ogTitle(String html) {
        Matcher m = P_OG_TITLE.matcher(html);
        if (m.find()) return htmlUnescape(m.group(1));
        m = java.util.regex.Pattern.compile("<title[^>]*>([^<]{3,120})</title>").matcher(html);
        if (m.find()) return htmlUnescape(m.group(1)).replaceAll("\\s*\\|\\s*.*$", "");
        return "";
    }

    /** First plain .mp4 URL in a JSON blob (fb graph pages, pinterest lists). */
    private static String firstMp4In(String html) {
        Matcher m = P_MP4_ANY.matcher(html);
        while (m.find()) {
            String u = unescapeJson(m.group());
            if (u.contains(".mp4") && !u.contains("fallback") && !u.contains("cover")) return u;
        }
        return null;
    }

    // ---------------------------- Vimeo ----------------------------

    /**
     * Vimeo public videos: the player config endpoint serves progressive MP4
     * renditions with no auth, keyed by the numeric id in the URL. Titles come
     * from the public oEmbed endpoint.
     */
    static VideoInfo vimeo(String url, Context ctx) throws Exception {
        final String full = url.startsWith("http") ? url : "https://" + url;
        return runChain(ctx, "vimeo",
                new Backend("vm-config", () -> vimeoViaConfig(full, false)),
                new Backend("vm-relay", () -> vimeoViaConfig(full, true)));
    }

    private static VideoInfo vimeoViaConfig(String pageUrl, boolean viaRelay) throws Exception {
        Matcher m = P_VIMEO_ID.matcher(pageUrl);
        if (!m.find()) throw new Exception("مفيش رقم فيديو فيميو في الرابط");
        String id = m.group(1);
        String title = "";
        String thumb = null;
        try {
            String oe = HttpUtil.getString(
                    "https://vimeo.com/api/oembed.json?url=" + URLEncoder.encode(pageUrl, "UTF-8"),
                    HttpUtil.rotateUa("vimeo"));
            JSONObject o = new JSONObject(oe);
            title = o.optString("title", "");
            thumb = o.optString("thumbnail_url", null);
        } catch (Exception ignored) { /* title is cosmetic — config is the real target */ }
        String cfgUrl = "https://player.vimeo.com/video/" + id + "/config";
        String cfg;
        if (viaRelay) {
            HttpUtil.FetchResult r = HttpUtil.getRelayed(cfgUrl, HttpUtil.rotateUa("vimeo"), null,
                    quietMode("vimeo"));
            cfg = r.text();
        } else {
            cfg = fetchWithHeaders(cfgUrl, HttpUtil.rotateUa("vimeo"),
                    singleHeader("referer", "https://player.vimeo.com/"));
        }
        JSONObject c = new JSONObject(cfg);
        JSONObject req = c.optJSONObject("request");
        JSONArray files = req == null ? null : req.optJSONObject("files") == null
                ? null : req.optJSONObject("files").optJSONArray("progressive");
        if (files == null || files.length() == 0) {
            // fallback: extract any encoded mp4 the config carries
            String u = firstMp4In(cfg);
            if (isBlank(u)) throw new Exception("فيميو رجّع مفيش ملفات قابلة للتحميل");
            return new VideoInfo(u, title, "https://vimeo.com/", thumb);
        }
        String best = "";
        int bestW = -1;
        for (int i = 0; i < files.length(); i++) {
            JSONObject f = files.optJSONObject(i);
            if (f == null) continue;
            int w = f.optInt("width", 0);
            String fu = f.optString("url", "");
            if (w >= bestW && !isBlank(fu)) { bestW = w; best = fu; }
        }
        if (isBlank(best)) throw new Exception("فيميو رجّع مفيش ملفات قابلة للتحميل");
        return new VideoInfo(best, title, "https://vimeo.com/", thumb);
    }

    // ---------------------------- Pinterest ----------------------------

    /**
     * Pinterest video pins: pin.it short links resolve, then the pin page
     * carries the V_720P/V_480P progressive list (plus og:video fallbacks).
     */
    static VideoInfo pinterest(String url, Context ctx) throws Exception {
        final String target = normalizePinterest(url);
        return runChain(ctx, "pinterest",
                new Backend("pin-html", () ->
                        pinFromHtml(fetchWithHeaders(target, HttpUtil.rotateUa("pinterest"),
                                singleHeader("referer", "https://www.pinterest.com/")), target)),
                new Backend("pin-relay", () -> {
                    HttpUtil.FetchResult r = HttpUtil.getRelayed(target, uaFbhit(), null,
                            quietMode("pinterest"));
                    return pinFromHtml(r.text(), r.finalUrl);
                }));
    }

    /** pin.it and pinterest.com-any-domain links → the canonical pin page. */
    private static String normalizePinterest(String url) {
        if (url == null) return url;
        String u = url.startsWith("http") ? url : "https://" + url;
        try {
            HttpUtil.FetchResult r = HttpUtil.get(u, HttpUtil.rotateUa("pinterest"));
            if (r != null && r.finalUrl != null && r.finalUrl.contains("pinterest.")) return r.finalUrl;
        } catch (Exception ignored) {}
        return u;
    }

    private static VideoInfo pinFromHtml(String html, String pageUrl) throws Exception {
        if (isBlank(html)) throw new Exception("صفحة بينترست فاضية");
        String u = null;
        Matcher m = P_PIN_720.matcher(html);
        if (m.find()) u = unescapeJson(m.group(1));
        if (isBlank(u)) { m = P_OG_VIDEO_SECURE.matcher(html); if (m.find()) u = htmlUnescape(m.group(1)); }
        if (isBlank(u)) { m = P_OG_VIDEO.matcher(html); if (m.find()) u = htmlUnescape(m.group(1)); }
        if (isBlank(u)) u = firstMp4In(html);
        if (isBlank(u)) throw new Exception("البن التهدين مش فيديو أو محتاج تسجيل دخول");
        return new VideoInfo(u, ogTitle(html), "https://www.pinterest.com/");
    }

    // ---------------------------- Reddit (v3.4) ----------------------------

    /**
     * Reddit public posts: the .json suffix on any post URL returns the full
     * media tree with no auth. GIF posts expose a silent MP4 variant, images
     * resolve to i.redd.it, and v.redd.it videos download their fallback MP4
     * (the platform splits audio into HLS — the file is video-only; the title
     * carries a note so the user knows before sharing).
     */
    static VideoInfo reddit(String url, Context ctx) throws Exception {
        final String full = url.startsWith("http") ? url : "https://" + url;
        return runChain(ctx, "reddit",
                new Backend("rd-json", () -> redditViaJson(full, false)),
                new Backend("rd-relay", () -> redditViaJson(full, true)));
    }

    private static VideoInfo redditViaJson(String postUrl, boolean viaRelay) throws Exception {
        Matcher m = java.util.regex.Pattern.compile(
                "reddit\\.com/(?:r/[^/]+/)?comments/([A-Za-z0-9]+)").matcher(postUrl);
        if (!m.find()) {
            // v.redd.it short link → resolve to the comments page first
            HttpUtil.FetchResult rr = HttpUtil.get(postUrl, HttpUtil.rotateUa("reddit"));
            if (rr != null && rr.finalUrl != null) m.reset(rr.finalUrl);
            if (!m.find()) throw new Exception("مش لاقي رقم البوست في رابط ريدت");
        }
        String jsonUrl = "https://www.reddit.com/comments/" + m.group(1) + ".json?raw_json=1";
        String body;
        if (viaRelay) {
            HttpUtil.FetchResult r = HttpUtil.getRelayed(jsonUrl, HttpUtil.rotateUa("reddit"),
                    null, quietMode("reddit"));
            body = r.text();
        } else {
            body = HttpUtil.getString(jsonUrl, HttpUtil.rotateUa("reddit"));
        }
        JSONArray arr = new JSONArray(body);
        JSONObject post = arr.optJSONObject(0).optJSONObject("data")
                .optJSONArray("children").optJSONObject(0).optJSONObject("data");
        if (post == null) throw new Exception("رد ريدت بدون بيانات");
        String title = post.optString("title", "");
        JSONObject media = post.optJSONObject("media");
        JSONObject secure = post.optJSONObject("secure_media");
        JSONObject rv = null;
        if (media != null && media.has("reddit_video")) rv = media.optJSONObject("reddit_video");
        if (rv == null && secure != null && secure.has("reddit_video")) rv = secure.optJSONObject("reddit_video");
        if (rv == null && post.optJSONObject("crosspost_parent_list") != null
                && post.optJSONArray("crosspost_parent_list").length() > 0) {
            JSONObject xp = post.optJSONArray("crosspost_parent_list").optJSONObject(0);
            JSONObject xm = xp == null ? null : xp.optJSONObject("secure_media");
            if (xm != null && xm.has("reddit_video")) rv = xm.optJSONObject("reddit_video");
        }
        // 1) video posts: fallback MP4 (video-only track — honest note in title)
        if (rv != null) {
            String fu = rv.optString("fallback_url", "");
            if (!isBlank(fu)) {
                return new VideoInfo(fu, title + " (فيديو ريدت بدون صوت)", "https://www.reddit.com/");
            }
        }
        // 2) gallery / single image / gif variants
        String best = null;
        JSONObject pm = post.optJSONObject("media_metadata");
        if (pm != null) {
            for (java.util.Iterator<String> it = pm.keys(); it.hasNext() && isBlank(best); ) {
                JSONObject item = pm.optJSONObject(it.next());
                JSONObject sv = item == null ? null : item.optJSONObject("s");
                if (sv == null) continue;
                String cand = sv.optString("gif", "");
                if (isBlank(cand)) cand = sv.optString("mp4", "");
                if (isBlank(cand)) cand = sv.optString("u", "");
                if (!isBlank(cand)) best = cand.replace("&amp;", "&");
            }
        }
        if (isBlank(best)) {
            JSONObject preview = post.optJSONObject("preview");
            JSONArray imgs = preview == null ? null : preview.optJSONArray("images");
            if (imgs != null && imgs.length() > 0) {
                JSONObject img = imgs.optJSONObject(0);
                JSONObject variants = img == null ? null : img.optJSONObject("variants");
                JSONObject gif = variants == null ? null : variants.optJSONObject("gif");
                JSONObject mp4v = variants == null ? null : variants.optJSONObject("mp4");
                if (gif != null) best = gif.optJSONObject("source").optString("url", "");
                if (isBlank(best) && mp4v != null) best = mp4v.optJSONObject("source").optString("url", "");
                if (isBlank(best) && img != null) {
                    best = img.optJSONObject("source").optString("url", "");
                }
            }
        }
        if (isBlank(best)) best = post.optString("url_overridden_by_dest", "");
        if (isBlank(best)) throw new Exception("البوست مش فيه وسائط قابلة للتحميل");
        if (best.endsWith(".gif")) return new VideoInfo(best.replace(".gif", ".mp4"),
                title, "https://www.reddit.com/");
        return new VideoInfo(best, title, "https://www.reddit.com/");
    }

    // ---------------------------- Likee (v3.4) ----------------------------

    /**
     * Likee public videos: the page's postPanel JSON carries videoUrl /
     * video_url entries on likee.video CDN — best-effort scrape with UA
     * rotation and the relay layer as backup.
     */
    static VideoInfo likee(String url, Context ctx) throws Exception {
        final String full = normalizeLikee(url);
        return runChain(ctx, "likee",
                new Backend("lk-html", () ->
                        likeeFromHtml(fetchWithHeaders(full, HttpUtil.rotateUa("likee"),
                                singleHeader("referer", "https://likee.video/")), full)),
                new Backend("lk-relay", () -> {
                    HttpUtil.FetchResult r = HttpUtil.getRelayed(full, uaFbhit(), null,
                            quietMode("likee"));
                    return likeeFromHtml(r.text(), r.finalUrl);
                }));
    }

    /** likee short links (l.likee.video) → the canonical likee.video page. */
    private static String normalizeLikee(String url) {
        if (url == null) return url;
        String u = url.startsWith("http") ? url : "https://" + url;
        try {
            HttpUtil.FetchResult r = HttpUtil.get(u, HttpUtil.rotateUa("likee"));
            if (r != null && r.finalUrl != null && r.finalUrl.contains("likee")) return r.finalUrl;
        } catch (Exception ignored) {}
        return u;
    }

    private static VideoInfo likeeFromHtml(String html, String pageUrl) throws Exception {
        if (isBlank(html)) throw new Exception("صفحة لايك فاضية");
        String u = null;
        Matcher m = java.util.regex.Pattern.compile(
                "\"videoUrl\"\\s*:\\s*\"([^\"]+)\"").matcher(html);
        if (m.find()) u = unescapeJson(m.group(1));
        if (isBlank(u)) {
            m = java.util.regex.Pattern.compile(
                    "\"video_url\"\\s*:\\s*\"([^\"]+)\"").matcher(html);
            if (m.find()) u = unescapeJson(m.group(1));
        }
        if (isBlank(u)) { m = P_OG_VIDEO_SECURE.matcher(html); if (m.find()) u = htmlUnescape(m.group(1)); }
        if (isBlank(u)) { m = P_OG_VIDEO.matcher(html); if (m.find()) u = htmlUnescape(m.group(1)); }
        if (isBlank(u)) u = firstMp4In(html);
        if (isBlank(u)) throw new Exception("فشل الاستخراج من لايك — اتأكد إن الفيديو عام");
        return new VideoInfo(u, ogTitle(html), "https://likee.video/");
    }

    // ---------------------------- Streamable (v3.5) ----------------------------

    /**
     * Streamable public videos: api.streamable.com/videos/{id} returns a clean
     * JSON with every MP4 rendition (no auth). Best rendition = tallest MP4.
     */
    static VideoInfo streamable(String url, Context ctx) throws Exception {
        Matcher m = java.util.regex.Pattern.compile(
                "streamable\\.com/([A-Za-z0-9]+)").matcher(url);
        if (!m.find()) throw new Exception("مش لاقي معرف الفيديو في رابط ستريمابل");
        final String api = "https://api.streamable.com/videos/" + m.group(1);
        return runChain(ctx, "streamable",
                new Backend("sb-api", () -> streamableFromJson(HttpUtil.getString(api,
                        HttpUtil.rotateUa("streamable")))),
                new Backend("sb-relay", () -> {
                    HttpUtil.FetchResult r = HttpUtil.getRelayed(api,
                            HttpUtil.rotateUa("streamable"), null, quietMode("streamable"));
                    return streamableFromJson(r.text());
                }));
    }

    private static VideoInfo streamableFromJson(String body) throws Exception {
        if (isBlank(body)) throw new Exception("رد ستريمابل فاضي");
        JSONObject j = new JSONObject(body);
        String title = j.optString("title", "");
        JSONObject files = j.optJSONObject("files");
        if (files == null) throw new Exception("الفيديو مش متاح — خاص أو اتشال");
        String best = null;
        long bestH = -1;
        for (java.util.Iterator<String> it = files.keys(); it.hasNext(); ) {
            JSONObject f = files.optJSONObject(it.next());
            if (f == null) continue;
            String u = f.optString("url", "");
            String fmt = f.optString("format", "mp4");
            if (isBlank(u) || !"mp4".equals(fmt)) continue;
            long h = f.optLong("height", 0);
            if (h > bestH) { bestH = h; best = u; }
        }
        if (isBlank(best)) throw new Exception("مفيش ملف MP4 متاح للفيديو ده");
        return new VideoInfo(best, title, "https://streamable.com/");
    }

    // ---------------------------- Tumblr (v3.5) ----------------------------

    /**
     * Tumblr public posts: the page carries og:video / direct media.tumblr.com
     * MP4s, audio posts embed MP3/M4A files, and videos often live inside an
     * iframe (tumblr.com/video/{blog}/{id}) that gets fetched as a backup.
     */
    static VideoInfo tumblr(String url, Context ctx) throws Exception {
        final String full = url.startsWith("http") ? url : "https://" + url;
        return runChain(ctx, "tumblr",
                new Backend("tb-html", () -> tumblrFromHtml(fetchWithHeaders(full,
                        HttpUtil.rotateUa("tumblr"),
                        singleHeader("referer", "https://www.tumblr.com/")), full)),
                new Backend("tb-relay", () -> {
                    HttpUtil.FetchResult r = HttpUtil.getRelayed(full, uaFbhit(), null,
                            quietMode("tumblr"));
                    return tumblrFromHtml(r.text(), r.finalUrl);
                }));
    }

    private static VideoInfo tumblrFromHtml(String html, String pageUrl) throws Exception {
        if (isBlank(html)) throw new Exception("صفحة تمبلر فاضية");
        // audio posts first — the file itself is the audio track
        Matcher m = P_TUMBLR_AUDIO.matcher(html);
        if (m.find()) {
            VideoInfo v = new VideoInfo(unescapeJson(m.group(1)), ogTitle(html),
                    "https://www.tumblr.com/");
            v.kind = "audio";
            return v;
        }
        String u = null;
        m = P_OG_VIDEO_SECURE.matcher(html); if (m.find()) u = htmlUnescape(m.group(1));
        if (isBlank(u)) { m = P_OG_VIDEO.matcher(html); if (m.find()) u = htmlUnescape(m.group(1)); }
        if (isBlank(u)) u = firstMp4In(html);
        if (isBlank(u)) { m = P_TUMBLR_MEDIA.matcher(html); if (m.find()) u = unescapeJson(m.group(1)); }
        // the video usually lives in an iframe — fetch that page too
        if (isBlank(u)) {
            m = P_TUMBLR_IFRAME.matcher(html);
            if (m.find()) {
                String iframe = "https://www.tumblr.com/video/" + m.group(1) + "/"
                        + m.group(2) + "/700/";
                try {
                    String ih = fetchWithHeaders(iframe, HttpUtil.rotateUa("tumblr"),
                            singleHeader("referer", "https://www.tumblr.com/"));
                    m = P_OG_VIDEO_SECURE.matcher(ih);
                    if (m.find()) u = htmlUnescape(m.group(1));
                    if (isBlank(u)) u = firstMp4In(ih);
                } catch (Exception ignored) {}
            }
        }
        if (isBlank(u)) throw new Exception("فشل الاستخراج من تمبلر — اتأكد إن البوست عام");
        return new VideoInfo(u, ogTitle(html), "https://www.tumblr.com/");
    }

    // ---------------------------- Network doctor (v3.3, extended v3.4) ----------------------------

    /**
     * Lightweight reachability check per platform + the relay layer — one HTTP
     * status probe each, no media. Returns ready-to-render status lines.
     */
    public static String[] networkProbe() {
        String[] hosts = {
                "تيك توك|https://www.tiktok.com/",
                "تويتر/X|https://api.x.com/1.1/guest/activate.json",
                "انستجرام|https://www.instagram.com/",
                "فيسبوك|https://mbasic.facebook.com/",
                "فيميو|https://vimeo.com/",
                "بينترست|https://www.pinterest.com/",
                "ريدت|https://www.reddit.com/",
                "لايك|https://likee.video/",
                "ستريمابل|https://api.streamable.com/",
                "تمبلر|https://www.tumblr.com/"
        };
        String[] out = new String[hosts.length + 1];
        for (int i = 0; i < hosts.length; i++) {
            String[] parts = hosts[i].split("\\|", 2);
            out[i] = parts[0] + ": " + probeHost(parts[1]);
        }
        int cooled = HttpUtil.coolingRelays();
        out[hosts.length] = "بروكسيات مضاد الحجب: "
                + (cooled == 0 ? "الكل جاهز ✓" : cooled + " في فترة تبريد");
        return out;
    }

    private static String probeHost(String url) {
        try {
            HttpURLConnection c = HttpUtil.open(url, HttpUtil.rotateUa("probe"), 6000);
            c.setRequestMethod("GET");
            int code = c.getResponseCode();
            c.disconnect();
            if (code >= 200 && code < 400) return "شغال ✓";
            if (code == 403 || code == 429) return "محجوب مؤقتًا (" + code + ")";
            return "رد " + code;
        } catch (Exception e) {
            return "مش واصل — افحص النت";
        }
    }

    private static boolean isBlank(String s) { return s == null || s.trim().length() == 0; }
}
