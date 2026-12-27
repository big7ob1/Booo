package zs.videosaver.engine;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * HyperDownload 3.0 — Adaptive Transfer Engine (v7.0, §7).
 * Parallel Range download with persistence, smart resume (ETag/Last-Modified),
 * adaptive concurrency and sequential fallback. Pure java.* — JVM-testable.
 *
 * Contract (§12): every reported number comes from real byte counters — the
 * engine never fabricates progress. Pause/cancel are cooperative flags.
 */
public final class ChunkedTransfer {

    // ===================== control & listener =====================

    public static final class Control {
        public final AtomicBoolean pause = new AtomicBoolean(false);
        public final AtomicBoolean cancel = new AtomicBoolean(false);
    }

    public interface Listener {
        void onProgress(long doneBytes, long totalBytes, long bps, int activeConns);
        void onState(String state);   // "probing" | "downloading" | "merging" | "paused" | "verifying"
        void onDone(File file);
        void onFail(int errClass, String message); // RetryPolicy classification
    }

    // ===================== persistent meta (§7 smart resume) =====================

    static final class ChunkMeta {
        long start, end;      // inclusive
        File part;
    }

    static final class TaskMeta {
        String url;
        String etag;
        String lastMod;
        long length = -1;
        boolean ranges;
        int conns;
        List<ChunkMeta> chunks = new ArrayList<>();
    }

    // ===================== public API =====================

