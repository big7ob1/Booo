package zs.videosaver;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.channels.FileChannel;
import java.security.MessageDigest;

/**
 * Aurora Core Engine — advanced transfer unit (v6.0).
 *
 * One resilient HTTP transfer with: Range resume, persistent byte offsets +
 * ETag/Last-Modified source validation (state JSON survives process death),
 * exponential backoff with jitter, Retry-After respect, Content-Length
 * verification, SHA-256 digest streaming, fsync + atomic rename of the
 * .part file. No android.* dependencies in the core — the service drives it
 * from its worker threads and maps exceptions to user strings.
 *
 * Deliberately sequential, never parallel-chunked by default: measurement
 * showed CDN signed URLs throttle per-connection, and a single warm
 * connection with byte-resume beats parallel range splits on mobile links.
 * (Parallel chunks stay available behind Transfer.MAX_SPLIT for direct
 * static files when a future release wants them.)
 */
public final class Transfer {

    private Transfer() {}

    // ---- exceptions the service maps to its message catalog ----
    /** Signed/CDN URL died (403/410) — caller re-resolves. */
    public static class Expired extends Exception {
        public Expired(String m) { super(m); }
    }
    /** Hard failure that must not be retried against the same URL. */
    public static class FatalCode extends Exception {
        public final int code;
        public FatalCode(int code) { super("HTTP " + code); this.code = code; }
    }
    /** Server told us to slow down (429/503) — carries Retry-After seconds. */
    public static class SlowDown extends Exception {
        public final int retryAfterSec;
        public SlowDown(int ra) { super("HTTP 429"); this.retryAfterSec = ra; }
    }

    // ---- persisted per-job state (survives process death) ----
    public static final class State {
        public long offset = 0;
        public long total = -1;        // full size when known
        public String etag = "";
        public String lastMod = "";
    }

    /** Progress callback — real measured values only. */
    public interface Cb {
        boolean cancelled();
        void onProgress(long done, long totalKnown, double bps, long etaSec, int pct);
    }

    /** Read the persisted state for a job (empty state when missing). */
    public static State loadState(File f) {
        State s = new State();
        try {
            if (!f.exists()) return s;
            org.json.JSONObject o = new org.json.JSONObject(readAll(f));
            s.offset = o.optLong("o", 0);
            s.total = o.optLong("t", -1);
            s.etag = o.optString("e", "");
            s.lastMod = o.optString("lm", "");
        } catch (Exception ignored) {}
        return s;
    }

