package zs.videosaver;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * v6.5 — the plugin registry. Every supported platform registers exactly one
 * plugin here; Extractors resolves through the registry instead of an
 * if-ladder. A new platform in the future = a tiny class + one add() —
 * nothing else in the app changes.
 */
public final class Plugins {

    private Plugins() {}

    // ============================ the registry ============================

    private static final List<Plugin> ALL = new ArrayList<>();

    static {
        add(new TikTokPlugin());
        add(new TwitterPlugin());
        add(new InstagramPlugin());
        add(new FacebookPlugin());
        add(new VimeoPlugin());
        add(new PinterestPlugin());
        add(new RedditPlugin());
        add(new LikeePlugin());
        add(new StreamablePlugin());
        add(new TumblrPlugin());
        add(new YouTubePlugin());
    }

    private static void add(Plugin p) {
        ALL.add(p);
    }

    /** All registered plugins (front-to-back, no filtering). */
    public static List<Plugin> all() {
        return new ArrayList<>(ALL);
    }

    /** The plugin that owns a platform, or null. */
    public static Plugin forPlatform(LinkDetector.Platform p) {
        for (Plugin pl : ALL) if (pl.platform() == p) return pl;
        return null;
    }

    /** The plugin behind a chain key ("tiktok"), or null. */
    public static Plugin forKey(String chainKey) {
        for (Plugin pl : ALL) if (pl.key().equals(chainKey)) return pl;
        return null;
    }

    // ============================ the plugins ============================
    // Thin owners: matching/identity lives here, the shared extraction
    // machinery stays in Extractors and reads its knobs from RuleBook.

    public static final class TikTokPlugin implements Plugin {
        @Override public LinkDetector.Platform platform() { return LinkDetector.Platform.TIKTOK; }
        @Override public String key() { return "tiktok"; }
        @Override public Extractors.VideoInfo resolve(String url, Context ctx) throws Exception {
            return Extractors.tikTok(url, ctx);
        }
        @Override public List<Extractors.Variant> variants(String url, Context ctx) throws Exception {
            return Extractors.tikTokVariants(url);
        }
    }

    public static final class TwitterPlugin implements Plugin {
        @Override public LinkDetector.Platform platform() { return LinkDetector.Platform.TWITTER; }
        @Override public String key() { return "twitter"; }
        @Override public Extractors.VideoInfo resolve(String url, Context ctx) throws Exception {
            return Extractors.twitter(url, ctx);
        }
        @Override public List<Extractors.Variant> variants(String url, Context ctx) throws Exception {
            return Extractors.twitterVariants(url);
        }
    }

    public static final class InstagramPlugin implements Plugin {
        @Override public LinkDetector.Platform platform() { return LinkDetector.Platform.INSTAGRAM; }
        @Override public String key() { return "instagram"; }
        @Override public Extractors.VideoInfo resolve(String url, Context ctx) throws Exception {
            return Extractors.instagram(url, ctx);
        }
        @Override public List<Extractors.Variant> variants(String url, Context ctx) throws Exception {
            return Extractors.instagramVariants(url, ctx);
        }
    }

    public static final class FacebookPlugin implements Plugin {
        @Override public LinkDetector.Platform platform() { return LinkDetector.Platform.FACEBOOK; }
        @Override public String key() { return "facebook"; }
        @Override public Extractors.VideoInfo resolve(String url, Context ctx) throws Exception {
            return Extractors.facebook(url, ctx);
        }
    }

    public static final class VimeoPlugin implements Plugin {
        @Override public LinkDetector.Platform platform() { return LinkDetector.Platform.VIMEO; }
        @Override public String key() { return "vimeo"; }
        @Override public Extractors.VideoInfo resolve(String url, Context ctx) throws Exception {
            return Extractors.vimeo(url, ctx);
        }
    }

    public static final class PinterestPlugin implements Plugin {
        @Override public LinkDetector.Platform platform() { return LinkDetector.Platform.PINTEREST; }
        @Override public String key() { return "pinterest"; }
        @Override public Extractors.VideoInfo resolve(String url, Context ctx) throws Exception {
            return Extractors.pinterest(url, ctx);
        }
    }

    public static final class RedditPlugin implements Plugin {
        @Override public LinkDetector.Platform platform() { return LinkDetector.Platform.REDDIT; }
        @Override public String key() { return "reddit"; }
        @Override public Extractors.VideoInfo resolve(String url, Context ctx) throws Exception {
            return Extractors.reddit(url, ctx);
        }
    }

    public static final class LikeePlugin implements Plugin {
        @Override public LinkDetector.Platform platform() { return LinkDetector.Platform.LIKEE; }
        @Override public String key() { return "likee"; }
        @Override public Extractors.VideoInfo resolve(String url, Context ctx) throws Exception {
            return Extractors.likee(url, ctx);
        }
    }

    public static final class StreamablePlugin implements Plugin {
        @Override public LinkDetector.Platform platform() { return LinkDetector.Platform.STREAMABLE; }
        @Override public String key() { return "streamable"; }
        @Override public Extractors.VideoInfo resolve(String url, Context ctx) throws Exception {
            return Extractors.streamable(url, ctx);
        }
    }

    public static final class TumblrPlugin implements Plugin {
        @Override public LinkDetector.Platform platform() { return LinkDetector.Platform.TUMBLR; }
        @Override public String key() { return "tumblr"; }
        @Override public Extractors.VideoInfo resolve(String url, Context ctx) throws Exception {
            return Extractors.tumblr(url, ctx);
        }
    }

    public static final class YouTubePlugin implements Plugin {
        @Override public LinkDetector.Platform platform() { return LinkDetector.Platform.YOUTUBE; }
        @Override public String key() { return "youtube"; }
        @Override public Extractors.VideoInfo resolve(String url, Context ctx) throws Exception {
            return Extractors.youtube(url, ctx);
        }
        @Override public List<Extractors.Variant> variants(String url, Context ctx) throws Exception {
            return Extractors.youtubeVariants(url);
        }
    }
}
