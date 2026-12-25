package zs.videosaver;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Detects the platform of a pasted/shared video link and extracts ids. */
public final class LinkDetector {
    public enum Platform {
        TIKTOK, TWITTER, INSTAGRAM, FACEBOOK, VIMEO, PINTEREST, REDDIT, LIKEE,
        STREAMABLE, TUMBLR, YOUTUBE, DIRECT, UNKNOWN
    }

    private static final Pattern P_STATUS = Pattern.compile("/status(?:es)?/(\\d+)");
    private static final Pattern P_IG_CODE = Pattern.compile("/(?:p|reel|reels|tv)/([A-Za-z0-9_-]+)");
    private static final Pattern P_TT_ID = Pattern.compile("/(?:video|photo)/(\\d+)");
    /** v6.2: YouTube video id — watch / shorts / embed / live / v / youtu.be */
    private static final Pattern P_YT_ID = Pattern.compile(
            "(?:youtu\\.be/|[/.]youtube\\.com/(?:watch\\?v=|shorts/|embed/|live/|v/))([A-Za-z0-9_-]{11})");

    private LinkDetector() {}

    public static Platform detect(String url) {
        if (url == null) return Platform.UNKNOWN;
        String u = url.trim().toLowerCase();
        if (u.length() == 0) return Platform.UNKNOWN;
        if (!u.startsWith("http")) u = "https://" + u;
        if (u.contains("tiktok.com")) return Platform.TIKTOK;
        if (u.contains("twitter.com") || u.contains("//x.com") || u.contains(".x.com/")
                || u.contains("vxtwitter.com") || u.contains("fxtwitter.com")) return Platform.TWITTER;
        if (u.contains("instagram.com") || u.contains("instagr.am") || u.contains("ddinstagram.com")
                || u.contains("instagram.com/share")) return Platform.INSTAGRAM;
        // v3.3: facebook / vimeo / pinterest join the chain
        if (u.contains("facebook.com") || u.contains("fb.watch") || u.contains("fb.me")
                || u.contains("fb.gg")) return Platform.FACEBOOK;
        if (u.contains("vimeo.com")) return Platform.VIMEO;
        if (u.contains("pinterest.com") || u.contains("pin.it") || u.contains("pinterest.")) return Platform.PINTEREST;
        // v3.4: reddit / likee join the chain
        if (u.contains("reddit.com") || u.contains("redd.it")) return Platform.REDDIT;
        if (u.contains("likee.video") || u.contains("l.likee.video")) return Platform.LIKEE;
        // v3.5: streamable / tumblr join the chain
        if (u.contains("streamable.com")) return Platform.STREAMABLE;
        if (u.contains("tumblr.com")) return Platform.TUMBLR;
        // v6.2: YouTube — youtube.com, youtu.be, music.youtube.com, m.youtube.com
        if (u.contains("youtube.com") || u.contains("youtu.be")) return Platform.YOUTUBE;
        // v3.5: any direct audio file link downloads as audio, no platform needed
        if (u.matches(".*\\.(mp3|m4a|wav|ogg)(\\?.*)?$")) return Platform.DIRECT;
        return Platform.UNKNOWN;
    }

    /** v6.2: extracts the 11-char video id from any YouTube URL shape. */
    public static String youtubeId(String url) {
        if (url == null) return null;
        Matcher m = P_YT_ID.matcher(url);
        return m.find() ? m.group(1) : null;
    }

    /** Emoji badge per platform — shared by the history, the panel and the hint chip. */
    public static String platformEmoji(Platform p) {
        switch (p) {
            case TIKTOK: return "🎵";
            case TWITTER: return "🐦";
            case INSTAGRAM: return "📸";
            case FACEBOOK: return "📘";
            case VIMEO: return "🎬";
            case PINTEREST: return "📌";
            case REDDIT: return "🔴";
            case LIKEE: return "💚";
            case STREAMABLE: return "▶️";
            case TUMBLR: return "🌀";
            case YOUTUBE: return "▶";
            case DIRECT: return "🎧";
            default: return "•";
        }
    }

