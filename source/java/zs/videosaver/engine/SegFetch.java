package zs.videosaver.engine;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * HyperDownload 3.0 — HLS/DASH segment transfer (v7.0, §6).
 * Sequential segment download with per-segment retry, then a safe binary
 * concat (TS or fMP4 init+segments) into the destination file. Pure java.*
 * — JVM-testable.
 *
 * v7.1.4 (stabilization):
 *  - EXT-X-BYTERANGE support: the playlist parser already produced
 *    {offset,length} pairs — the fetcher now actually sends them as
 *    Range headers (offset omitted in the playlist → resolved by a running
 *    offset). A server that ignores Range (200 instead of 206) gets its
 *    body sliced, so the concat can never be poisoned by full-file bodies.
 *  - optional Referer passthrough (hotlink-protected segment CDNs).
 *  - the fMP4 init segment gets the same retry budget as media segments.
 */
public final class SegFetch {

    public interface Listener {
        void onSegment(int idx, int total, long bytes);
        void onState(String state);
        void onDone(File file);
        void onFail(int errClass, String message);
    }

    public static final class Control {
        public final java.util.concurrent.atomic.AtomicBoolean pause =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        public final java.util.concurrent.atomic.AtomicBoolean cancel =
                new java.util.concurrent.atomic.AtomicBoolean(false);
    }

    /** Download every segment to workDir, concat init+segments → dest. */
    public static void fetch(List<String> segments, String initUri, File dest, File workDir,
                             int timeoutMs, Control ctl, Listener l) {
        fetch(segments, null, initUri, dest, workDir, timeoutMs, null, ctl, l);
    }

