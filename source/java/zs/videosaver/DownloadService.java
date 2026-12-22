package zs.videosaver;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.IBinder;
import android.provider.MediaStore;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Foreground service: resolve the link, download the media, verify the file by
 * its actual content (magic bytes — never by the URL extension), and publish it
 * to the gallery with the correct name/MIME. Photo posts save every image and
 * the caption; music-only posts save the audio file. Invalid files (error
 * pages, truncated, H.265) are deleted and the resolution retries on a
 * different backend automatically; expired signed URLs (403/410) trigger a
 * fresh resolve instead of retrying the dead link.
 */
public class DownloadService extends Service {
    public static final String EXTRA_URL = "url";
    public static final String EXTRA_DIRECT = "direct_url";
    public static final String EXTRA_REF = "direct_ref";
    /** v3.3: audio-only download — resolves the post, grabs its MP3/M4A track. */
    public static final String EXTRA_AUDIO = "audio_only";
    public static final String ACTION_CANCEL = "zs.videosaver.CANCEL";
    public static final String ACTION_STATE = "zs.videosaver.STATE";
    public static final String EXTRA_STATE = "state"; // start | done | fail
    public static final String EXTRA_MSG = "msg";
    public static final String EXTRA_URI = "uri";
    public static final String EXTRA_PLAT = "plat";
    /** v3.5: the source page URL rides along so history can re-download. */
    public static final String EXTRA_SRC_URL = "src_url";

    private static final String CH_PROGRESS = "dl_progress";
    private static final String CH_ALERTS = "dl_alerts";
    private static final int NOTIF_FG = 1;

    private volatile boolean cancelled = false;
    private Thread worker;
    private int savedCount = 0;
    private long savedBytes = 0;
    private String savedKindLabel = "فيديو";
    private boolean hevcWarn = false;
    private File transcoded = null;
    private String jobPlat = null;
    private String jobSrcUrl = null;
    private android.os.PowerManager.WakeLock wl = null;

    /** Same link within 15s = accidental double tap — ignored, not re-downloaded. */
    private static String lastUrl = null;
    private static long lastUrlTs = 0;

    /** Pending downloads — tapping "تنزيل" while busy queues instead of rejecting. */
    private static final java.util.List<String[]> QUEUE = new java.util.ArrayList<>();
    private static final int QUEUE_MAX = 5;

    // ================= queue persistence (v3.8) =================
    // START_NOT_STICKY means the system may kill this service under pressure;
    // without a persisted copy the waiting links died with the process. The
    // queue is rewritten after every add/dequeue/clear and resumes on the next
    // start (within 30 minutes — stale links are dropped).