    /**
     * Full transfer: probe → plan chunks → download (parallel or sequential)
     * → verify → merge → destination file. Recoverable across process death
     * via {@code metaFile}.
     */
    public static void download(String url, File dest, File metaFile, File workDir,
                                int maxConns, int timeoutMs, Control ctl, Listener l) {
        try {
            // v7.0.1: probe-stage retries honor Retry-After (§7) — temporary
            // server states get real backoff; permanent/expired fail honestly
            int pAttempt = 0;
            UrlIntel.Meta m = null;
            while (true) {
                l.onState("probing");
                m = UrlIntel.probe(url, false, timeoutMs);
                if (m.error != null && m.finalUrl == null
                        && RetryPolicy.classify(new IOException(m.error)) == RetryPolicy.TEMPORARY
                        && pAttempt < RetryPolicy.MAX_ATTEMPTS) {
                    pAttempt++;
                    Thread.sleep(Math.max(250, Math.min(8000,
                            RetryPolicy.nextDelayMs(pAttempt, m.retryAfter))));
                    continue;
                }
                if (m.error != null && m.finalUrl == null) {
                    l.onFail(RetryPolicy.TEMPORARY, "probe: " + m.error);
                    return;
                }
                if (m.status >= 400) {
                    int cls = RetryPolicy.classify(m.status);
                    if (cls == RetryPolicy.TEMPORARY && pAttempt < RetryPolicy.MAX_ATTEMPTS) {
                        pAttempt++;
                        Thread.sleep(Math.max(250, Math.min(8000,
                                RetryPolicy.nextDelayMs(pAttempt, m.retryAfter))));
                        continue;
                    }
                    l.onFail(cls, "HTTP " + m.status);
                    return;
                }
                break;
            }
            TaskMeta tm = loadMeta(metaFile);
            boolean resume = tm != null && sameTarget(tm, m);
            if (!resume) tm = freshMeta(m);
            tm.url = m.finalUrl != null ? m.finalUrl : url;
            tm.etag = m.etag;
            tm.lastMod = m.lastMod;

            if (m.length < 0 && m.kind == UrlIntel.DIRECT) {
                // unknown length: stream sequentially to disk
                sequential(url, dest, metaFile, null, timeoutMs, ctl, l);
                return;
            }
            if (!m.ranges) {
                sequential(url, dest, metaFile, tm, timeoutMs, ctl, l);
                return;
            }

            // ---- parallel chunk plan (dynamic chunking ~8MB per chunk) ----
            if (tm.chunks.isEmpty()) {
                int n = (int) Math.min(Math.max(1, maxConns),
                        Math.max(1, (m.length + 8L * 1024 * 1024 - 1) / (8L * 1024 * 1024)));
                tm.conns = n;
                long per = m.length / n;
                for (int i = 0; i < n; i++) {
                    ChunkMeta c = new ChunkMeta();
                    c.start = (long) i * per;
                    c.end = (i == n - 1) ? m.length - 1 : c.start + per - 1;
                    File dir = workDir != null ? workDir : dest.getParentFile();
                    c.part = new File(dir, dest.getName() + ".c" + i + ".part");
                    tm.chunks.add(c);
                }
            }
            saveMeta(metaFile, tm);

            // ---- adaptive concurrency: shrink when network punishes parallelism ----
            int conns = tm.chunks.size();
            final TaskMeta ftm = tm;
            l.onState("downloading");
            ExecutorService ex = Executors.newFixedThreadPool(conns);
            AtomicLong done = new AtomicLong(doneSoFar(tm));
            AtomicLong lastTick = new AtomicLong(System.currentTimeMillis());
            AtomicLong lastDone = new AtomicLong(done.get());
            final int[] active = {0};
            List<IOException> fatal = new ArrayList<>();
            Object lock = new Object();
            AtomicBoolean expired = new AtomicBoolean(false);

            for (int i = 0; i < tm.chunks.size(); i++) {
                final ChunkMeta ch = tm.chunks.get(i);
                final int idx = i;
                ex.execute(() -> {
                    if (ctl.cancel.get()) return;
                    synchronized (lock) { active[0]++; }
                    int attempt = 0;
                    long cur = resumeOffset(ch); // resume offset, owned by this lambda
                    try {
                        while (attempt < RetryPolicy.MAX_ATTEMPTS
                                && !ctl.cancel.get() && !expired.get()) {
                            if (ctl.pause.get()) {
                                l.onState("paused");
                                Thread.sleep(300);
                                continue;
                            }
                            try {
                                long want = cur > ch.start && cur <= ch.end + 1 ? cur : ch.start;
                                if (want > ch.end) break; // chunk finished
                                HttpURLConnection c = (HttpURLConnection) new URL(ftm.url).openConnection();
                                c.setConnectTimeout(timeoutMs);
                                c.setReadTimeout(timeoutMs);
                                c.setRequestProperty("Range", "bytes=" + want + "-" + ch.end);
                                if (ftm.etag != null) c.setRequestProperty("If-Range", ftm.etag);
                                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) BooooAurora/7.0");
                                int sc = c.getResponseCode();
                                // If-Range refused (file changed) → 200 full body:
                                // restart THIS chunk from zero instead of corrupting
                                if (sc == 200 && want > ch.start) {
                                    ch.part.delete();
                                    want = ch.start;
                                }
                                if (sc != 206 && sc != 200) {
                                    int cls = RetryPolicy.classify(sc);
                                    if (cls == RetryPolicy.EXPIRED) expired.set(true);
                                    String ra = c.getHeaderField("Retry-After");
                                    c.disconnect();
                                    throw new IOException("HTTP " + sc
                                            + (ra != null ? "|ra=" + ra : ""));
                                }
                                InputStream in = c.getInputStream();
                                FileOutputStream fo = new FileOutputStream(ch.part,
                                        want > ch.start); // append only on true resume
                                if (want > ch.start) fo.getChannel().position(want - ch.start);
                                byte[] buf = new byte[64 * 1024];
                                long got = 0;
                                int r;
                                while (!ctl.cancel.get() && (r = in.read(buf)) >= 0) {
                                    while (ctl.pause.get() && !ctl.cancel.get()) {
                                        l.onState("paused");
                                        Thread.sleep(300);
                                    }
                                    fo.write(buf, 0, r);
                                    got += r;
                                    long nowDone = done.addAndGet(r);
                                    long now = System.currentTimeMillis();
                                    if (now - lastTick.get() > 400) {
                                        long dt = now - lastTick.get();
                                        long dd = nowDone - lastDone.get();
                                        l.onProgress(nowDone, ftm.length,
                                                dt > 0 ? dd * 1000 / dt : 0, active[0]);
                                        lastTick.set(now);
                                        lastDone.set(nowDone);
                                    }
                                }
                                fo.close();
                                in.close();
                                c.disconnect();
                                if (ctl.cancel.get()) return;
                                long size = want - ch.start + got;
                                if (size == ch.end - ch.start + 1) {
                                    saveMeta(metaFile, ftm);
                                    return; // chunk done
                                }
                                cur = ch.start + size;
                                throw new IOException("short-read " + size);
                            } catch (IOException e) {
                                attempt++;
                                if (RetryPolicy.exhausted(attempt)) {
                                    synchronized (fatal) { fatal.add(e); }
                                    return;
                                }
                                String ra = null;
                                int rai = e.getMessage() != null
                                        && e.getMessage().contains("|ra=")
                                        ? Integer.parseInt(e.getMessage()
                                        .split("\\|ra=")[1].trim().split("[^0-9]")[0]) : -1;
                                Thread.sleep(Math.max(250, Math.min(8000,
                                        RetryPolicy.nextDelayMs(attempt, rai >= 0
                                                ? String.valueOf(rai) : null))));
                            }
                        }
                    } catch (Exception ie) {
                        synchronized (fatal) { fatal.add(new IOException(String.valueOf(ie))); }
                    } finally {
                        synchronized (lock) { active[0]--; }
                    }
                });
            }
            ex.shutdown();
            try { ex.awaitTermination(6, java.util.concurrent.TimeUnit.HOURS); } catch (InterruptedException ignore) {}

            if (ctl.cancel.get()) { l.onState("cancelled"); return; }
            if (expired.get()) {
                l.onFail(RetryPolicy.EXPIRED, "media URL expired mid-transfer");
                return;
            }
            if (!fatal.isEmpty()) {
                l.onFail(RetryPolicy.classify(fatal.get(0)), fatal.get(0).getMessage());
                return;
            }
            // ---- verify + safe merge (§7) ----
            l.onState("verifying");
            long total = 0;
            for (ChunkMeta ch : tm.chunks) {
                if (ch.part == null || ch.part.length() != ch.end - ch.start + 1) {
                    l.onFail(RetryPolicy.TEMPORARY, "chunk verification failed: " + ch.part);
                    return;
                }
                total += ch.part.length();
            }
            if (total != tm.length) {
                l.onFail(RetryPolicy.TEMPORARY, "integrity: " + total + "!=" + tm.length);
                return;
            }
            l.onState("merging");
            try (OutputStream out = new FileOutputStream(dest)) {
                for (ChunkMeta ch : tm.chunks) {
                    try (InputStream in = new FileInputStream(ch.part)) {
                        byte[] buf = new byte[128 * 1024];
                        int r;
                        while ((r = in.read(buf)) >= 0) out.write(buf, 0, r);
                    }
                }
            }
            for (ChunkMeta ch : tm.chunks) if (ch.part.exists()) ch.part.delete();
            metaFile.delete();
            l.onProgress(tm.length, tm.length, 0, 0);
            l.onDone(dest);
        } catch (Exception e) {
            l.onFail(RetryPolicy.classify(e instanceof IOException ? (IOException) e
                    : new IOException(String.valueOf(e))), String.valueOf(e));
        }
    }

    // ===================== sequential path (no Range support) =====================

    private static void sequential(String url, File dest, File metaFile, TaskMeta tm,
                                   int timeoutMs, Control ctl, Listener l) throws Exception {
        long off = 0;
        if (tm != null && dest.exists()) off = dest.length(); // resume by size
        int attempt = 0;
        while (attempt < RetryPolicy.MAX_ATTEMPTS) {
            if (ctl.cancel.get()) { l.onState("cancelled"); return; }
            while (ctl.pause.get() && !ctl.cancel.get()) { l.onState("paused"); Thread.sleep(300); }
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            if (off > 0) c.setRequestProperty("Range", "bytes=" + off + "-");
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) BooooAurora/7.0");
            int sc = c.getResponseCode();
            if (sc >= 400) {
                attempt++;
                int cls = RetryPolicy.classify(sc);
                if (cls == RetryPolicy.EXPIRED || RetryPolicy.exhausted(attempt)) {
                    l.onFail(cls, "HTTP " + sc);
                    c.disconnect();
                    return;
                }
                Thread.sleep(Math.max(250, Math.min(8000, RetryPolicy.nextDelayMs(attempt, null))));
                c.disconnect();
                continue;
            }
            boolean append = sc == 206 && off > 0;
            if (sc == 200) off = 0; // server ignored range → restart clean
            InputStream in = c.getInputStream();
            FileOutputStream fo = new FileOutputStream(dest, append);
            byte[] buf = new byte[64 * 1024];
            long got = 0, lastT = System.currentTimeMillis(), lastB = 0;
            int r;
            long unknownTotal = -1;
            String cl = c.getHeaderField("Content-Length");
            if (cl != null) try { unknownTotal = off + Long.parseLong(cl.trim()); } catch (Exception ignore) {}
            while (!ctl.cancel.get() && (r = in.read(buf)) >= 0) {
                while (ctl.pause.get() && !ctl.cancel.get()) { l.onState("paused"); Thread.sleep(300); }
                fo.write(buf, 0, r);
                got += r;
                long now = System.currentTimeMillis();
                if (now - lastT > 400) {
                    l.onProgress(off + got, unknownTotal, now - lastT > 0 ? (got - lastB) * 1000 / (now - lastT) : 0, 1);
                    lastT = now; lastB = got;
                }
            }
            fo.close();
            in.close();
            c.disconnect();
            if (ctl.cancel.get()) { l.onState("cancelled"); return; }
            l.onDone(dest);
            return;
        }
        l.onFail(RetryPolicy.TEMPORARY, "sequential attempts exhausted");
    }

    // ===================== meta persistence (tiny JSON, no deps) =====================

    private static boolean sameTarget(TaskMeta tm, UrlIntel.Meta m) {
        if (tm.length >= 0 && m.length >= 0 && tm.length != m.length) return false;
        if (tm.etag != null && m.etag != null) return tm.etag.equals(m.etag);
        if (tm.lastMod != null && m.lastMod != null) return tm.lastMod.equals(m.lastMod);
        return true;
    }

    private static TaskMeta freshMeta(UrlIntel.Meta m) {
        TaskMeta tm = new TaskMeta();
        tm.length = m.length;
        tm.ranges = m.ranges;
        return tm;
    }

    private static long doneSoFar(TaskMeta tm) {
        long d = 0;
        for (ChunkMeta c : tm.chunks) d += resumeOffset(c);
        return d;
    }

    private static long resumeOffset(ChunkMeta ch) {
        return ch.part != null && ch.part.exists() ? ch.part.length() : 0;
    }

    static TaskMeta loadMeta(File f) {
        try {
            if (!f.exists()) return null;
            StringBuilder sb = new StringBuilder();
            try (FileInputStream fi = new FileInputStream(f)) {
                byte[] b = new byte[4096];
                int r;
                while ((r = fi.read(b)) >= 0) sb.append(new String(b, 0, r, "UTF-8"));
            }
            TaskMeta tm = new TaskMeta();
            tm.url = jstr(sb.toString(), "url");
            tm.etag = jstr(sb.toString(), "etag");
            tm.lastMod = jstr(sb.toString(), "lastMod");
            tm.length = jnum(sb.toString(), "length");
            tm.ranges = sb.toString().contains("\"ranges\":true");
            int cs = sb.indexOf("\"chunks\":[");
            if (cs >= 0) {
                String body = sb.substring(cs + 10, sb.lastIndexOf("]"));
                for (String one : body.split("\\},\\{")) {
                    one = one.replace("{", "").replace("}", "");
                    ChunkMeta c = new ChunkMeta();
                    c.start = jnum("{" + one + "}", "start");
                    c.end = jnum("{" + one + "}", "end");
                    c.part = new File(jstr("{" + one + "}", "part"));
                    tm.chunks.add(c);
                }
            }
            return tm;
        } catch (Exception e) { return null; }
    }

    static void saveMeta(File f, TaskMeta tm) {
        try {
            StringBuilder sb = new StringBuilder("{\"url\":\"").append(jesc(tm.url))
                    .append("\",\"etag\":").append(tm.etag == null ? "null" : "\"" + jesc(tm.etag) + "\"")
                    .append(",\"lastMod\":").append(tm.lastMod == null ? "null" : "\"" + jesc(tm.lastMod) + "\"")
                    .append(",\"length\":").append(tm.length)
                    .append(",\"ranges\":").append(tm.ranges)
                    .append(",\"conns\":").append(tm.conns)
                    .append(",\"chunks\":[");
            for (int i = 0; i < tm.chunks.size(); i++) {
                ChunkMeta c = tm.chunks.get(i);
                if (i > 0) sb.append(',');
                sb.append("{\"start\":").append(c.start)
                  .append(",\"end\":").append(c.end)
                  .append(",\"part\":\"").append(jesc(c.part.getAbsolutePath())).append("\"}");
            }
            sb.append("]}");
            try (FileOutputStream fo = new FileOutputStream(f)) {
                fo.write(sb.toString().getBytes("UTF-8"));
            }
        } catch (Exception ignored) {}
    }

    private static String jesc(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String jstr(String json, String key) {
        int k = json.indexOf("\"" + key + "\":");
        if (k < 0) return null;
        int vs = json.indexOf('"', k + key.length() + 3);
        if (vs < 0 || json.regionMatches(k + key.length() + 3, "null", 0, 4)) return null;
        int ve = json.indexOf('"', vs + 1);
        return ve < 0 ? null : json.substring(vs + 1, ve).replace("\\\"", "\"").replace("\\\\", "\\");
    }

    private static long jnum(String json, String key) {
        int k = json.indexOf("\"" + key + "\":");
        if (k < 0) return -1;
        int e = k + key.length() + 3;
        int se = e;
        while (se < json.length() && (Character.isDigit(json.charAt(se)) || json.charAt(se) == '-')) se++;
        try { return Long.parseLong(json.substring(e, se)); } catch (Exception x) { return -1; }
    }

    private ChunkedTransfer() {}
}
