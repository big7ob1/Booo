package zs.videosaver.engine;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

/**
 * HyperDownload 3.0 — MPEG-DASH intelligence (v7.0, §6).
 * Parses MPD manifests: Period → AdaptationSet → Representation with
 * SegmentTemplate ($Number$/$Time$/$Bandwidth$/$RepresentationID$) and
 * SegmentList, plus BaseURL chaining. Uses the platform XML parser —
 * available on both Android and the JVM.
 */
public final class MPD {

    public static class Rep {
        public String id;
        public long bandwidth;
        public int width, height;
        public String mime;
        public String codecs;
        public String baseUrl;      // chained BaseURL or null
        public boolean audio;       // audio-only adaptation set
        public String init;         // resolved init URL (fMP4) or null
        public List<String> segments = new ArrayList<>();
        public String toString() { return id + " @" + bandwidth + " (" + width + "x" + height + ")"; }
    }

    public static class Plan {
        public List<Rep> reps = new ArrayList<>();
        public Rep bestVideo;
        public Rep bestAudio;
        public double durationSec;
    }

    private static String el(Node n, String name) {
        if (!(n instanceof Element)) return null;
        String v = ((Element) n).getAttribute(name);
        return v.length() == 0 ? null : v;
    }

    private static List<Element> byLocal(Element root, String local) {
        List<Element> out = new ArrayList<>();
        NodeList all = root.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++) {
            Node n = all.item(i);
            String tag = n.getNodeName();
            int c = tag.indexOf(':');
            if (c >= 0) tag = tag.substring(c + 1);
            if (tag.equalsIgnoreCase(local) && n instanceof Element) out.add((Element) n);
        }
        return out;
    }

    private static String joinUrl(String base, String ref) {
        if (ref == null) return base;
        if (ref.startsWith("http://") || ref.startsWith("https://")) return ref;
        if (base == null) return ref;
        if (base.endsWith("/")) return base + ref;
        try {
            String dir = base.substring(0, base.lastIndexOf('/') + 1);
            return dir + ref;
        } catch (Exception e) { return ref; }
    }

    /** Expand a SegmentTemplate media pattern for one representation. */
    private static List<String> expandTemplate(String mediaTmpl, String initTmpl, Rep r,
                                               long timescale, long segDur, long startNumber,
                                               long segCount, String baseUrl) {
        List<String> out = new ArrayList<>();
        if (initTmpl != null) {
            String u = initTmpl.replace("$RepresentationID$", s(r.id))
                    .replace("$Bandwidth$", String.valueOf(r.bandwidth))
                    .replace("$Time$", "0").replace("$$", "$");
            r.init = joinUrl(baseUrl, u);
        }
        if (mediaTmpl == null) return out;
        for (long n = startNumber; n < startNumber + segCount; n++) {
            long t = (n - startNumber) * segDur;
            String u = mediaTmpl.replace("$RepresentationID$", s(r.id))
                    .replace("$Bandwidth$", String.valueOf(r.bandwidth))
                    .replace("$Number$", String.valueOf(n))
                    .replace("$Time$", String.valueOf(t))
                    .replace("$$", "$");
            out.add(joinUrl(baseUrl, u));
        }
        return out;
    }

    private static String s(String v) { return v == null ? "" : v; }

    /** Parse an MPD document into a full plan with resolved segment URLs. */
    public static Plan parse(String mpdXml, String mpdUrl) throws Exception {
        Document doc = DocumentBuilderFactory.newInstance()
                .newDocumentBuilder()
                .parse(new ByteArrayInputStream(mpdXml.getBytes("UTF-8")));
        Element root = doc.getDocumentElement();
        Plan plan = new Plan();
        String mpdDur = el(root, "mediaPresentationDuration");
        if (mpdDur != null) plan.durationSec = parseIsoDuration(mpdDur);

        List<Element> periods = byLocal(root, "Period");
        Element period = periods.isEmpty() ? root : periods.get(0);
        String periodBase = joinUrl(mpdUrl, el(period, "BaseURL"));

        for (Element as : byLocal(period, "AdaptationSet")) {
            String asMime = s(el(as, "contentType")).isEmpty()
                    ? s(el(as, "mimeType")) : s(el(as, "contentType"));
            String asBase = joinUrl(periodBase, el(as, "BaseURL"));
            // AdaptationSet-level SegmentTemplate (representation may override)
            List<Element> asTl = byLocal(as, "SegmentTemplate");
            Element asT = asTl.isEmpty() ? null : asTl.get(0);
            long asTs = asT == null ? 1 : num(el(asT, "timescale"), 1);
            long asDur = asT == null ? 0 : num(el(asT, "duration"), 0);
            long asStart = asT == null ? 1 : num(el(asT, "startNumber"), 1);
            String asInit = asT == null ? null : el(asT, "initialization");
            String asMedia = asT == null ? null : el(asT, "media");

            List<Element> segUrls = byLocal(as, "SegmentURL");
            List<Element> repEls = byLocal(as, "Representation");
            for (Element re : repEls) {
                Rep r = new Rep();
                r.id = s(el(re, "id"));
                r.bandwidth = num(el(re, "bandwidth"), 0);
                String rm = s(el(re, "mimeType"));
                r.mime = rm.isEmpty() ? asMime : rm;
                r.codecs = el(re, "codecs");
                r.width = (int) num(el(re, "width"), 0);
                r.height = (int) num(el(re, "height"), 0);
                r.audio = (r.mime != null && r.mime.startsWith("audio"))
                        || (r.codecs != null && r.codecs.contains("mp4a") && r.height == 0);
                r.baseUrl = joinUrl(asBase, el(re, "BaseURL"));

                List<Element> reTl = byLocal(re, "SegmentTemplate");
                Element reT = reTl.isEmpty() ? null : reTl.get(0);
                Element tmpl = reT != null ? reT : asT;
                long ts = tmpl == null ? asTs : num(el(tmpl, "timescale"), asTs);
                long dur = tmpl == null ? asDur : num(el(tmpl, "duration"), asDur);
                long start = tmpl == null ? asStart : num(el(tmpl, "startNumber"), asStart);
                String init = tmpl == null ? null : el(tmpl, "initialization");
                if (init == null) init = asInit;
                String media = tmpl == null ? null : el(tmpl, "media");
                if (media == null) media = asMedia;

                List<Element> repSegUrls = byLocal(re, "SegmentURL");
                if (repSegUrls.size() > 0) segUrls = repSegUrls;

                if (media != null && dur > 0) {
                    long count;
                    if (plan.durationSec > 0 && ts > 0) {
                        count = Math.max(1, (long) Math.ceil(
                                plan.durationSec / ((double) dur / (double) ts)));
                    } else count = 0; // unknown → will end at first 404 during fetch
                    r.segments = expandTemplate(media, init, r, ts, dur, start, count, r.baseUrl);
                } else if (segUrls.size() > 0) {
                    String listInit = null;
                    List<Element> initEls = byLocal(re, "Initialization");
                    if (initEls.isEmpty()) initEls = byLocal(as, "Initialization");
                    if (!initEls.isEmpty()) listInit = el(initEls.get(0), "sourceURL");
                    if (listInit != null) r.init = joinUrl(r.baseUrl, listInit);
                    for (Element su : segUrls) {
                        String u = su.getAttribute("media");
                        if (u != null && u.length() > 0) r.segments.add(joinUrl(r.baseUrl, u));
                    }
                } else if (r.baseUrl != null) {
                    r.segments.add(r.baseUrl); // single-URL representation (BaseURL = the file)
                }
                plan.reps.add(r);
            }
        }
        Rep best = null;
        for (Rep r : plan.reps) {
            if (r.audio) {
                if (plan.bestAudio == null || r.bandwidth > plan.bestAudio.bandwidth) plan.bestAudio = r;
            } else {
                if (best == null || score(r) > score(best)) best = r;
            }
        }
        plan.bestVideo = best;
        return plan;
    }

    private static long score(Rep r) {
        long v = r.bandwidth + (long) r.width * r.height * 12L;
        return v;
    }

    private static long num(String v, long d) {
        if (v == null) return d;
        try { return Long.parseLong(v.trim()); } catch (Exception e) { return d; }
    }

    /** PT#H#M#S → seconds. */
    public static double parseIsoDuration(String iso) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                    "PT(?:(\\d+(?:\\.\\d+)?)H)?(?:(\\d+(?:\\.\\d+)?)M)?(?:(\\d+(?:\\.\\d+)?)S)?")
                    .matcher(iso.trim());
            if (!m.matches()) return 0;
            double sec = 0;
            if (m.group(1) != null) sec += Double.parseDouble(m.group(1)) * 3600;
            if (m.group(2) != null) sec += Double.parseDouble(m.group(2)) * 60;
            if (m.group(3) != null) sec += Double.parseDouble(m.group(3));
            return sec;
        } catch (Exception e) { return 0; }
    }

    private MPD() {}
}