    private void persistQueue() {
        try {
            org.json.JSONArray arr = new org.json.JSONArray();
            synchronized (QUEUE) {
                for (String[] j : QUEUE) {
                    org.json.JSONObject o = new org.json.JSONObject();
                    o.put("u", j[0]);
                    o.put("d", j[1]);
                    o.put("r", j[2]);
                    o.put("a", j[3]);
                    arr.put(o);
                }
            }
            getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE).edit()
                    .putString("queue_sav", arr.toString())
                    .putLong("queue_ts", System.currentTimeMillis())
                    .apply();
        } catch (Exception ignored) {}
    }

    private void restoreQueue() {
        try {
            if (!QUEUE.isEmpty()) return;
            android.content.SharedPreferences sp =
                    getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE);
            String s = sp.getString("queue_sav", "");
            if (s.length() == 0) return;
            if (System.currentTimeMillis() - sp.getLong("queue_ts", 0) > 30 * 60_000L) {
                sp.edit().remove("queue_sav").apply();
                return;
            }
            org.json.JSONArray arr = new org.json.JSONArray(s);
            int restored = 0;
            synchronized (QUEUE) {
                for (int i = 0; i < arr.length() && QUEUE.size() < QUEUE_MAX; i++) {
                    org.json.JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String u = o.optString("u", "");
                    if (u.startsWith("http")) {
                        QUEUE.add(new String[]{u, o.optString("d", ""),
                                o.optString("r", ""), o.optString("a", "0")});
                        restored++;
                    }
                }
            }
            sp.edit().remove("queue_sav").apply();
            if (restored > 0) {
                broadcast("start", "رجّعنا " + restored + " من الطابور المحفوظ ✓", null);
            }
        } catch (Exception ignored) {}
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        ensureChannels(nm);
        if (intent != null && ACTION_CANCEL.equals(intent.getAction())) {
            cancelled = true;
            synchronized (QUEUE) { QUEUE.clear(); }
            persistQueue();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        String url = intent == null ? null : intent.getStringExtra(EXTRA_URL);
        if (url == null || url.trim().length() == 0) {
            stopSelf();
            return START_NOT_STICKY;
        }
        long now = System.currentTimeMillis();
        if (url.equals(lastUrl) && now - lastUrlTs < 15_000) {
            alert(nm, "الرابط ده جاري تحميله حاليًا — استنى ثواني", null);
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        lastUrl = url;
        lastUrlTs = now;
        // must call startForeground immediately after startForegroundService()
        startAsForeground("جاري التحضير…");
        final String fUrl = url.trim();
        final String fDirect = intent.getStringExtra(EXTRA_DIRECT);
        final String fRef = intent.getStringExtra(EXTRA_REF);
        final boolean fAudio = intent.getIntExtra(EXTRA_AUDIO, 0) == 1;
        if (worker != null && worker.isAlive()) {
            boolean queued;
            synchronized (QUEUE) {
                queued = QUEUE.size() < QUEUE_MAX;
                if (queued) QUEUE.add(new String[]{fUrl,
                        fDirect == null ? "" : fDirect, fRef == null ? "" : fRef,
                        fAudio ? "1" : "0"});
            }
            if (queued) {
                persistQueue();
                broadcast("start", "التحميل دخل الطابور — هيبدأ أول ما الحالي يخلص", null);
                updateNotif("في طابور: تحميل جديد في الانتظار…", -1);
            } else {
                alert(nm, "الطابور مليان (" + QUEUE_MAX + ") — استنى شوية وجرب تاني", null);
                broadcast("fail", "الطابور مليان، واحد في المرة", null);
            }
            return START_NOT_STICKY;
        }
        cancelled = false;
        // v3.8: a queue that survived a service kill (system pressure) resumes
        // right after the link that just arrived
        restoreQueue();
        worker = new Thread(() -> {
            String[] job = new String[]{fUrl,
                    fDirect == null ? "" : fDirect, fRef == null ? "" : fRef,
                    fAudio ? "1" : "0"};
            while (job != null && !cancelled) {
                runJob(job[0], job[1].length() > 0 ? job[1] : null,
                        job[2].length() > 0 ? job[2] : null, "1".equals(job[3]));
                synchronized (QUEUE) { job = QUEUE.isEmpty() ? null : QUEUE.remove(0); }
                persistQueue();
            }
            if (!cancelled) {
                stopForeground(true);
                stopSelf();
            }
        });
        worker.start();
        return START_NOT_STICKY;
    }

    private void startAsForeground(String text) {
        Notification n = buildProgress("Boooo", text, -1);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_FG, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_FG, n);
        }
    }

    private void ensureChannels(NotificationManager nm) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel p = new NotificationChannel(CH_PROGRESS, "تقدم التحميل", NotificationManager.IMPORTANCE_LOW);
            p.setShowBadge(false);
            nm.createNotificationChannel(p);
            NotificationChannel a = new NotificationChannel(CH_ALERTS, "تنبيهات التحميل", NotificationManager.IMPORTANCE_HIGH);
            nm.createNotificationChannel(a);
        }
    }

    private Notification buildProgress(String title, String text, int percent) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CH_PROGRESS)
                : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_down)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(0, "إلغاء", cancelPending());
        if (percent >= 0) b.setProgress(100, percent, false);
        else b.setProgress(0, 0, true);
        return b.build();
    }

    private PendingIntent cancelPending() {
        Intent i = new Intent(this, DownloadService.class).setAction(ACTION_CANCEL);
        int fl = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        return PendingIntent.getService(this, 0, i, fl);
    }

    private void updateNotif(String text, int percent) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.notify(NOTIF_FG, buildProgress("Boooo", text, percent));
    }

    private void alert(NotificationManager nm, String msg, String retryUrl) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CH_ALERTS)
                : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_down)
                .setContentTitle("Boooo")
                .setContentText(msg)
                .setAutoCancel(true);
        if (retryUrl != null) {
            Intent retry = new Intent(this, DownloadService.class).putExtra(EXTRA_URL, retryUrl);
            b.addAction(0, "إعادة المحاولة", PendingIntent.getService(this,
                    (int) (System.currentTimeMillis() % 50000), retry,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        }
        nm.notify((int) (System.currentTimeMillis() % 100000), b.build());
    }

    /** Thrown when the signed CDN URL died mid-job (403/410) — re-resolve needed. */
    private static class LinkExpiredException extends Exception {
        LinkExpiredException() { super("الرابط انتهت صلاحيته"); }
    }

    private static class InvalidMediaException extends Exception {
        InvalidMediaException(String m) { super(m); }
    }

    /**
     * Up to 3 cycles of resolve → download → verify. A file that fails
     * verification bans its backend for the session, so the next cycle resolves
     * through a different source until one produces a valid file. An expired
     * signed URL (403/410) just re-resolves — no backend is banned.
     */
    private void runJob(String pageUrl, String directUrl, String directRef, boolean audioOnly) {        Extractors.applyPrefs(this); // pace / watermark / filename settings live here
        jobPlat = LinkDetector.detect(pageUrl).name();
        jobSrcUrl = pageUrl;
        // v3.5: keep the CPU awake for the whole download — screen-off Doze
        // used to throttle long saves on battery-saver devices
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                wl = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "Boooo:dl");
                wl.setReferenceCounted(false);
                wl.acquire(30 * 60 * 1000L);
            }
        } catch (Exception ignored) {}
        try {
            enforceNetworkPref();
            LinkDetector.Platform p = LinkDetector.detect(pageUrl);
            String key = Extractors.chainKey(p);
            broadcast("start", "جاري تحليل الرابط…", null);
            updateNotif("جاري تحليل الرابط…", -1);
            Exception lastErr = null;
            for (int cycle = 1; cycle <= 3 && !cancelled; cycle++) {
                Extractors.VideoInfo info;
                if (p == LinkDetector.Platform.DIRECT) {
                    // v3.5: the pasted link IS the media (mp3/m4a/wav/ogg)
                    info = new Extractors.VideoInfo(pageUrl, "", null);
                    info.kind = "audio";
                } else if (audioOnly) {
                    // v3.3 audio path: resolve the post, then ride its sound track
                    info = resolveWithRetry(p, pageUrl, cycle == 1);
                    if (info.audioUrl == null || info.audioUrl.trim().length() == 0) {
                        if ("audio".equals(info.kind)) {
                            // music-only post: the main URL IS the audio track
                        } else {
                            throw new Exception("الصوت مش متاح للمنشور ده — نزّل الفيديو عادي وزر الصوت هيشتغل مع البوستات اللي فيها صوت مستقل");
                        }
                    } else {
                        Extractors.VideoInfo ai = new Extractors.VideoInfo(info.audioUrl,
                                info.audioTitle == null || info.audioTitle.length() == 0
                                        ? info.title : info.audioTitle, info.referer);
                        ai.kind = "audio";
                        info = ai;
                    }
                } else if (cycle == 1 && directUrl != null && directUrl.length() > 0) {
                    // quality picked in the panel — download that exact rendition
                    info = new Extractors.VideoInfo(directUrl, "", directRef);
                } else {
                    if (cycle > 1) {
                        broadcast("start", "بجرب مصدر تاني…", null);
                        updateNotif("بجرب مصدر تاني…", -1);
                    }
                    info = resolveWithRetry(p, pageUrl, cycle == 1);
                }
                String baseName = makeFileName(info, pageUrl);
                try {
                    // v3.5: show the real size up front — HEAD the CDN for Content-Length
                    long psize = probeSize(info.url, info.referer);
                    updateNotif("جاري التحميل" + (psize > 0 ? " (" + fmtMB(psize) + ")" : "")
                            + "… " + baseName, 0);
                    if (psize > 0) broadcast("start", "بدأ التحميل — الحجم " + fmtMB(psize), null);
                    // v3.6: on the final cycle an H.265 file is accepted with a
                    // warning instead of failing the whole job
                    Uri saved = downloadToGallery(info, baseName, cycle == 3);
                    Extractors.clearBans(key);
                    if (cancelled) return;
                    // session totals for the stats bento
                    android.content.SharedPreferences stats = getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE);
                    stats.edit().putLong("total_dl", stats.getLong("total_dl", 0) + savedCount)
                            .putLong("total_bytes", stats.getLong("total_bytes", 0) + savedBytes).apply();
                    doneNotif(saved);
                    if (hevcWarn) {
                        // v3.8: the wording knows where the file actually lives
                        boolean saf = getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)
                                .getString("saf_tree", "").length() > 0;
                        broadcast("done", saf
                                ? "اتحفظ بصيغة H.265 في مجلدك المختار — واتساب مش هيشغله، "
                                + "افتحه بمشغل زي VLC أو MX Player"
                                : "اتحفظ بصيغة H.265 — واتساب مش هيشغله لكن الجاليري والويفر "
                                + "هيشغلوه (ده أحسن مصدر متاح)",
                                saved == null ? null : saved.toString());
                    } else {
                        broadcast("done", doneText(), saved == null ? null : saved.toString());
                    }
                    return; // worker loop stops the service when the queue drains
                } catch (InvalidMediaException ime) {
                    lastErr = ime;
                    Extractors.banBackend(key, info.backend);
                    broadcast("start", "الملف مش متوافق — بجرب مصدر تاني تلقائيًا…", null);
                    updateNotif("الملف مش متوافق — بجرب مصدر تاني…", -1);
                } catch (LinkExpiredException le) {
                    // signed URL died — resolve again, same backend is still fine
                    lastErr = le;
                    broadcast("start", "الرابط انتهت صلاحيته — بجيبه من جديد تلقائيًا…", null);
                    updateNotif("الرابط انتهت صلاحيته — بجيبه من جديد…", -1);
                }
            }
            throw lastErr == null ? new Exception("فشل التحميل") : lastErr;
        } catch (Exception e) {
            if (cancelled) return;
            String msg = friendly(e.getMessage(), LinkDetector.detect(pageUrl));
            alert((NotificationManager) getSystemService(NOTIFICATION_SERVICE), msg, pageUrl);
            broadcast("fail", msg, null);
        } finally {
            if (wl != null) {
                try { wl.release(); } catch (Exception ignored) {}
                wl = null;
            }
        }
    }

    /** v3.5: Content-Length probe for the "(24MB)" line — 0 when unknown. */
    private long probeSize(String url, String referer) {
        try {
            HttpURLConnection c = HttpUtil.open(url, HttpUtil.UA_MOBILE, 10000);
            if (referer != null) c.setRequestProperty("Referer", referer);
            c.setRequestMethod("HEAD");
            long len = c.getContentLengthLong();
            c.disconnect();
            return len > 0 ? len : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    /** Translates raw chain errors into short, actionable messages. */
    private String friendly(String raw, LinkDetector.Platform p) {
        String m = raw == null ? "" : raw;
        String name = LinkDetector.platformName(p);
        if (m.contains("Url parsing")) {
            return "الرابط القصير غير صالح أو منتهي — افتح البوست في " + name
                    + " وانسخ الرابط من زر المشاركة وجرب تاني";
        }
        if (m.contains("403")) {
            return name + " حجب الطلبات من الشبكة دي مؤقتًا (403) — استنى دقيقة أو بدّل الشبكة (واي فاي/بيانات) وجرب تاني";
        }
        if (m.contains("410")) {
            return "الرابط انتهت صلاحيته (" + name + ") — جرب تاني وهيحتاج يتحل من جديد";
        }
        if (m.contains("429")) {
            return "طلبات كتير في وقت قصير (" + name + ") — استنى دقيقة وجرب تاني";
        }
        if (m.contains("rate-limit")) {
            return "الخدمة الوسيطة وصلت حدودها المجانية — استنى دقيقة وجرب تاني";
        }
        if (m.contains("تسجيل دخول")) {
            return "المنشور خاص أو محتاج تسجيل دخول — البوستات الخاصة مش بتتنزل بدون حساب";
        }
        if (m.contains("فشل الاستخراج")) {
            return "فشل الاستخراج من كل المصادر — تأكد إن البوست عام واعتدى تاني بعد دقيقة";
        }
        return m.length() > 140 ? m.substring(0, 140) : m;
    }

    private Extractors.VideoInfo resolveWithRetry(LinkDetector.Platform p, String url, boolean firstCycle) throws Exception {
        try {
            return Extractors.resolveFresh(p, url, this);
        } catch (Exception e1) {
            if (!firstCycle) throw e1;
            broadcast("start", "المحاولة الأولى فشلت — جاري إعادة المحاولة…", null);
            updateNotif("المحاولة الأولى فشلت — إعادة المحاولة…", -1);
            Thread.sleep(1500);
            return Extractors.resolveFresh(p, url, this);
        }
    }

    // ============================ content typing ============================

    /** Magic-byte classification — the URL extension is never trusted. */
    private String classifyBytes(byte[] head) {
        if (head == null || head.length < 12) return "unknown";
        if ((head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8) return "jpg";
        if ((head[0] & 0xFF) == 0x89 && head[1] == 'P') return "png";
        if (head[0] == 'R' && head[8] == 'W') return "webp";
        if (head[0] == 'G' && head[1] == 'I' && head[2] == 'F') return "gif";
        if (head[4] == 'f' && head[5] == 't' && head[6] == 'y' && head[7] == 'p') {
            String brand = new String(head, 8, 4, java.nio.charset.StandardCharsets.US_ASCII);
            if (brand.startsWith("M4A") || brand.startsWith("m4a")) return "m4a";
            return "mp4";
        }
        if (head[0] == 'I' && head[1] == 'D' && head[2] == '3') return "mp3";
        if ((head[0] & 0xFF) == 0xFF && (head[1] & 0xE0) == 0xE0 && head.length > 1024) return "mp3";
        String low = new String(head, 0, Math.min(head.length, 2048),
                java.nio.charset.StandardCharsets.UTF_8).toLowerCase();
        if (low.contains("<!doctype html") || low.contains("<html")) return "html";
        if (head[4] == 's' && head[5] == 't' && head[6] == 'y' && head[7] == 'p') return "mp4";
        return "unknown";
    }

    private String extOf(String kind) {
        switch (kind) {
            case "jpg": case "jpeg": return ".jpg";
            case "png": return ".png";
            case "webp": return ".webp";
            case "gif": return ".gif";
            case "m4a": return ".m4a";
            case "mp3": return ".mp3";
            default: return ".mp4";
        }
    }

    private String mimeOf(String kind) {
        switch (kind) {
            case "jpg": return "image/jpeg";
            case "png": return "image/png";
            case "webp": return "image/webp";
            case "gif": return "image/gif";
            case "m4a": return "audio/mp4";
            case "mp3": return "audio/mpeg";
            default: return "video/mp4";
        }
    }

    /** Human label for the success notice. */
    private String kindLabel(String kind, int count) {
        switch (kind) {
            case "jpg": case "png": case "webp": case "gif":
                return count > 1 ? count + " صور" : "صورة";
            case "m4a": case "mp3":
                return "الصوت";
            default:
                return "الفيديو";
        }
    }

    private String doneText() {
        return "تم حفظ " + savedKindLabel + " (" + fmtMB(savedBytes) + ")"
                + (savedCount > 1 ? " — " + savedCount + " ملفات" : "");
    }

    // ============================ download & publish ============================

    /**
     * Downloads every media of the post (photo posts carry several), each into
     * a temp file, classifies the real content, validates it, then publishes it
     * under the correct name/MIME. Nothing invalid reaches the gallery.
     */
    private Uri downloadToGallery(Extractors.VideoInfo info, String baseName, boolean acceptHevc) throws Exception {
        List<String> urls = new ArrayList<>();
        urls.add(info.url);
        if ("image".equals(info.kind) && info.extraUrls != null) urls.addAll(info.extraUrls);
        boolean multi = urls.size() > 1;
        Uri first = null;
        savedCount = 0;
        savedBytes = 0;
        hevcWarn = false;
        transcoded = null;
        for (int i = 0; i < urls.size() && !cancelled; i++) {
            String suffix = multi ? String.format(Locale.US, "_%02d", i + 1) : "";
            File tmp = new File(getCacheDir(), "boooo_" + System.currentTimeMillis() + "_" + i);
            File use = tmp; // may be swapped for the remuxed copy (v3.6)
            try {
                savedBytes += robustPipeToFile(urls.get(i), info.referer, tmp);
                byte[] head = readHead(tmp);
                String kind = classifyBytes(head);
                if (kind.equals("html")) {
                    throw new InvalidMediaException("الرابط رجّع صفحة ويب مش وسائط — بنجرب مصدر تاني");
                }
                if (kind.equals("unknown")) {
                    throw new InvalidMediaException("الملف مش MP4 سليم — بنجرب مصدر تاني");
                }
                // "فيديو نزل صورة": a video-expecting backend handing back a poster
                // image means that source is wrong — reject it, the next backend
                // (embed/graphql) returns the real video_url
                if ("video".equals(info.kind)
                        && (kind.equals("jpg") || kind.equals("png") || kind.equals("webp") || kind.equals("gif"))) {
                    throw new InvalidMediaException("المصدر رجّع صورة بدل الفيديو — بنجرب مصدر تاني");
                }
                validateFile(tmp, head, kind, acceptHevc);
                if (transcoded != null) { // v3.7: the H.264 copy replaces the HEVC one
                    use = transcoded;
                    head = readHead(use);
                    kind = classifyBytes(head);
                }
                // v3.6: fragmented downloads (styp/msdh brand) confuse gallery
                // players and WhatsApp — repack into one clean progressive MP4
                String brand = new String(head, 8, 4, java.nio.charset.StandardCharsets.US_ASCII);
                if (transcoded == null && kind.equals("mp4")
                        && (brand.startsWith("styp") || brand.startsWith("msdh"))) {
                    try {
                        File fixed = remuxToProgressive(tmp);
                        if (fixed != null && fixed.length() > 4096
                                && classifyBytes(readHead(fixed)).equals("mp4")) {
                            use = fixed;
                        } else if (fixed != null) fixed.delete();
                    } catch (Exception rx) { /* keep the original — it may still play */ }
                }
                String fname = baseName + suffix + extOf(kind);
                if (i == 0) savedKindLabel = kindLabel(kind, urls.size());
                publish(use, fname, mimeOf(kind), kind);
                savedCount++;
                if (first == null) first = galleryUri(fname);
                // photo posts: keep the caption next to the images
                if (i == 0 && "image".equals(info.kind) && info.title != null
                        && info.title.trim().length() > 0) {
                    saveCaption(info.title.trim(), baseName);
                }
            } finally {
                tmp.delete();
                if (use != tmp) use.delete();
            }
        }
        if (first == null) throw new Exception("cancelled");
        return first;
    }

    // ============================ v3.6 WhatsApp compatibility ============================

    /**
     * Fragmented downloads (styp/msdh brands) confuse gallery players and
     * WhatsApp. Copies the tracks into one clean progressive MP4 — codec
     * untouched, only the container is rebuilt.
     */
    private File remuxToProgressive(File src) throws Exception {
        android.media.MediaExtractor probe = new android.media.MediaExtractor();
        try {
            probe.setDataSource(src.getAbsolutePath());
            android.media.MediaFormat vf = null, af = null;
            for (int i = 0; i < probe.getTrackCount(); i++) {
                android.media.MediaFormat fmt = probe.getTrackFormat(i);
                String mime = fmt.getString(android.media.MediaFormat.KEY_MIME);
                if (mime == null) continue;
                if (mime.startsWith("video/") && vf == null) vf = fmt;
                else if (mime.startsWith("audio/") && af == null) af = fmt;
            }
            if (vf == null) throw new Exception("مفيش مسار فيديو للتصليح");
            File out = new File(src.getAbsolutePath() + ".fix");
            android.media.MediaMuxer mux = new android.media.MediaMuxer(
                    out.getAbsolutePath(),
                    android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            try {
                int vIdx = mux.addTrack(vf);
                int aIdx = af != null ? mux.addTrack(af) : -1;
                mux.start();
                boolean any = copyTrack(src.getAbsolutePath(), "video/", vIdx, mux);
                if (aIdx >= 0) copyTrack(src.getAbsolutePath(), "audio/", aIdx, mux);
                if (!any) throw new Exception("فشل نسخ المسارات");
                return out;
            } finally {
                try { mux.stop(); } catch (Exception ignored) {}
                try { mux.release(); } catch (Exception ignored) {}
            }
        } finally {
            try { probe.release(); } catch (Exception ignored) {}
        }
    }

    /** Streams one track into the muxer with a dedicated extractor. */
    private boolean copyTrack(String path, String mimePrefix, int dstTrack,
            android.media.MediaMuxer mux) throws Exception {
        android.media.MediaExtractor ex = new android.media.MediaExtractor();
        try {
            ex.setDataSource(path);
            int src = -1;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                String mime = ex.getTrackFormat(i).getString(android.media.MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith(mimePrefix)) { src = i; break; }
            }
            if (src < 0) return false;
            ex.selectTrack(src);
            java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocate(1024 * 1024);
            android.media.MediaCodec.BufferInfo info = new android.media.MediaCodec.BufferInfo();
            while (true) {
                int sz = ex.readSampleData(buf, 0);
                if (sz < 0) break;
                info.set(0, sz, ex.getSampleTime(), ex.getSampleFlags());
                mux.writeSampleData(dstTrack, buf, info);
                ex.advance();
            }
            return true;
        } finally {
            try { ex.release(); } catch (Exception ignored) {}
        }
    }

    private byte[] readHead(File f) throws Exception {        InputStream in = new FileInputStream(f);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while (bos.size() < 65536 && (n = in.read(buf)) > 0) {
            bos.write(buf, 0, Math.min(n, 65536 - bos.size()));
        }
        in.close();
        return bos.toByteArray();
    }

    /** Codec/magic verification per real kind — invalid files never publish. */
    private void validateFile(File f, byte[] head, String kind, boolean acceptHevc) throws Exception {
        if (kind.equals("mp4")) {
            if (head.length < 30720) {
                throw new InvalidMediaException("الملف نزل ناقص (" + head.length + " بايت) — بنجرب مصدر تاني");
            }
            boolean boxed = true;
            String type = new String(head, 4, 4, java.nio.charset.StandardCharsets.US_ASCII);
            if (!(type.equals("ftyp") || type.equals("styp"))) {
                boxed = false;
                String[] boxes = {"ftyp", "moov", "mdat", "free", "skip", "wide"};
                for (String bx : boxes) {
                    if (indexOfBytes(head, bx.getBytes(java.nio.charset.StandardCharsets.UTF_8)) >= 0) {
                        boxed = true;
                        break;
                    }
                }
            }
            if (!boxed) {
                throw new InvalidMediaException("الملف مش MP4 سليم — بنجرب مصدر تاني");
            }
            // full-file scan: WhatsApp status rejects H.265/HEVC
            InputStream in = new FileInputStream(f);
            boolean hevc = Extractors.streamContainsHevc(in);
            in.close();
            if (hevc) {
                if (!acceptHevc) {
                    throw new InvalidMediaException("الفيديو بصيغة H.265 مش متوافقة مع واتساب — بنجرب مصدر تاني");
                }
                // v3.7: last cycle — try a REAL transcode to H.264 first.
                // Success = WhatsApp plays it. Any failure keeps the
                // save-with-warning path so the download is never lost.
                transcoded = null;
                if (Transcoder.canTranscode()) {
                    try {
                        File conv = Transcoder.toH264(f, frac -> {
                            int pct = Math.round(frac * 100f);
                            updateNotif("جاري تحويل الفيديو لصيغة واتساب… " + pct + "%", pct);
                        });
                        if (conv != null && conv.length() > 4096
                                && classifyBytes(readHead(conv)).equals("mp4")) {
                            transcoded = conv;
                        } else if (conv != null) conv.delete();
                    } catch (Exception tx) { /* warn path below */ }
                }
                if (transcoded == null) hevcWarn = true;
            }
        } else if (kind.equals("jpg")) {
            if (head.length < 3) throw new InvalidMediaException("الصورة نزلت تالفة — بنجرب مصدر تاني");
        } else if (kind.equals("png") || kind.equals("gif") || kind.equals("webp")) {
            if (head.length < 12) throw new InvalidMediaException("الصورة نزلت تالفة — بنجرب مصدر تاني");
        } else if (kind.equals("m4a") || kind.equals("mp3")) {
            if (head.length < 1024) throw new InvalidMediaException("الملف الصوتي نزل ناقص — بنجرب مصدر تاني");
        }
    }

    private void saveCaption(String text, String baseName) {
        try {
            String name = baseName + "_caption.txt";
            byte[] data = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                cv.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/VideoSaver");
                cv.put(MediaStore.MediaColumns.IS_PENDING, 1);
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) return;
                OutputStream os = getContentResolver().openOutputStream(uri);
                os.write(data);
                os.close();
                cv.clear();
                cv.put(MediaStore.MediaColumns.IS_PENDING, 0);
                getContentResolver().update(uri, cv, null, null);
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), "VideoSaver");
                if (!dir.exists()) dir.mkdirs();
                OutputStream os = new FileOutputStream(new File(dir, name));
                os.write(data);
                os.close();
            }
        } catch (Exception ignored) {}
    }

    private Uri lastPublished;

    /** Videos land in Movies/VideoSaver, images in Pictures, audio in Music. */
    private void publish(File tmp, String name, String mime, String kind) throws Exception {
        lastPublished = null;
        // v3.7: a user-chosen save folder (SAF) wins when set; any failure
        // falls back to the gallery path below
        String tree = getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)
                .getString("saf_tree", "");
        if (tree.length() > 0) {
            try {
                lastPublished = publishSaf(tmp, name, mime, tree);
                return;
            } catch (Exception e) { /* fall back to the gallery */ }
        }
        boolean image = kind.equals("jpg") || kind.equals("png") || kind.equals("webp") || kind.equals("gif");
        boolean audio = kind.equals("m4a") || kind.equals("mp3");
        String sub = image ? Environment.DIRECTORY_PICTURES
                : audio ? Environment.DIRECTORY_MUSIC
                : Environment.DIRECTORY_MOVIES;
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, sub + "/VideoSaver");
            cv.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri collection = image ? MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    : audio ? MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                    : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
            Uri uri = getContentResolver().insert(collection, cv);
            if (uri == null) throw new Exception("فشل إنشاء الملف في المعرض");
            try {
                OutputStream os = getContentResolver().openOutputStream(uri);
                FileInputStream in = new FileInputStream(tmp);
                byte[] buf = new byte[1 << 16];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                in.close();
                os.close();
                cv.clear();
                cv.put(MediaStore.MediaColumns.IS_PENDING, 0);
                getContentResolver().update(uri, cv, null, null);
                lastPublished = uri;
            } catch (Exception e) {
                try { getContentResolver().delete(uri, null, null); } catch (Exception ignored) {}
                throw e;
            }
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(sub), "VideoSaver");
            if (!dir.exists() && !dir.mkdirs()) {
                throw new Exception("تعذر إنشاء مجلد الحفظ — أعط صلاحية التخزين وارجع");
            }
            File f = new File(dir, name);
            FileInputStream in = new FileInputStream(tmp);
            OutputStream os = new FileOutputStream(f);
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            in.close();
            os.close();
            MediaScannerConnection.scanFile(this, new String[]{f.getAbsolutePath()},
                    new String[]{mime}, null);
            lastPublished = Uri.fromFile(f);
        }
    }

    /** v3.7: writes into the user-chosen SAF folder when one is set. */
    private Uri publishSaf(File tmp, String name, String mime, String treeStr) throws Exception {
        android.net.Uri treeUri = android.net.Uri.parse(treeStr);
        android.net.Uri dirUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(
                treeUri, android.provider.DocumentsContract.getTreeDocumentId(treeUri));
        android.net.Uri doc = android.provider.DocumentsContract.createDocument(
                getContentResolver(), dirUri, mime, name);
        if (doc == null) throw new Exception("تعذر إنشاء الملف في المجلد المختار");
        try {
            InputStream in = new FileInputStream(tmp);
            OutputStream os = getContentResolver().openOutputStream(doc, "w");
            if (os == null) throw new Exception("تعذر فتح الملف للكتابة");
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            in.close();
            os.close();
            return doc;
        } catch (Exception e) {
            try { getContentResolver().delete(doc, null, null); } catch (Exception ignored) {}
            throw e;
        }
    }

    private Uri galleryUri(String name) {
        if (lastPublished != null) return lastPublished;
        // legacy scan is async — approximate with a file URI
        File f = new File(new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), "VideoSaver"), name);
        return Uri.fromFile(f);
    }

    private int indexOfBytes(byte[] hay, byte[] nd) {
        outer:
        for (int i = 0; i <= hay.length - nd.length; i++) {
            for (int j = 0; j < nd.length; j++) {
                if (hay[i + j] != nd[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    /** Downloads with up to 3 attempts, resuming from the last received byte on retry. */
    private long robustPipeToFile(String url, String referer, File target) throws Exception {
        long offset = 0;
        Exception last = null;
        for (int attempt = 1; attempt <= 3 && !cancelled; attempt++) {
            try {
                OutputStream os = new FileOutputStream(target, offset > 0);
                long wrote = pipe(url, referer, os, offset);
                return offset + wrote;
            } catch (Exception e) {
                if ("cancelled".equals(e.getMessage())) throw e;
                if (e instanceof LinkExpiredException) throw e;
                last = e;
                if ("no-resume".equals(e.getMessage())) { offset = 0; attempt--; continue; }
                offset = target.length();
                if (attempt < 3) {
                    // growing backoff: 1.5s → 3s — CDN errors rarely clear instantly
                    updateNotif("انقطع الاتصال — بستكمل من " + fmtMB(offset) + "…", -1);
                    try { Thread.sleep(attempt == 1 ? 1500 : 3000); } catch (InterruptedException ie) { throw e; }
                }
            }
        }
        throw last == null ? new Exception("فشل التحميل") : last;
    }

    /** Opens the URL following up to 5 redirects (CDNs love to bounce). */
    private HttpURLConnection follow(String url, String referer, long offset) throws Exception {
        String current = url;
        for (int hop = 0; hop < 5; hop++) {
            HttpURLConnection c = HttpUtil.open(current, HttpUtil.UA_MOBILE, 20000);
            if (referer != null) c.setRequestProperty("Referer", referer);
            if (offset > 0) c.setRequestProperty("Range", "bytes=" + offset + "-");
            int code;
            try {
                code = c.getResponseCode();
            } catch (Exception e) {
                c.disconnect();
                throw new Exception("فشل الاتصال بالخادم");
            }
            HttpUtil.storeCookies(current, c); // v3.6: keep CDN sessions warm
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new Exception("رد توجيه بدون عنوان");
                current = new URL(new URL(current), loc).toString();
                continue;
            }
            if (code == 403 || code == 410) {
                // signed CDN URLs expire fast — a fresh resolve gets a new one
                c.disconnect();
                throw new LinkExpiredException();
            }
            return c;
        }
        throw new Exception("عدد كبير من عمليات إعادة التوجيه");
    }

    /** Streams the body; returns bytes written this pass (for resume math). */
    private long pipe(String url, String referer, OutputStream out, long offset) throws Exception {
        HttpURLConnection c = follow(url, referer, offset);
        int code = c.getResponseCode();
        if (code == 416) { // range beyond file size — treat as complete
            c.disconnect();
            try { out.close(); } catch (Exception ignored) {}
            return 0;
        }
        if (code == 200 && offset > 0) { // server ignored the Range header — restart from scratch
            c.disconnect();
            throw new Exception("no-resume");
        }
        if (code < 200 || code >= 300) {
            c.disconnect();
            throw new Exception("فشل التحميل (HTTP " + code + ")");
        }
        long len = c.getContentLengthLong();
        long total = code == 206 ? offset + len : len;
        long startedAt = System.currentTimeMillis();
        InputStream in = c.getInputStream();
        byte[] buf = new byte[1 << 16];
        long done = offset, lastNotif = 0;
        int n;
        try {
            while ((n = in.read(buf)) > 0) {
                if (cancelled) throw new Exception("cancelled");
                out.write(buf, 0, n);
                done += n;
                long now = System.currentTimeMillis();
                if (now - lastNotif > 500) {
                    lastNotif = now;
                    int pct = total > 0 ? (int) (done * 100 / total) : -1;
                    double secs = Math.max(0.5, (now - startedAt) / 1000.0);
                    updateNotif("جاري التحميل… " + fmtMB(done)
                            + (total > 0 ? " / " + fmtMB(total) : "")
                            + " • " + String.format(Locale.US, "%.1f MB/s",
                                    ((done - offset) / 1048576.0) / secs), pct);
                    // live progress for the floating panel (registered receiver)
                    broadcastProgress(pct);
                }
            }
        } finally {
            try { in.close(); } catch (Exception ignored) {}
            try { out.close(); } catch (Exception ignored) {}
            c.disconnect();
        }
        if (total > 0 && done < total) throw new Exception("اتقطع الاتصال عند " + fmtMB(done));
        return done - offset;
    }

    /**
     * Wi-Fi-only setting (v3.4): when enabled, jobs on metered connections
     * (mobile data / hotspots) refuse politely instead of burning the quota.
     */
    private void enforceNetworkPref() throws Exception {
        android.content.SharedPreferences sp =
                getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE);
        if (sp.getInt("wifi_only", 0) != 1) return;
        android.net.ConnectivityManager cm =
                (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (cm == null) return;
        android.net.Network n = cm.getActiveNetwork();
        if (n == null) throw new Exception("مفيش اتصال بالإنترنت أصلًا");
        android.net.NetworkCapabilities cap = cm.getNetworkCapabilities(n);
        if (cap == null || !cap.hasCapability(
                android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
            throw new Exception("الاتصال مش مستقر — افحص النت وجرب تاني");
        }
        boolean metered = !cap.hasCapability(
                android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        if (metered) throw new Exception(
                "خيار «Wi-Fi فقط» شغال — وصّل بالواي فاي أو اقفل الخيار من الإعدادات");
    }

    private void doneNotif(Uri uri) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CH_ALERTS)
                : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_down)
                .setContentTitle("تم التحميل ✓")
                .setContentText(doneText() + " — اضغط للفتح")
                .setAutoCancel(true);
        if (uri != null) {
            Intent open = new Intent(Intent.ACTION_VIEW);
            open.setDataAndType(uri, guessMime(uri));
            open.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent openPi = PendingIntent.getActivity(this, 1001, open,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            b.setContentIntent(openPi);
            // v3.4: an explicit open button next to the share one
            b.addAction(0, "فتح", openPi);
            // auto-open setting: the open activity comes up right after saving
            android.content.SharedPreferences sp =
                    getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE);
            if (sp.getInt("auto_open", 0) == 1) {
                b.setFullScreenIntent(openPi, true);
            }
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType(guessMime(uri));
            share.putExtra(Intent.EXTRA_STREAM, uri);
            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent chooser = Intent.createChooser(share, "مشاركة الملف");
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            b.addAction(0, "مشاركة", PendingIntent.getActivity(this, 1002, chooser,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        }
        nm.notify((int) (System.currentTimeMillis() % 100000), b.build());
        // sound setting: a short clean ack tone (no bundled audio needed)
        if (getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE).getInt("snd_done", 0) == 1) {
            try {
                android.media.ToneGenerator tg = new android.media.ToneGenerator(
                        android.media.AudioManager.STREAM_NOTIFICATION, 80);
                tg.startTone(android.media.ToneGenerator.TONE_PROP_ACK, 150);
            } catch (Exception ignored) {}
        }
        // haptic setting: short double buzz on success
        if (getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE).getInt("haptic", 1) == 1) {
            try {
                android.os.Vibrator v = (android.os.Vibrator) getSystemService(VIBRATOR_SERVICE);
                if (v != null) {
                    if (Build.VERSION.SDK_INT >= 26) {
                        v.vibrate(android.os.VibrationEffect.createWaveform(
                                new long[]{0, 60, 90, 60}, -1));
                    } else {
                        v.vibrate(120);
                    }
                }
            } catch (Exception ignored) {}
        }
    }

    private String guessMime(Uri uri) {
        String s = uri.toString().toLowerCase();
        if (s.contains(".jpg") || s.contains(".jpeg")) return "image/jpeg";
        if (s.contains(".png")) return "image/png";
        if (s.contains(".webp")) return "image/webp";
        if (s.contains(".gif")) return "image/gif";
        if (s.contains(".m4a")) return "audio/mp4";
        if (s.contains(".mp3")) return "audio/mpeg";
        return "video/mp4";
    }

    private void broadcast(String state, String msg, String uri) {
        Intent i = new Intent(ACTION_STATE).setPackage(getPackageName());
        i.putExtra(EXTRA_STATE, state);
        i.putExtra(EXTRA_MSG, msg);
        if (uri != null) i.putExtra(EXTRA_URI, uri);
        if (jobPlat != null) i.putExtra(EXTRA_PLAT, jobPlat);
        if (jobSrcUrl != null) i.putExtra(EXTRA_SRC_URL, jobSrcUrl);
        sendBroadcast(i);
    }

    /** Live progress line for the floating panel chip. */
    private void broadcastProgress(int pct) {
        Intent i = new Intent(ACTION_STATE).setPackage(getPackageName());
        i.putExtra(EXTRA_STATE, "progress");
        i.putExtra(EXTRA_MSG, pct >= 0 ? "جاري التحميل… " + pct + "%" : "جاري التحميل…");
        sendBroadcast(i);
    }

    private static final Pattern P_USER = Pattern.compile("@([A-Za-z0-9._]+)");

    /** {username_}{title_}timestamp — trimmed, filesystem-safe. */
    private String makeFileName(Extractors.VideoInfo info, String pageUrl) {
        String user = "";
        if (Extractors.fnUser && pageUrl != null) {
            Matcher m = P_USER.matcher(pageUrl);
            if (m.find()) user = m.group(1).replace(".", "_");
        }
        String base = info.title == null ? "" : info.title.replaceAll("[\\\\/:*?\"<>|\\n\\r\\t]", " ").trim();
        if (base.length() > 32) base = base.substring(0, 32).trim();
        StringBuilder sb = new StringBuilder();
        String pre = Extractors.fnPrefix == null ? "" : Extractors.fnPrefix.trim();
        if (pre.length() > 0) sb.append(pre).append("_");
        if (user.length() > 0) sb.append(user);
        if (base.length() > 0) {
            if (sb.length() > 0) sb.append("_");
            sb.append(base);
        }
        if (sb.length() == 0) sb.append("video");
        if (Extractors.fnDate) {
            String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            sb.append("_").append(ts);
        }
        return sb.toString().replaceAll("\\s+", "_");
    }

    private String fmtMB(long b) {
        return String.format(Locale.US, "%.1f MB", b / 1048576.0);
    }
}