    /**
     * Full fetch with byte ranges and referer.
     * @param byteRanges parallel to segments: {offset,length} or null entries;
     *        offset -1 means "continue after the previous ranged segment"
     */
    public static void fetch(List<String> segments, List<long[]> byteRanges, String initUri,
                             File dest, File workDir, int timeoutMs, String referer,
                             Control ctl, Listener l) {
        try {
            if (!workDir.exists()) workDir.mkdirs();
            List<File> parts = new ArrayList<>();
            int attemptCap = 3;
            long runningOffset = 0; // for "@-less" EXT-X-BYTERANGE specs
            boolean sawRanged = false;
            for (int i = 0; i < segments.size(); i++) {
                if (ctl.cancel.get()) { l.onState("cancelled"); return; }
                while (ctl.pause.get() && !ctl.cancel.get()) { l.onState("paused"); Thread.sleep(300); }
                String seg = segments.get(i);
                long[] range = byteRanges != null && i < byteRanges.size() ? byteRanges.get(i) : null;
                long rangeOff = -1, rangeLen = -1;
                if (range != null && range.length >= 2 && range[1] > 0) {
                    rangeOff = range[0];
                    rangeLen = range[1];
                    if (rangeOff < 0) rangeOff = sawRanged ? runningOffset : 0;
                    runningOffset = rangeOff + rangeLen;
                    sawRanged = true;
                }
                File pf = new File(workDir, String.format("seg_%05d.part", i));
                parts.add(pf);
                int attempt = 0;
                boolean ok = false;
                Exception last = null;
                while (attempt < attemptCap && !ctl.cancel.get()) {
                    try {
                        HttpURLConnection c = (HttpURLConnection) new URL(seg).openConnection();
                        c.setConnectTimeout(timeoutMs);
                        c.setReadTimeout(timeoutMs);
                        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) BooooAurora/7.0");
                        if (referer != null && referer.length() > 0) {
                            c.setRequestProperty("Referer", referer);
                        }
                        if (rangeLen > 0) {
                            c.setRequestProperty("Range",
                                    "bytes=" + rangeOff + "-" + (rangeOff + rangeLen - 1));
                        }
                        int sc = c.getResponseCode();
                        if (sc >= 400) throw new IOException("HTTP " + sc);
                        try (InputStream in = c.getInputStream();
                             FileOutputStream fo = new FileOutputStream(pf)) {
                            byte[] buf = new byte[64 * 1024];
                            long bytes = 0;
                            // slice position when a server answers 200 to a ranged request
                            long skip = (rangeLen > 0 && sc == 200) ? rangeOff : -1;
                            long taken = 0;
                            int r;
                            while ((r = in.read(buf)) >= 0) {
                                while (ctl.pause.get() && !ctl.cancel.get()) {
                                    l.onState("paused");
                                    Thread.sleep(300);
                                }
                                int w = 0;
                                if (skip >= 0) {            // 200 + Range: slice the body
                                    if (skip > 0) {
                                        int drop = (int) Math.min(r, skip);
                                        skip -= drop;
                                        w = drop;
                                    }
                                    int avail = r - w;
                                    if (avail > 0 && rangeLen > 0 && taken < rangeLen) {
                                        int take = (int) Math.min(avail, rangeLen - taken);
                                        fo.write(buf, w, take);
                                        taken += take;
                                    }
                                } else {
                                    fo.write(buf, w, r - w);
                                    taken += (r - w);
                                }
                                bytes += r;
                            }
                            if (rangeLen > 0 && taken != rangeLen) {
                                throw new IOException("byte-range short read: " + taken
                                        + "/" + rangeLen);
                            }
                        }
                        ok = true;
                        break;
                    } catch (IOException e) {
                        last = e;
                        attempt++;
                        Thread.sleep(Math.max(250, Math.min(6000,
                                RetryPolicy.nextDelayMs(attempt, null))));
                    }
                }
                if (ctl.cancel.get()) { l.onState("cancelled"); return; }
                if (!ok) {
                    int cls = last instanceof IOException
                            ? RetryPolicy.classify((IOException) last) : RetryPolicy.TEMPORARY;
                    l.onFail(cls, "segment " + i + ": " + last);
                    return;
                }
                l.onSegment(i + 1, segments.size(), pf.length());
            }
            l.onState("merging");
            try (OutputStream out = new FileOutputStream(dest)) {
                if (initUri != null) {
                    File imf = new File(workDir, "init.part");
                    if (!imf.exists() || imf.length() == 0) {
                        IOException lastInit = null;
                        for (int a = 0; a < attemptCap && (imf.length() == 0); a++) {
                            try {
                                fetchOne(initUri, imf, timeoutMs, referer);
                                lastInit = null;
                            } catch (IOException e) {
                                lastInit = e;
                                Thread.sleep(Math.max(250, Math.min(6000,
                                        RetryPolicy.nextDelayMs(a + 1, null))));
                            }
                        }
                        if (imf.length() == 0 && lastInit != null) throw lastInit;
                    }
                    try (InputStream in = new java.io.FileInputStream(imf)) {
                        byte[] b = new byte[64 * 1024];
                        int r;
                        while ((r = in.read(b)) >= 0) out.write(b, 0, r);
                    }
                }
                for (File pf : parts) {
                    try (InputStream in = new java.io.FileInputStream(pf)) {
                        byte[] b = new byte[128 * 1024];
                        int r;
                        while ((r = in.read(b)) >= 0) out.write(b, 0, r);
                    }
                }
            }
            for (File pf : parts) pf.delete();
            new File(workDir, "init.part").delete();
            l.onDone(dest);
        } catch (Exception e) {
            l.onFail(RetryPolicy.TEMPORARY, String.valueOf(e));
        }
    }

    private static void fetchOne(String url, File dest, int timeoutMs, String referer)
            throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(timeoutMs);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) BooooAurora/7.0");
        if (referer != null && referer.length() > 0) {
            c.setRequestProperty("Referer", referer);
        }
        int sc = c.getResponseCode();
        if (sc >= 400) throw new IOException("HTTP " + sc);
        try (InputStream in = c.getInputStream();
             FileOutputStream fo = new FileOutputStream(dest)) {
            byte[] b = new byte[64 * 1024];
            int r;
            while ((r = in.read(b)) >= 0) fo.write(b, 0, r);
        }
        c.disconnect();
    }

    private SegFetch() {}
}
