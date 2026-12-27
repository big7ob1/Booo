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
        try {
            if (!workDir.exists()) workDir.mkdirs();
            List<File> parts = new ArrayList<>();
            int attemptCap = 3;
            for (int i = 0; i < segments.size(); i++) {
                if (ctl.cancel.get()) { l.onState("cancelled"); return; }
                while (ctl.pause.get() && !ctl.cancel.get()) { l.onState("paused"); Thread.sleep(300); }
                String seg = segments.get(i);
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
                        int sc = c.getResponseCode();
                        if (sc >= 400) throw new IOException("HTTP " + sc);
                        try (InputStream in = c.getInputStream();
                             FileOutputStream fo = new FileOutputStream(pf)) {
                            byte[] buf = new byte[64 * 1024];
                            long bytes = 0;
                            int r;
                            while ((r = in.read(buf)) >= 0) {
                                while (ctl.pause.get() && !ctl.cancel.get()) {
                                    l.onState("paused");
                                    Thread.sleep(300);
                                }
                                fo.write(buf, 0, r);
                                bytes += r;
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
                    if (!imf.exists() || imf.length() == 0) fetchOne(initUri, imf, timeoutMs);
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

    private static void fetchOne(String url, File dest, int timeoutMs) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(timeoutMs);
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) BooooAurora/7.0");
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
