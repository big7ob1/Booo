package zs.videosaver.engine;

import java.util.ArrayList;
import java.util.List;

/**
 * HyperDownload 3.0 — HLS playlist intelligence (v7.0, §6).
 * Parses master playlists (variant discovery) and media playlists (segments,
 * init maps, byteranges, live/endlist detection). Pure string parsing —
 * no android imports, JVM-testable.
 */
public final class M3U8 {

    public static class Variant {
        public String url;        // absolute
        public long bandwidth;    // bits/s
        public int width, height;
        public String codecs;
        public String toString() { return url + " @" + bandwidth + " (" + width + "x" + height + ")"; }
    }

    public static class MediaPlaylist {
        public List<String> segments = new ArrayList<>();     // absolute URLs
        public List<long[]> byteRanges = new ArrayList<>();   // parallel: {offset,length} or null
        public String initUri;                                // EXT-X-MAP (fMP4 init segment)
        public double durationSec;
        public boolean live;                                  // no EXT-X-ENDLIST
    }

    private static String attr(String line, String key) {
        int k = line.indexOf(key + "=");
        if (k < 0) return null;
        k += key.length() + 1;
        if (k >= line.length()) return null;
        if (line.charAt(k) == '"') {
            int e = line.indexOf('"', k + 1);
            return e < 0 ? null : line.substring(k + 1, e);
        }
        int e = line.indexOf(',', k);
        return e < 0 ? line.substring(k).trim() : line.substring(k, e).trim();
    }

    private static String abs(String base, String ref) {
        try { return new java.net.URL(new java.net.URL(base), ref).toString(); }
        catch (Exception e) { return ref; }
    }

    /** True when the body looks like an M3U8 playlist. */
    public static boolean looksLike(String body) {
        return body != null && body.contains("#EXTM3U");
    }

    /** Parse a master playlist → variants sorted by bandwidth desc. Empty = it's a media playlist. */
    public static List<Variant> parseMaster(String body, String baseUrl) {
        List<Variant> out = new ArrayList<>();
        if (body == null) return out;
        String[] lines = body.replace("\r", "").split("\n");
        for (int i = 0; i < lines.length; i++) {
            String L = lines[i].trim();
            if (L.startsWith("#EXT-X-STREAM-INF")) {
                String uri = null;
                for (int j = i + 1; j < lines.length; j++) {
                    String nx = lines[j].trim();
                    if (nx.length() > 0 && !nx.startsWith("#")) { uri = nx; i = j; break; }
                }
                if (uri == null) continue;
                Variant v = new Variant();
                v.url = abs(baseUrl, uri);
                try { v.bandwidth = (long) Double.parseDouble(s(attr(L, "BANDWIDTH"), "0")); }
                catch (Exception e) { v.bandwidth = 0; }
                String res = attr(L, "RESOLUTION");
                if (res != null && res.contains("x")) {
                    String[] wh = res.split("x");
                    try { v.width = Integer.parseInt(wh[0].trim()); } catch (Exception ignore) {}
                    try { v.height = Integer.parseInt(wh[1].trim()); } catch (Exception ignore) {}
                }
                v.codecs = attr(L, "CODECS");
                out.add(v);
            }
        }
        out.sort((a, b) -> Long.compare(b.bandwidth, a.bandwidth));
        return out;
    }

    private static String s(String v, String d) { return v == null ? d : v; }

    /** Parse a media playlist → ordered segments with byte ranges and init map. */
    public static MediaPlaylist parseMedia(String body, String baseUrl) {
        MediaPlaylist p = new MediaPlaylist();
        if (body == null) return p;
        String[] lines = body.replace("\r", "").split("\n");
        double dur = 0;
        String pendingRange = null;
        for (int i = 0; i < lines.length; i++) {
            String L = lines[i].trim();
            if (L.startsWith("#EXTINF:")) {
                try { dur += Double.parseDouble(L.substring(8).split(",")[0]); } catch (Exception ignore) {}
                // next non-comment line is the segment URI
                for (int j = i + 1; j < lines.length; j++) {
                    String nx = lines[j].trim();
                    if (nx.length() == 0) continue;
                    if (nx.startsWith("#")) {
                        if (nx.startsWith("#EXT-X-BYTERANGE:")) pendingRange = nx.substring(17);
                        continue;
                    }
                    p.segments.add(abs(baseUrl, nx));
                    if (pendingRange != null) {
                        p.byteRanges.add(parseByteRange(pendingRange, p.byteRanges.size()));
                        pendingRange = null;
                    } else p.byteRanges.add(null);
                    i = j;
                    break;
                }
            } else if (L.startsWith("#EXT-X-MAP:")) {
                String u = attr(L, "URI");
                if (u != null) p.initUri = abs(baseUrl, u);
            } else if (L.startsWith("#EXT-X-ENDLIST")) {
                p.live = false;
            } else if (L.startsWith("#EXT-X-BYTERANGE:") && !p.segments.isEmpty()
                    && p.byteRanges.get(p.byteRanges.size() - 1) == null) {
                long[] r = parseByteRange(L.substring(17), p.byteRanges.size() - 1);
                p.byteRanges.set(p.byteRanges.size() - 1, r);
            }
        }
        p.durationSec = dur;
        p.live = p.segments.isEmpty() ? false : p.live;
        return p;
    }

    /** "#EXT-X-BYTERANGE:<len>[@<offset>]" — offset omitted means next byte after previous. */
    private static long[] parseByteRange(String spec, int idx) {
        try {
            String[] parts = spec.split("@");
            long len = Long.parseLong(parts[0].trim());
            if (parts.length == 2) return new long[]{Long.parseLong(parts[1].trim()), len};
            return new long[]{-1, len}; // offset unknown → caller tracks running offset
        } catch (Exception e) { return null; }
    }

    /** Full resolution flow: master → best variant → fetch its media playlist. */
    public interface BodyFetcher { String fetch(String url) throws Exception; }

    public static MediaPlaylist resolveBest(String playlistUrl, String body, BodyFetcher f) throws Exception {
        List<Variant> vs = parseMaster(body, playlistUrl);
        if (vs.isEmpty()) return parseMedia(body, playlistUrl); // already a media playlist
        // best = highest bandwidth (first after sort); skip audio-only when a muxed exists
        Variant best = vs.get(0);
        for (Variant v : vs) {
            if (v.codecs != null && v.codecs.contains("mp4a") && !(v.codecs.contains("avc")
                    || v.codecs.contains("hvc") || v.codecs.contains("av01"))) continue; // audio-only
            best = v; break;
        }
        String inner = f.fetch(best.url);
        return parseMedia(inner, best.url);
    }

    private M3U8() {}
}