    /** All supported platforms in one line — settings + share text use it. */
    public static String supportedList() {
        return "تيك توك، تويتر/X، انستجرام، فيسبوك، فيميو، بينترست، ريدت، لايك، "
                + "ستريمابل، تمبلر، يوتيوب + أي رابط صوتي مباشر";
    }

    private static final Pattern P_URL_ANY = Pattern.compile(
            "(https?://|www\\.)[A-Za-z0-9._~:/?#\\[\\]@!$&'()*+,;=%-]+",
            Pattern.CASE_INSENSITIVE);

    /**
     * Every link inside pasted text, cleaned and deduped, in order — the
     * v3.4 batch mode: "الصق 5 روابط مرة واحدة" downloads them all, queued.
     */
    public static java.util.List<String> allUrls(String raw) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (raw == null || raw.trim().length() == 0) return out;
        Matcher m = P_URL_ANY.matcher(raw);
        while (m.find()) {
            String u = cleanUrl(m.group());
            if (u != null && u.length() > 10 && !out.contains(u)) out.add(u);
            if (out.size() >= 5) break; // queue cap == QUEUE_MAX
        }
        if (out.isEmpty()) {
            String single = cleanUrl(raw);
            if (single != null && single.length() > 10) out.add(single);
        }
        return out;
    }

    /**
     * Pulls the first link out of messy pasted text (share sheets love to wrap
     * the URL inside titles and quotes) so "عنوان + رابط + كلام" still works.
     */
    public static String cleanUrl(String raw) {
        if (raw == null) return null;
        String t = raw.trim();
        Matcher m = P_URL_ANY.matcher(t);
        if (!m.find()) return t;
        String found = m.group().replace("\"", "").replace("'", "").trim();
        while (found.endsWith(".") || found.endsWith(",") || found.endsWith(")")
                || found.endsWith("»") || found.endsWith("…")) {
            found = found.substring(0, found.length() - 1).trim();
        }
        return found;
    }

    public static String platformName(Platform p) {
        // v5.0: platform names follow the app language (Loc); the Arabic set
        // stays the default — English mirrors it for values-en users
        boolean en = Loc.isEnglish();
        switch (p) {
            case TIKTOK: return en ? "TikTok" : "تيك توك";
            case TWITTER: return en ? "Twitter" : "تويتر";
            case INSTAGRAM: return en ? "Instagram" : "انستجرام";
            case FACEBOOK: return en ? "Facebook" : "فيسبوك";
            case VIMEO: return en ? "Vimeo" : "فيميو";
            case PINTEREST: return en ? "Pinterest" : "بينترست";
            case REDDIT: return en ? "Reddit" : "ريدت";
            case LIKEE: return en ? "Likee" : "لايك";
            case STREAMABLE: return en ? "Streamable" : "ستريمابل";
            case TUMBLR: return en ? "Tumblr" : "تمبلر";
            case YOUTUBE: return en ? "YouTube" : "يوتيوب";
            case DIRECT: return en ? "Audio link" : "رابط صوتي";
            default: return "";
        }
    }

    /** v5.0: name lookup by the stored platform tag (watch list). */
    public static String platformName(String plat) {
        try {
            return platformName(Platform.valueOf(plat));
        } catch (Exception e) {
            return plat;
        }
    }

    public static String twitterStatusId(String url) {
        Matcher m = P_STATUS.matcher(url);
        return m.find() ? m.group(1) : null;
    }

    /** Numeric aweme id from a full tiktok.com/@user/video/123 link. */
    public static String tikTokVideoId(String url) {
        Matcher m = P_TT_ID.matcher(url);
        return m.find() ? m.group(1) : null;
    }

    public static String instagramCode(String url) {
        Matcher m = P_IG_CODE.matcher(url);
        return m.find() ? m.group(1) : null;
    }
}
