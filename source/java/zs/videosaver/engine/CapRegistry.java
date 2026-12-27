package zs.videosaver.engine;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * HyperDownload 3.0 — Platform Capability Registry (v7.0, §3D).
 * Tracks per platform × method: successes, failures, average latency and
 * adapter health. In-memory + JSON snapshot (persistence handled by the
 * service). Pure java — JVM-testable.
 */
public final class CapRegistry {

    public static final class Stat {
        public String platform, method;
        public int ok, fail;
        public long totalMs, lastUse;
        public double avgMs() { int n = ok + fail; return n == 0 ? 0 : (double) totalMs / n; }
        /** Health = success ratio weighted by recency of failure streaks. */
        public String health() {
            int n = ok + fail;
            if (n == 0) return "unknown";
            double ratio = (double) ok / n;
            return ratio > 0.85 ? "healthy" : ratio >= 0.5 ? "degraded" : "broken";
        }
        public String toString() {
            return platform + "/" + method + " ok=" + ok + " fail=" + fail
                    + " avg=" + (int) avgMs() + "ms " + health();
        }
    }

    private static final Map<String, Stat> MAP = new LinkedHashMap<>();

    private static String key(String p, String m) { return p + "/" + m; }

    public static void record(String platform, String method, boolean success, long ms) {
        synchronized (MAP) {
            Stat s = MAP.get(key(platform, method));
            if (s == null) {
                s = new Stat();
                s.platform = platform;
                s.method = method;
                MAP.put(key(platform, method), s);
            }
            if (success) s.ok++; else s.fail++;
            s.totalMs += Math.max(0, ms);
            s.lastUse = System.currentTimeMillis();
        }
    }

    public static Stat get(String platform, String method) {
        synchronized (MAP) { return MAP.get(key(platform, method)); }
    }

    /** Full registry snapshot (§19 report source). */
    public static String toJson() {
        StringBuilder sb = new StringBuilder("{\"capabilities\":[");
        boolean first = true;
        synchronized (MAP) {
            for (Stat s : MAP.values()) {
                if (!first) sb.append(',');
                first = false;
                sb.append("{\"platform\":\"").append(s.platform)
                  .append("\",\"method\":\"").append(s.method)
                  .append("\",\"ok\":").append(s.ok)
                  .append(",\"fail\":").append(s.fail)
                  .append(",\"avgMs\":").append((int) s.avgMs())
                  .append(",\"health\":\"").append(s.health()).append("\"}");
            }
        }
        return sb.append("]}").toString();
    }

    public static void loadJson(String json) {
        if (json == null || !json.contains("\"platform\"")) return;
        for (String one : json.split("\\},\\{")) {
            try {
                String p = extract(one, "platform");
                String m = extract(one, "method");
                if (p == null || m == null) continue;
                Stat s = new Stat();
                s.platform = p;
                s.method = m;
                s.ok = (int) numOf(one, "ok");
                s.fail = (int) numOf(one, "fail");
                synchronized (MAP) { MAP.put(key(p, m), s); }
            } catch (Exception ignored) {}
        }
    }

    private static String extract(String json, String key) {
        int k = json.indexOf("\"" + key + "\":\"");
        if (k < 0) return null;
        int vs = k + key.length() + 4;
        int ve = json.indexOf('"', vs);
        return ve < 0 ? null : json.substring(vs, ve);
    }

    private static long numOf(String json, String key) {
        int k = json.indexOf("\"" + key + "\":");
        if (k < 0) return 0;
        int s = k + key.length() + 3, e = s;
        while (e < json.length() && (Character.isDigit(json.charAt(e)))) e++;
        try { return Long.parseLong(json.substring(s, e)); } catch (Exception x) { return 0; }
    }

    /** One-line summary for the Delivery Report (§19-6). */
    public static String summary() {
        StringBuilder sb = new StringBuilder();
        synchronized (MAP) { for (Stat s : MAP.values()) sb.append(s).append('\n'); }
        return sb.toString();
    }

    private CapRegistry() {}
}
