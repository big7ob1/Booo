package zs.videosaver;

import android.content.Context;

import java.util.List;

/**
 * v6.5 — the platform plugin contract (#10 of the architecture list).
 *
 * One interface every extraction source implements, one registry that owns
 * them all. Adding a platform = one small class + one registry line; the
 * dispatcher (Extractors.doResolve) never learns a new if-branch, the chain
 * key falls out of the plugin itself, and quality variants are optional
 * (the default throws and callers fall back to the single best rendition).
 *
 * The heavy shared machinery — backend chains, bans/cooling, pacing, the
 * resolve cache, relays — stays in Extractors as the toolbox the plugins
 * call into; rules for every plugin come live from RuleBook (OTA rules).
 */
public interface Plugin {

    /** Which platform this plugin owns. */
    LinkDetector.Platform platform();

    /** Stable chain/rules key, e.g. "tiktok" (mirrors Extractors.chainKey). */
    String key();

    /** Resolve a page URL into a playable VideoInfo. */
    Extractors.VideoInfo resolve(String url, Context ctx) throws Exception;

    /**
     * Multiple renditions for the quality picker (best first) — optional;
     * throwing here means "single quality, the resolve result is the best".
     */
    default List<Extractors.Variant> variants(String url, Context ctx) throws Exception {
        throw new Exception("مفيش جودات متعددة للمنصة دي — الافتراضي هو الأفضل");
    }
}
