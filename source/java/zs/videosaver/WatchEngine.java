package zs.videosaver;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * v5.0 (ج1) — "latest posts" feed for a watched account, per platform.
 * Every fetcher returns page URLs (newest first) that the normal resolve
 * chain can already download; it never extracts media itself. Failures throw
 * with a short Arabic message — the service collects them per account.
 *
 * Supported today: Instagram (web profile JSON/HTML, rides the built-in
 * browser session), TikTok (profile HTML), Reddit (submitted JSON),
 * Pinterest (profile pins), Tumblr (blog RSS).
 */
final class WatchEngine {
    private WatchEngine() {}

    private static final Pattern IG_SC = Pattern.compile(
            "shortcode\":\"([A-Za-z0-9_-]{5,})\"|/(?:p|reel|tv)/([A-Za-z0-9_-]{5,})");
    private static final Pattern TT_ID = Pattern.compile(
            "\"video/([0-9]{10,})\"|/@[A-Za-z0-9._-]+/video/([0-9]{10,})|\"id\":\"([0-9]{15,22})\"");
    private static final Pattern RD_PERMA = Pattern.compile(
            "\"permalink\":\"(/r/[^\"]+|/user/[^\"]+)\"");
    private static final Pattern PIN_ID = Pattern.compile("/pin/([0-9]{6,})");
    private static final Pattern TUMBLR_POST = Pattern.compile(
            "<link>(https?://[A-Za-z0-9.-]*tumblr\\.com/post/[0-9]+[^<\\s]*)</link>");

    /** Returns newest-first page URLs; empty list = account reachable but silent. */
    static List<String> fetchLatest(android.content.Context ctx, String plat,
            String handle, int max) throws Exception {
        if (plat.equals("INSTAGRAM")) return instagram(ctx, handle, max);
        if (plat.equals("TIKTOK")) return tiktok(ctx, handle, max);
        if (plat.equals("REDDIT")) return reddit(ctx, handle, max);
        if (plat.equals("PINTEREST")) return pinterest(ctx, handle, max);
        if (plat.equals("TUMBLR")) return tumblr(ctx, handle, max);
        throw new Exception(ctx.getString(R.string.c_wen_unsupported,
                LinkDetector.platformName(plat)));
    }

    // ---- Instagram: web profile API (rides the browser session cookies),
    //      HTML shortcodes as fallback ----
    private static List<String> instagram(android.content.Context ctx, String handle, int max) throws Exception {
        String body = "";
        try {
            java.net.HttpURLConnection c = HttpUtil.open(
                    "https://www.instagram.com/api/v1/users/web_profile_info/?username="
                            + handle, HttpUtil.UA_MOBILE, 15000);
            c.setRequestProperty("x-ig-app-id", "936619743392459");
            c.setRequestProperty("Accept", "*/*");
            int code = c.getResponseCode();
            HttpUtil.storeCookies("https://www.instagram.com/", c);
            if (code == 200) {
                java.io.InputStream in = c.getInputStream();
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                in.close();
                body = bos.toString("UTF-8");
            } else {
                c.disconnect();
            }
        } catch (Exception ignored) {}
        if (body.contains("\"shortcode\"")) {
            List<String> out = new ArrayList<>();
            Matcher m = IG_SC.matcher(body);
            while (m.find() && out.size() < max) {
                String sc = m.group(1) != null ? m.group(1) : m.group(2);
                if (sc == null || sc.length() < 5) continue;
                // reels and photos share /p/ and /reel/ — the resolver handles both
                out.add("https://www.instagram.com/reel/" + sc + "/");
            }
            if (!out.isEmpty()) return out;
        }
        String html = HttpUtil.getString(
                "https://www.instagram.com/" + handle + "/", HttpUtil.UA_MOBILE);
        List<String> out = new ArrayList<>();
        Matcher m = IG_SC.matcher(html);
        while (m.find() && out.size() < max) {
            String sc = m.group(1) != null ? m.group(1) : m.group(2);
            if (sc == null || sc.length() < 5) continue;
            out.add("https://www.instagram.com/reel/" + sc + "/");
        }
        if (out.isEmpty()) throw new Exception(ctx.getString(R.string.c_wen_ig_empty, handle));
        return out;
    }

    // ---- TikTok: profile page video ids ----
    private static List<String> tiktok(android.content.Context ctx, String handle, int max) throws Exception {
        String html = HttpUtil.getString(
                "https://www.tiktok.com/@" + handle, HttpUtil.UA_MOBILE);
        List<String> out = new ArrayList<>();
        Matcher m = TT_ID.matcher(html);
        while (m.find() && out.size() < max) {
            String id = m.group(1) != null ? m.group(1)
                    : m.group(2) != null ? m.group(2) : m.group(3);
            if (id == null || id.length() < 10) continue;
            String url = "https://www.tiktok.com/@" + handle + "/video/" + id;
            if (!out.contains(url)) out.add(url);
        }
        if (out.isEmpty()) throw new Exception(ctx.getString(R.string.c_wen_tt_empty, handle));
        return out;
    }

    // ---- Reddit: user submissions JSON ----
    private static List<String> reddit(android.content.Context ctx, String handle, int max) throws Exception {
        String body = HttpUtil.getString(
                "https://www.reddit.com/user/" + handle + "/submitted.json?limit="
                        + Math.max(max, 8) + "&raw_json=1", HttpUtil.UA_BOT);
        List<String> out = new ArrayList<>();
        Matcher m = RD_PERMA.matcher(body);
        while (m.find() && out.size() < max) {
            out.add("https://www.reddit.com" + m.group(1).replace("\\/", "/"));
        }
        if (out.isEmpty()) throw new Exception(ctx.getString(R.string.c_wen_rd_empty, handle));
        return out;
    }

    // ---- Pinterest: profile pins ----
    private static List<String> pinterest(android.content.Context ctx, String handle, int max) throws Exception {
        String html = HttpUtil.getString(
                "https://www.pinterest.com/" + handle + "/", HttpUtil.UA_MOBILE);
        List<String> out = new ArrayList<>();
        Matcher m = PIN_ID.matcher(html);
        while (m.find() && out.size() < max) {
            String url = "https://www.pinterest.com/pin/" + m.group(1) + "/";
            if (!out.contains(url)) out.add(url);
        }
        if (out.isEmpty()) throw new Exception(ctx.getString(R.string.c_wen_pin_empty, handle));
        return out;
    }

    // ---- Tumblr: blog RSS ----
    private static List<String> tumblr(android.content.Context ctx, String handle, int max) throws Exception {
        String rss = HttpUtil.getString(
                "https://" + handle + ".tumblr.com/rss", HttpUtil.UA_BOT);
        List<String> out = new ArrayList<>();
        Matcher m = TUMBLR_POST.matcher(rss);
        while (m.find() && out.size() < max) {
            String url = m.group(1).replace("&amp;", "&");
            if (!out.contains(url)) out.add(url);
        }
        if (out.isEmpty()) throw new Exception(ctx.getString(R.string.c_wen_tum_empty, handle));
        return out;
    }
}