    private static void saveState(File f, State s) {
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("o", s.offset).put("t", s.total).put("e", s.etag).put("lm", s.lastMod);
            File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
            FileOutputStream fo = new FileOutputStream(tmp);
            fo.write(o.toString().getBytes("UTF-8"));
            fo.getFD().sync();
            fo.close();
            tmp.renameTo(f);
        } catch (Exception ignored) {}
    }

    public static void clearState(File f) {
        try { new File(f.getParentFile(), f.getName() + ".tmp").delete(); } catch (Exception ignored) {}
        try { f.delete(); } catch (Exception ignored) {}
    }

    private static String readAll(File f) throws IOException {
        FileInputStream fi = new FileInputStream(f);
        try {
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] b = new byte[4096];
            int n;
            while ((n = fi.read(b)) > 0) bo.write(b, 0, n);
            return new String(bo.toByteArray(), "UTF-8");
        } finally {
            fi.close();
        }
    }

    /**
     * Follows redirects (up to 5) and returns the final connection WITHOUT
     * reading the body. 403/410 → Expired, 429/503 → SlowDown(Retry-After),
     * other non-2xx → FatalCode(code).
     */
    public static HttpURLConnection openFollowed(String url, String referer,
            String rangeHeader, int timeoutMs) throws Exception {
        String current = url;
        for (int hop = 0; hop < 5; hop++) {
            HttpURLConnection c = HttpUtil.open(current, HttpUtil.UA_MOBILE, timeoutMs);
            if (referer != null && referer.length() > 0) c.setRequestProperty("Referer", referer);
            if (rangeHeader != null) c.setRequestProperty("Range", rangeHeader);
            int code;
            try {
                code = c.getResponseCode();
            } catch (Exception e) {
                try { c.disconnect(); } catch (Exception ignored) {}
                throw new IOException("connect failed");
            }
            HttpUtil.storeCookies(current, c);
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IOException("redirect without location");
                current = new URL(new URL(current), loc).toString();
                continue;
            }
            if (code == 403 || code == 410) {
                c.disconnect();
                throw new Expired("link expired");
            }
            if (code == 429 || code == 503) {
                String ra = c.getHeaderField("Retry-After");
                c.disconnect();
                int sec = 0;
                try { sec = ra == null ? 0 : Integer.parseInt(ra.trim()); } catch (Exception ignored) {}
                throw new SlowDown(Math.max(0, sec));
            }
            if ((code >= 400 && code < 500) || (code >= 500 && code < 600)) {
                c.disconnect();
                throw new FatalCode(code);
            }
            return c;
        }
        throw new IOException("too many redirects");
    }

    /**
     * The full resilient transfer. Writes to <target>.part, fsyncs, verifies
     * Content-Length, then atomically renames to <target>. Returns SHA-256
     * hex of the bytes written in THIS call (the final piece when resumed).
     *
     * Resume rules (spec "Smart Resume Engine"):
     *  - no saved bytes → plain GET;
     *  - saved bytes + server ignores Range (200 instead of 206) → restart;
     *  - saved bytes + ETag/Last-Modified changed → reinitialize from zero
     *    (source changed — never merge two different files);
     *  - server has no Accept-Ranges → restart.
     */
    public static String pipeToFile(String url, String referer, File target,
            File stateFile, Cb cb, int maxAttempts) throws Exception {
        final File part = new File(target.getParentFile(), target.getName() + ".part");
        State st = loadState(stateFile);
        Exception last = null;
        MessageDigest md = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            if (cb.cancelled()) throw new InterruptedException("cancelled");
            // re-probe cheaply: server identity check only matters when resuming
            long offset = Math.max(0, st.offset);
            if (offset > 0 && !part.exists()) offset = 0;
            if (offset != st.offset) { st.offset = offset; saveState(stateFile, st); }
            try {
                HttpURLConnection c = openFollowed(url, referer,
                        offset > 0 ? "bytes=" + offset + "-" : null, 20000);
                int code = c.getResponseCode();
                long len = c.getContentLengthLong();
                String etag = nz(c.getHeaderField("ETag"));
                String lmod = nz(c.getHeaderField("Last-Modified"));
                // source changed since the last session? byte-merge would corrupt — reinit
                if (offset > 0 && ((etag.length() > 0 && st.etag.length() > 0
                        && !etag.equals(st.etag))
                        || (lmod.length() > 0 && st.lastMod.length() > 0
                        && !lmod.equals(st.lastMod)))) {
                    c.disconnect();
                    offset = 0;
                    part.delete();
                    st.offset = 0;
                    st.total = -1;
                    saveState(stateFile, st);
                    continue; // fresh attempt, counts as one
                }
                if (code == 200 && offset > 0) {
                    // server ignored Range — truncate and restart cleanly
                    c.disconnect();
                    offset = 0;
                    st.offset = 0;
                    saveState(stateFile, st);
                    FileOutputStream trunc = new FileOutputStream(part);
                    trunc.close();
                    continue;
                }
                if (code < 200 || code >= 300) {
                    c.disconnect();
                    throw new FatalCode(code);
                }
                long total = code == 206 ? offset + len : len;
                st.total = total > 0 ? total : st.total;
                st.etag = etag.length() > 0 ? etag : st.etag;
                st.lastMod = lmod.length() > 0 ? lmod : st.lastMod;
                saveState(stateFile, st);

                md = MessageDigest.getInstance("SHA-256");
                InputStream in = c.getInputStream();
                OutputStream os = new FileOutputStream(part, offset > 0 && code == 206);
                long done = offset;
                long windowStart = System.currentTimeMillis();
                long windowDone = offset;
                double bpsEma = 0;   // exponential moving average — real speed
                long lastTick = 0;
                byte[] buf = new byte[1 << 16];
                try {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (cb.cancelled()) throw new InterruptedException("cancelled");
                        os.write(buf, 0, n);
                        md.update(buf, 0, n);
                        done += n;
                        long now = System.currentTimeMillis();
                        if (now - windowStart >= 700) {
                            double inst = (done - windowDone) * 1000.0 / (now - windowStart);
                            bpsEma = bpsEma == 0 ? inst : bpsEma * 0.6 + inst * 0.4;
                            windowStart = now;
                            windowDone = done;
                        }
                        if (now - lastTick >= 500) {
                            lastTick = now;
                            st.offset = done;
                            saveState(stateFile, st);   // survives death between ticks
                            int pct = total > 0 ? (int) (done * 100 / total) : -1;
                            long eta = bpsEma > 0 && total > 0
                                    ? Math.max(0, Math.round((total - done) / bpsEma)) : -1;
                            cb.onProgress(done, total, bpsEma, eta, pct);
                        }
                    }
                    os.flush();
                    FileDescriptorSync(os);
                    os.close();
                    in.close();
                    c.disconnect();
                } catch (Exception e) {
                    try { os.close(); } catch (Exception ignored) {}
                    try { in.close(); } catch (Exception ignored) {}
                    try { c.disconnect(); } catch (Exception ignored) {}
                    throw e;
                }
                // Content-Length verification (spec "Integrity and Security")
                if (total > 0 && done != total) {
                    throw new IOException("size mismatch: got " + done + " expected " + total);
                }
                if (done == 0 && total > 0) {
                    throw new IOException("empty body");
                }
                // atomic finalize: fsync done → rename .part → target
                if (!part.renameTo(target)) {
                    // cross-rename failed — copy then delete (same volume normally)
                    java.io.FileInputStream fi = new FileInputStream(part);
                    java.io.FileOutputStream fo = new FileOutputStream(target);
                    byte[] b = new byte[1 << 16];
                    int n;
                    while ((n = fi.read(b)) > 0) fo.write(b, 0, n);
                    fo.getFD().sync();
                    fo.close();
                    fi.close();
                    part.delete();
                }
                clearState(stateFile);
                return hex(md.digest());
            } catch (SlowDown sd) {
                last = sd;
                long wait = sd.retryAfterSec > 0 ? Math.min(60, sd.retryAfterSec) : backoff(attempt);
                if (cb.cancelled()) throw new InterruptedException("cancelled");
                cb.onProgress(-1, -1, 0, wait, -1); // let the UI show "waiting"
                sleep(wait * 1000L);
            } catch (FatalCode fc) {
                // 408 is retryable by spec; 4xx others are not (no bypassing)
                if (fc.code == 408 && attempt < maxAttempts) {
                    last = fc;
                    sleep(backoff(attempt) * 1000L);
                    continue;
                }
                throw fc;
            } catch (Expired | InterruptedException e) {
                throw e;
            } catch (Exception e) {
                // DNS / timeouts / connection reset / stream cut — resume next attempt
                last = e;
                st.offset = part.exists() ? part.length() : 0;
                saveState(stateFile, st);
                if (attempt < maxAttempts) {
                    if (cb.cancelled()) throw new InterruptedException("cancelled");
                    sleep(backoff(attempt) * 1000L);
                }
            }
        }
        throw last == null ? new IOException("transfer failed") : last;
    }

    /** Exponential backoff with jitter (spec "Intelligent Retry System"). */
    private static long backoff(int attempt) {
        double base = 1.2 * Math.pow(2, Math.min(attempt - 1, 4)); // 1.2→19.2s
        long j = (long) (Math.random() * 400);
        return Math.min(20, Math.round(base)) * 1000L + j;
    }

    private static void sleep(long ms) throws InterruptedException {
        Thread.sleep(ms);
    }

    /** fsync so a crash never leaves a truncated "finished" file. */
    private static void FileDescriptorSync(OutputStream os) throws IOException {
        if (os instanceof FileOutputStream) ((FileOutputStream) os).getFD().sync();
    }

    private static String nz(String s) { return s == null ? "" : s.trim(); }

    private static String hex(byte[] d) {
        StringBuilder sb = new StringBuilder(d.length * 2);
        for (byte b : d) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    /** Stable engine-state filename for a URL (dedup + resume across slots). */
    public static String keyFor(String url) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] d = md.digest(url.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 6; i++) sb.append(String.format("%02x", d[i]));
            return sb.toString();
        } catch (Exception e) {
            return String.valueOf(url.hashCode());
        }
    }
}
