package zs.videosaver;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import zs.videosaver.engine.CapRegistry;
import zs.videosaver.engine.ChunkedTransfer;
import zs.videosaver.engine.MPD;
import zs.videosaver.engine.RetryPolicy;
import zs.videosaver.engine.Router;
import zs.videosaver.engine.SegFetch;
import zs.videosaver.engine.TaskDB;
import zs.videosaver.engine.UrlIntel;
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
 *
 * v5.0 (ب4 — parallel): up to 2-3 jobs run at the same time (setting
 * «parallel_dl», default 2). A single dispatcher thread owns all queue state
 * transitions and submits jobs to a small fixed pool; every active job gets
 * its own progress notification (slot id) plus one summary foreground
 * notification. All notification writes go through one lock, so no matter
 * which worker thread reports, the notification surface stays consistent.
 * Cancel has two levels: a per-job «إلغاء» action on its own notification and
 * the summary «إلغاء الكل» which also wipes the waiting queue.
 */
public class DownloadService extends Service {

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(Loc.wrap(base));
    }

    public static final String EXTRA_URL = "url";
    public static final String EXTRA_DIRECT = "direct_url";
    public static final String EXTRA_REF = "direct_ref";
    /** v3.3: audio-only download — resolves the post, grabs its MP3/M4A track. */
    public static final String EXTRA_AUDIO = "audio_only";
    public static final String ACTION_CANCEL = "zs.videosaver.CANCEL";
    public static final String ACTION_CANCEL_ONE = "zs.videosaver.CANCEL_ONE";
    public static final String EXTRA_SLOT = "slot";
    public static final String ACTION_STATE = "zs.videosaver.STATE";
    /**
     * v7.1.3: fired after EVERY successful save (legacy MediaStore/SAF, engine
     * publish, audio side-track) so open screens (ملفاتي, Download Center)
     * refresh instantly instead of showing a stale list that "lost" the file.
     */
    public static final String ACTION_LIB_CHANGED = "zs.videosaver.LIB_CHANGED";
    public static final String EXTRA_STATE = "state"; // start | done | fail
    public static final String EXTRA_MSG = "msg";
    public static final String EXTRA_URI = "uri";
    public static final String EXTRA_PLAT = "plat";
    /** v3.5: the source page URL rides along so history can re-download. */
    public static final String EXTRA_SRC_URL = "src_url";
    /** v6.5 #4: queue priority — 1 jumps ahead of the waiting queue. */
    public static final String EXTRA_PRIO = "prio";
    /** v6.5 #5: first-frame dHash of the finished file (dedup guard). */
    public static final String EXTRA_PHASH = "ph";
    /** v6.5 #5: display name of the library twin the guard matched. */
    public static final String EXTRA_DUPNAME = "dup_name";
    /** v6.0 Aurora Core: REAL measured speed (bytes/s) + ETA seconds. */
    public static final String EXTRA_BPS = "bps";
    public static final String EXTRA_ETA = "eta";
    /** v6.0: pause/resume the whole queue (notification toggle). */
    public static final String ACTION_PAUSE = "zs.videosaver.PAUSE_DL";
    // v7.0 HyperDownload: per-task controls for the Download Center (§12)
    public static final String EXTRA_TASK_ID = "task_id";
    public static final String ACTION_PAUSE_ONE = "zs.videosaver.PAUSE_ONE";
    public static final String ACTION_RESUME_ONE = "zs.videosaver.RESUME_ONE";
    public static final String ACTION_CANCEL_TASK = "zs.videosaver.CANCEL_TASK";
    public static final String ACTION_RETRY_ONE = "zs.videosaver.RETRY_ONE";
    private volatile boolean paused = false;
    private final java.util.Map<Long, ChunkedTransfer.Control> chunkCtl =
            new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<Long, SegFetch.Control> segCtlMap =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static final String CH_PROGRESS = "dl_progress";
    private static final String CH_ALERTS = "dl_alerts";
    private static final int NOTIF_FG = 1; // summary
    private static final int NOTIF_JOB = 101; // per-job ids: 101..103
    private static final int MAX_SLOTS = 3;

    /** Same link within 15s = accidental double tap — ignored, not re-downloaded. */
    private static String lastUrl = null;
    private static long lastUrlTs = 0;

    /** Pending downloads — tapping "تنزيل" while busy queues instead of rejecting. */
    private static final java.util.List<String[]> QUEUE = new java.util.ArrayList<>();
    private static final int QUEUE_MAX = 5;

    private final Object GATE = new Object(); // queue/dispatch/notification lock
    private final java.util.Map<Integer, ActiveJob> ACTIVE = new java.util.LinkedHashMap<>();
    private java.util.concurrent.ExecutorService pool = null;
    private Thread dispatcher = null;
    private volatile boolean svcCancelled = false;
    private boolean fgUp = false;

    /** v5.0: one self-contained download job — all per-run state lives here. */
    private class ActiveJob {
        final int slot;
        final String url, direct, ref;
        final boolean audio;
        volatile boolean cancelled = false;
        String plat = null;
        String srcUrl = null;
        int savedCount = 0;
        long savedBytes = 0;
        String kindLabel = getString(R.string.c_dls_kind_video);
        boolean hevcWarn = false;
        File transcoded = null;
        Uri lastPublished = null;
        volatile String lastFname = null; // v7.1.3: last published file name (TaskDB row for legacy jobs)
        String lastText = "";   // latest notification line (summary reads it)
        int lastPct = -1;
        String sha256 = null;   // v6.0: streamed SHA-256 of the saved bytes
        android.os.PowerManager.WakeLock wl = null;
        long taskId = 0;              // v7.0: TaskDB row (Download Center identity)
        volatile String engResult = null; // done|failed|expired|cancelled
        volatile String engMsg = null;
        long engT0 = 0;
        // v7.1.4 DASH merge: when the plan carries a separate audio track the
        // video is staged here instead of being published at once, so the
        // muxer can produce ONE complete file (fallback: honest sidecar).
        volatile boolean deferPublish = false;
        volatile File stagedVideo = null;
        volatile File stagedAudio = null;
        // v7.1.4: where the last publish ACTUALLY went (honest «where» text)
        volatile boolean lastSaf = false;

        ActiveJob(int slot, String url, String direct, String ref, boolean audio) {
            this.slot = slot;
            this.url = url;
            this.direct = direct;
            this.ref = ref;
            this.audio = audio;
        }
    }

    // ================= queue persistence (v3.8) =================
    // START_NOT_STICKY means the system may kill this service under pressure;
    // without a persisted copy the waiting links died with the process. The
    // queue is rewritten after every add/dequeue/clear and resumes on the next
    // start (within 30 minutes — stale links are dropped).

    private void persistQueue() {
        try {
            org.json.JSONArray arr = new org.json.JSONArray();
            synchronized (GATE) {
                for (String[] j : QUEUE) {
                    org.json.JSONObject o = new org.json.JSONObject();
                    o.put("u", j[0]);
                    o.put("d", j[1]);
                    o.put("r", j[2]);
                    o.put("a", j[3]);
                    o.put("p", j.length > 4 ? j[4] : "0");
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
            synchronized (GATE) {
                if (!QUEUE.isEmpty()) return;
            }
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
            synchronized (GATE) {
                for (int i = 0; i < arr.length() && QUEUE.size() < QUEUE_MAX; i++) {
                    org.json.JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String u = o.optString("u", "");
                    if (u.startsWith("http")) {
                        QUEUE.add(new String[]{u, o.optString("d", ""),
                                o.optString("r", ""), o.optString("a", "0"),
                                o.optString("p", "0")});
                        restored++;
                    }
                }
            }
            sp.edit().remove("queue_sav").apply();
            if (restored > 0) {
                broadcastStatic("start", getString(R.string.c_dls_queue_restored,
                        String.valueOf(restored)), null, null, null);
            }
        } catch (Exception ignored) {}
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    /** v5.0: 1..3 simultaneous jobs (settings section 03). */
    private int maxParallel() {
        int p = getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)
                .getInt("parallel_dl", 1);
        return p == 0 ? 1 : p == 2 ? 3 : 2;
    }

    private volatile boolean capsLoaded = false;
    /** v7.1.4: set by the publish paths — did the file actually land in the
     *  user-chosen SAF folder, or did that fail and fall back? */
    private volatile boolean lastPublishSaf = false;

    @Override
    public void onCreate() {
        super.onCreate();
        maybeRestoreCaps();
        // v7.1.4: a queue that survived a process kill resumes as soon as the
        // service comes back to life — even without a fresh paste
        restoreQueue();
        if (!QUEUE.isEmpty()) {
            startAsForeground();
            ensureDispatcher();
        }
    }

    /** v7.0: restore the capability registry snapshot once per process. */
    private void maybeRestoreCaps() {
        if (capsLoaded) return;
        capsLoaded = true;
        try {
            java.io.File cf = new java.io.File(getFilesDir(), "aurora_caps.json");
            if (cf.exists()) {
                java.io.FileInputStream fi = new java.io.FileInputStream(cf);
                byte[] b = new byte[(int) Math.min(60000, cf.length())];
                int n = fi.read(b);
                fi.close();
                if (n > 0) CapRegistry.loadJson(new String(b, 0, n, "UTF-8"));
            }
        } catch (Exception ignored) {}
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        maybeRestoreCaps();
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        ensureChannels(nm);
        if (intent != null && ACTION_CANCEL.equals(intent.getAction())) {
            cancelAll();
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_CANCEL_ONE.equals(intent.getAction())) {
            int slot = intent.getIntExtra(EXTRA_SLOT, -1);
            synchronized (GATE) {
                ActiveJob j = ACTIVE.get(slot);
                if (j != null) {
                    j.cancelled = true;
                    updateNotif(j, getString(R.string.c_dls_cancelling), -1);
                }
            }
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_PAUSE.equals(intent.getAction())) {
            paused = !paused;
            getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)
                    .edit().putInt("dl_global_pause", paused ? 1 : 0).apply();
            refreshSummary();
            synchronized (GATE) { GATE.notifyAll(); }
            return START_NOT_STICKY;
        }
        // ---- v7.0: per-task pause/resume/cancel/retry (Download Center) ----
        if (intent != null && ACTION_PAUSE_ONE.equals(intent.getAction())) {
            long id = intent.getLongExtra(EXTRA_TASK_ID, -1);
            ChunkedTransfer.Control c = chunkCtl.get(id);
            SegFetch.Control sc = segCtlMap.get(id);
            if (c != null) c.pause.set(true);
            if (sc != null) sc.pause.set(true);
            TaskDB.state(this, id, TaskDB.S_PAUSED, null);
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_RESUME_ONE.equals(intent.getAction())) {
            long id = intent.getLongExtra(EXTRA_TASK_ID, -1);
            ChunkedTransfer.Control c = chunkCtl.get(id);
            SegFetch.Control sc = segCtlMap.get(id);
            if (c != null) c.pause.set(false);
            if (sc != null) sc.pause.set(false);
            TaskDB.state(this, id, TaskDB.S_DOWNLOADING, null);
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_CANCEL_TASK.equals(intent.getAction())) {
            long id = intent.getLongExtra(EXTRA_TASK_ID, -1);
            ChunkedTransfer.Control c = chunkCtl.get(id);
            SegFetch.Control sc = segCtlMap.get(id);
            if (c != null) c.cancel.set(true);
            if (sc != null) sc.cancel.set(true);
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_RETRY_ONE.equals(intent.getAction())) {
            long id = intent.getLongExtra(EXTRA_TASK_ID, -1);
            TaskDB.Row r = TaskDB.get(this, id);
            if (r != null && r.url != null && r.url.length() > 0) {
                Intent ni = new Intent(this, DownloadService.class)
                        .putExtra(EXTRA_URL, r.url)
                        .putExtra(EXTRA_DIRECT,
                                Router.M_DIRECT.equals(r.method) ? r.url : "")
                        .putExtra(EXTRA_PRIO, r.prio);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(ni);
                else startService(ni);
            }
            return START_NOT_STICKY;
        }
        String url = intent == null ? null : intent.getStringExtra(EXTRA_URL);
        if (url == null || url.trim().length() == 0) {
            maybeStopIdle();
            return START_NOT_STICKY;
        }
        long now = System.currentTimeMillis();
        if (url.equals(lastUrl) && now - lastUrlTs < 15_000) {
            alert(nm, getString(R.string.c_dls_dupe), null);
            return START_NOT_STICKY;
        }
        lastUrl = url;
        lastUrlTs = now;
        svcCancelled = false;
        final String fUrl = url.trim();
        final String fDirect = intent.getStringExtra(EXTRA_DIRECT);
        final String fRef = intent.getStringExtra(EXTRA_REF);
        final boolean fAudio = intent.getIntExtra(EXTRA_AUDIO, 0) == 1;
        // v6.0 Aurora Core: duplicate task detection — the same link already
        // queued or actively downloading is dropped, never duplicated
        synchronized (GATE) {
            boolean dup = false;
            for (String[] q : QUEUE) {
                if (q.length > 0 && fUrl.equals(q[0])) { dup = true; break; }
            }
            if (!dup) {
                for (ActiveJob a : ACTIVE.values()) {
                    if (fUrl.equals(a.url)) { dup = true; break; }
                }
            }
            if (dup) {
                alert(nm, getString(R.string.c_dls_dup), null);
                broadcastStatic("fail", getString(R.string.c_dls_dup), null, fUrl, null);
                return START_NOT_STICKY;
            }
        }
        // v6.5 #4: fresh user intent (paste core / bubble) rides ahead of
        // background redownloads and watch-engine fetches in the queue —
        // gated by the "prio_new" settings chip (default: on)
        boolean prio = intent.getIntExtra(EXTRA_PRIO, 0) == 1
                && getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)
                        .getInt("prio_new", 1) == 1;
        boolean queued;
        synchronized (GATE) {
            queued = QUEUE.size() < QUEUE_MAX;
            if (queued) QUEUE.add(new String[]{fUrl,
                    fDirect == null ? "" : fDirect, fRef == null ? "" : fRef,
                    fAudio ? "1" : "0", prio ? "1" : "0"});
        }
        if (!queued) {
            alert(nm, getString(R.string.c_dls_queue_full, String.valueOf(QUEUE_MAX)), null);
            broadcastStatic("fail", getString(R.string.c_dls_queue_full_brief), null, fUrl, null);
            return START_NOT_STICKY;
        }
        persistQueue();
        startAsForeground();
        // must call startForeground immediately after startForegroundService()
        if (ACTIVE.isEmpty() && QUEUE.size() == 1) {
            restoreQueue(); // v3.8: a queue that survived a service kill resumes
            broadcastStatic("start", getString(R.string.c_dls_preparing), null, fUrl, null);
        } else {
            broadcastStatic("start", getString(R.string.c_dls_queued), null, fUrl, null);
        }
        refreshSummary();
        ensureDispatcher();
        return START_NOT_STICKY;
    }

    private void cancelAll() {
        svcCancelled = true;
        synchronized (GATE) {
            QUEUE.clear();
            for (ActiveJob j : ACTIVE.values()) j.cancelled = true;
            GATE.notifyAll();
        }
        persistQueue();
        stopForeground(true);
        fgUp = false;
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                this::stopSelf, 1200); // give the workers a beat to notice
    }

    /** Idle → dismiss the foreground and die (only the dispatcher calls this). */
    private void maybeStopIdle() {
        synchronized (GATE) {
            if (!ACTIVE.isEmpty() || !QUEUE.isEmpty()) return;
        }
        stopForeground(true);
        fgUp = false;
        stopSelf();
    }

    private void ensureDispatcher() {
        synchronized (GATE) {
            if (dispatcher != null && dispatcher.isAlive()) return;
            dispatcher = new Thread(this::dispatchLoop, "boooo-dispatch");
            dispatcher.start();
        }
    }

    /**
     * v5.0 dispatcher: the only thread that moves jobs from QUEUE to ACTIVE.
     * All capacity/queue decisions happen under GATE; workers report back via
     * finishJob which notifies this loop to refill the slots.
     */
    private void dispatchLoop() {
        if (pool == null || pool.isShutdown()) {
            pool = java.util.concurrent.Executors.newFixedThreadPool(MAX_SLOTS);
        }
        while (true) {
            ActiveJob j = null;
            synchronized (GATE) {
                while (true) {
                    if (svcCancelled) return;
                    // v6.0: global pause — parked jobs keep their slots and resume
                    if (paused) {
                        try { GATE.wait(); } catch (InterruptedException e) { return; }
                        continue;
                    }
                    if (QUEUE.isEmpty()) {
                        if (ACTIVE.isEmpty()) {
                            if (fgUp) {
                                stopForeground(true);
                                fgUp = false;
                            }
                            stopSelf();
                            return;
                        }
                        try { GATE.wait(); } catch (InterruptedException e) { return; }
                        continue;
                    }
                    if (ACTIVE.size() >= maxParallel()) {
                        try { GATE.wait(); } catch (InterruptedException e) { return; }
                        continue;
                    }
                    int slot = -1;
                    for (int s = 0; s < MAX_SLOTS; s++) {
                        if (!ACTIVE.containsKey(s)) { slot = s; break; }
                    }
                    if (slot < 0) { // defensive — capacity said yes but no slot
                        try { GATE.wait(); } catch (InterruptedException e) { return; }
                        continue;
                    }
                    // v6.5 #4: highest priority first — the "just pasted" item
                    // starts before older background work still waiting
                    int pick = 0;
                    for (int qi = 0; qi < QUEUE.size(); qi++) {
                        String[] qe = QUEUE.get(qi);
                        if (qe.length > 4 && "1".equals(qe[4])) { pick = qi; break; }
                    }
                    String[] job = QUEUE.remove(pick);
                    String u = job[0];
                    j = new ActiveJob(slot, u,
                            job[1].length() > 0 ? job[1] : null,
                            job[2].length() > 0 ? job[2] : null,
                            "1".equals(job[3]));
                    ACTIVE.put(slot, j);
                    persistQueue();
                    break;
                }
            }
            final ActiveJob fj = j;
            pool.execute(() -> {
                try {
                    runJob(fj);
                } finally {
                    finishJob(fj);
                }
            });
        }
    }

    private void finishJob(ActiveJob j) {
        // v7.0: keep the Download Center row in sync with the legacy outcome
        if (j.taskId > 0) {
            if (j.lastPublished != null) {
                TaskDB.state(this, j.taskId, TaskDB.S_DONE, null);
                TaskDB.setDest(this, j.taskId, j.lastPublished.toString());
            } else if (j.engResult == null) {
                TaskDB.state(this, j.taskId, TaskDB.S_FAILED,
                        j.lastText == null ? "failed" : j.lastText);
            }
            saveCaps();
        }
        if (j.wl != null) {
            try { j.wl.release(); } catch (Exception ignored) {}
            j.wl = null;
        }
        synchronized (GATE) {
            ACTIVE.remove(j.slot);
            nmClearJob(j.slot);
            persistQueue();
            GATE.notifyAll();
        }
        refreshSummary();
    }

    // ============================ notifications ============================

    private void startAsForeground() {
        if (fgUp) return;
        Notification n = buildProgress("Boooo", getString(R.string.c_dls_preparing), -1, 0);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_FG, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_FG, n);
        }
        fgUp = true;
    }

    private void ensureChannels(NotificationManager nm) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel p = new NotificationChannel(CH_PROGRESS, getString(R.string.c_dls_chan_progress), NotificationManager.IMPORTANCE_LOW);
            p.setShowBadge(false);
            nm.createNotificationChannel(p);
            NotificationChannel a = new NotificationChannel(CH_ALERTS, getString(R.string.c_dls_chan_alerts), NotificationManager.IMPORTANCE_HIGH);
            nm.createNotificationChannel(a);
        }
    }

    private Notification buildProgress(String title, String text, int percent, int slot) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CH_PROGRESS)
                : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_down)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        if (slot >= 0) {
            Intent i = new Intent(this, DownloadService.class)
                    .setAction(ACTION_CANCEL_ONE).putExtra(EXTRA_SLOT, slot);
            b.addAction(0, getString(R.string.c_dls_cancel), PendingIntent.getService(this, 2000 + slot, i,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        }
        if (percent >= 0) b.setProgress(100, percent, false);
        else b.setProgress(0, 0, true);
        return b.build();
    }

    private PendingIntent cancelAllPending() {
        Intent i = new Intent(this, DownloadService.class).setAction(ACTION_CANCEL);
        int fl = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        return PendingIntent.getService(this, 0, i, fl);
    }

    /** Per-job progress line + the shared summary, all under one lock. */
    private void updateNotif(ActiveJob j, String text, int percent) {
        synchronized (GATE) {
            j.lastText = text;
            j.lastPct = percent;
            NotificationManager nm =
                    (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.notify(NOTIF_JOB + j.slot,
                    buildProgress("Boooo • " + (j.plat == null ? "" : j.plat), text, percent, j.slot));
            refreshSummaryLocked(nm);
        }
    }

    private void nmClearJob(int slot) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.cancel(NOTIF_JOB + slot);
        refreshSummaryLocked(nm);
    }

    private void refreshSummary() {
        synchronized (GATE) {
            NotificationManager nm =
                    (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            refreshSummaryLocked(nm);
        }
    }

    /** Summary = active count + queue count + the most recent progress line. */
    private void refreshSummaryLocked(NotificationManager nm) {
        if (!fgUp) return;
        int q;
        synchronized (GATE) { q = QUEUE.size(); }
        int a = ACTIVE.size();
        String line;
        ActiveJob newest = null;
        for (ActiveJob j : ACTIVE.values()) newest = j;
        if (newest != null) {
            line = getString(R.string.c_dls_sum_active, String.valueOf(a))
                    + (q > 0 ? getString(R.string.c_dls_sum_wait, String.valueOf(q)) : "")
                    + getString(R.string.c_dls_sum_latest, newest.lastText);
        } else {
            line = q > 0 ? getString(R.string.c_dls_sum_only_wait, String.valueOf(q))
                    : getString(R.string.c_dls_preparing);
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CH_PROGRESS)
                : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_down)
                .setContentTitle("Boooo")
                .setContentText(line)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(0, getString(R.string.c_dls_cancel_all), cancelAllPending())
                .addAction(0, getString(paused ? R.string.c_dls_resume : R.string.c_dls_pause),
                        pausePending());
        if (newest != null && newest.lastPct >= 0) b.setProgress(100, newest.lastPct, false);
        else b.setProgress(0, 0, true);
        nm.notify(NOTIF_FG, b.build());
    }

    /** v6.0: the summary's pause/resume toggle targets the service itself. */
    private PendingIntent pausePending() {
        Intent i = new Intent(this, DownloadService.class).setAction(ACTION_PAUSE);
        return PendingIntent.getService(this, 3000, i,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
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
            b.addAction(0, getString(R.string.c_dls_retry), PendingIntent.getService(this,
                    (int) (System.currentTimeMillis() % 50000), retry,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        }
        nm.notify((int) (System.currentTimeMillis() % 100000), b.build());
    }

    /** Thrown when the signed CDN URL died mid-job (403/410) — re-resolve needed. */
    private static class LinkExpiredException extends Exception {
        LinkExpiredException(String m) { super(m); }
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
    // v6.5 #5 pending broadcast fields — attached to the next STATE broadcast
    private static volatile String pendingPh = null;
    private static volatile String pendingDup = null;

    /**
     * Perceptual duplicate guard: dHash the first frame (or the image), walk
     * the history fingerprints, and act per "vis_dedup": 1 = save + warn,
     * 2 = discard the new twin silently, 0/other = pass through unchecked.
     * A failed fingerprint never blocks a legitimate download.
     */
    private Uri handleVisualDup(ActiveJob j, Extractors.VideoInfo info,
                                Uri saved, String baseName) {
        try {
            int mode = getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)
                    .getInt("vis_dedup", 1);
            if (mode == 0 || saved == null) return saved;
            String kind = info == null || info.kind == null ? "video" : info.kind;
            String ph = kind.startsWith("image") || kind.startsWith("photo")
                    ? MediaHash.imageUri(this, saved)
                    : MediaHash.videoUri(this, saved);
            if (ph == null) return saved;
            android.content.SharedPreferences sp =
                    getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE);
            org.json.JSONArray hist = new org.json.JSONArray(sp.getString("history", "[]"));
            String twin = null;
            for (int i = 0; i < hist.length(); i++) {
                org.json.JSONObject e = hist.optJSONObject(i);
                String other = e == null ? "" : e.optString("ph", "");
                if (other.length() == 0) continue;
                if (MediaHash.isDupe(ph, other)) { twin = e.optString("msg", ""); break; }
            }
            pendingPh = ph;
            if (twin == null) return saved;
            if (mode == 2) {
                pendingPh = null; // no done broadcast follows — never leak the
                                  // skipped file's hash onto the next job
                deleteSaved(saved);
                String msg = getString(R.string.c_dls_dedup_skip, baseName);
                alert((NotificationManager) getSystemService(NOTIFICATION_SERVICE), msg, null);
                broadcastStatic("fail", msg, null, j.srcUrl, j.plat);
                return null;
            }
            pendingDup = twin;
            return saved; // warn mode: the done toast carries the twin's name
        } catch (Throwable t) {
            return saved;
        }
    }

    /** Best-effort removal of a just-saved twin (MediaStore or SAF). */
    private void deleteSaved(Uri u) {
        try {
            if ("content".equals(u.getScheme())) {
                try { getContentResolver().delete(u, null, null); return; }
                catch (Exception ignored) {}
                try { android.provider.DocumentsContract.deleteDocument(
                        getContentResolver(), u); } catch (Exception ignored) {}
            } else if ("file".equals(u.getScheme())) {
                new java.io.File(u.getPath()).delete();
            }
        } catch (Exception ignored) {}
    }

    private void runJob(ActiveJob j) {
        Extractors.applyPrefs(this); // pace / watermark / filename settings live here
        j.plat = LinkDetector.detect(j.url).name();
        j.srcUrl = j.url; // v7.1.4: the page URL is the referer for manifest/segment fetches
        // v3.5 + v7.1.4: keep the CPU awake for the WHOLE job — engine and
        // legacy alike. The acquire used to sit below the engine gate, so
        // screen-off Doze could throttle engine (parallel-chunk) downloads.
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                j.wl = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK,
                        "Boooo:dl" + j.slot);
                j.wl.setReferenceCounted(false);
                j.wl.acquire(30 * 60 * 1000L);
            }
        } catch (Exception ignored) {}
        // ================= v7.0 HyperDownload gate (§3B) =================
        if (j.direct == null || j.direct.length() == 0) {
            try {
                Router.Plan pl = Router.plan(this, j.url);
                if (!Router.M_LEGACY.equals(pl.mode)) {
                    j.taskId = TaskDB.insert(this, pl.url,
                            j.srcUrl != null ? j.srcUrl : j.url, j.plat, pl.mode,
                            "…", null, pl.meta != null ? Math.max(0, pl.meta.length) : 0,
                            null, 0);
                    int attempts = 0;
                    while (true) {
                        j.engResult = null;
                        j.engMsg = null;
                        j.engT0 = System.currentTimeMillis();
                        runEngine2(j, pl);
                        if ("done".equals(j.engResult)) { finishJob(j); return; }
                        if ("cancelled".equals(j.engResult)) {
                            TaskDB.state(this, j.taskId, TaskDB.S_CANCELLED, null);
                            finishJob(j);
                            return;
                        }
                        if ("expired".equals(j.engResult)) { finishJob(j); return; }
                        attempts++;
                        TaskDB.retries(this, j.taskId, attempts);
                        if (attempts >= RetryPolicy.MAX_ATTEMPTS) {
                            TaskDB.state(this, j.taskId, TaskDB.S_FAILED,
                                    j.engMsg == null ? "exhausted" : j.engMsg);
                            finishJob(j);
                            return;
                        }
                        Thread.sleep(Math.max(300, Math.min(8000,
                                RetryPolicy.nextDelayMs(attempts, null))));
                        pl = Router.plan(this, j.url);
                        if (Router.M_LEGACY.equals(pl.mode)) {
                            finishJob(j);
                            return;
                        }
                    }
                }
            } catch (Exception e) {
                if (j.taskId > 0) TaskDB.state(this, j.taskId, TaskDB.S_FAILED,
                        String.valueOf(e));
                if (j.taskId > 0) broadcast2(j, "fail", String.valueOf(e), 0, 0);
                else android.widget.Toast.makeText(this, String.valueOf(e),
                        android.widget.Toast.LENGTH_LONG).show();
                finishJob(j);
                return;
            }
        }
        j.srcUrl = j.url;
        try {
            enforceNetworkPref();
            enforceSpaceGuard();
            LinkDetector.Platform p = LinkDetector.detect(j.url);
            String key = Extractors.chainKey(p);
            broadcast(j, "start", getString(R.string.c_dls_resolving), null);
            updateNotif(j, getString(R.string.c_dls_resolving), -1);
            Exception lastErr = null;
            for (int cycle = 1; cycle <= 3 && !j.cancelled; cycle++) {
                Extractors.VideoInfo info;
                if (p == LinkDetector.Platform.DIRECT) {
                    // v3.5: the pasted link IS the media (mp3/m4a/wav/ogg)
                    info = new Extractors.VideoInfo(j.url, "", null);
                    info.kind = "audio";
                } else if (j.audio) {
                    // v6.2 audio quality: cobalt re-encodes the sound track to
                    // MP3 at the chosen bitrate (128/192/320) — the platform's
                    // own audio ride stays as the fallback
                    info = null;
                    if (p != LinkDetector.Platform.DIRECT) {
                        try {
                            int ab = getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)
                                    .getInt("audio_bitrate", 1);
                            int kbps = ab == 0 ? 128 : ab == 2 ? 320 : 192;
                            String au = Extractors.cobaltAudio(j.url, kbps);
                            Extractors.VideoInfo ca = new Extractors.VideoInfo(au, "", null);
                            ca.kind = "audio";
                            info = ca;
                        } catch (Exception ce) {
                            broadcast(j, "start", getString(R.string.c_dls_audio_fallback), null);
                        }
                    }
                    if (info == null) {
                        // v3.3 audio path: resolve the post, then ride its sound track
                        info = resolveWithRetry(j, p, j.url, cycle == 1);
                        if (info.audioUrl == null || info.audioUrl.trim().length() == 0) {
                            if ("audio".equals(info.kind)) {
                                // music-only post: the main URL IS the audio track
                            } else {
                                throw new Exception(getString(R.string.c_dls_no_audio_track));
                            }
                        } else {
                            Extractors.VideoInfo ai = new Extractors.VideoInfo(info.audioUrl,
                                    info.audioTitle == null || info.audioTitle.length() == 0
                                            ? info.title : info.audioTitle, info.referer);
                            ai.kind = "audio";
                            info = ai;
                        }
                    }
                } else if (cycle == 1 && j.direct != null && j.direct.length() > 0) {
                    // quality picked in the panel — download that exact rendition
                    info = new Extractors.VideoInfo(j.direct, "", j.ref);
                } else {
                    if (cycle > 1) {
                        broadcast(j, "start", getString(R.string.c_dls_try_other), null);
                        updateNotif(j, getString(R.string.c_dls_try_other), -1);
                    }
                    info = resolveWithRetry(j, p, j.url, cycle == 1);
                }
                String baseName = makeFileName(info, j.url);
                try {
                    // v3.5: show the real size up front — HEAD the CDN for Content-Length
                    long psize = probeSize(info.url, info.referer);
                    updateNotif(j, getString(R.string.c_dls_dl_file,
                            psize > 0 ? " (" + fmtMB(psize) + ")" : "", baseName), 0);
                    if (psize > 0) broadcast(j, "start", getString(R.string.c_dls_dl_size, fmtMB(psize)), null);
                    // v3.6: on the final cycle an H.265 file is accepted with a
                    // warning instead of failing the whole job
                    Uri saved = downloadToGallery(j, info, baseName, cycle == 3);
                    Extractors.clearBans(key);
                    if (j.cancelled) return;
                    // v6.5 #5: visual duplicate guard — fingerprint the saved
                    // file against the library before reporting success
                    saved = handleVisualDup(j, info, saved, baseName);
                    if (saved == null) return; // auto-skip discarded the twin
                    // session totals for the stats bento
                    android.content.SharedPreferences stats = getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE);
                    stats.edit().putLong("total_dl", stats.getLong("total_dl", 0) + j.savedCount)
                            .putLong("total_bytes", stats.getLong("total_bytes", 0) + j.savedBytes).apply();
                    // v7.1.3: legacy jobs never got a TaskDB row, so the
                    // Download Center "forgot" every platform download the
                    // moment the service died — record it like engine jobs do
                    if (j.taskId <= 0) {
                        try {
                            long tid = TaskDB.insert(this, j.url,
                                    j.srcUrl != null ? j.srcUrl : j.url, j.plat,
                                    "platform-rules", j.lastFname, null,
                                    j.savedBytes, saved.toString(), 0);
                            TaskDB.progress(this, tid, j.savedBytes, j.savedBytes);
                            TaskDB.state(this, tid, TaskDB.S_DONE, null);
                        } catch (Exception ignored) {}
                    }
                    doneNotif(j, saved);
                    if (j.hevcWarn) {
                        // v3.8: the wording knows where the file actually lives
                        boolean saf = getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)
                                .getString("saf_tree", "").length() > 0;
                        broadcast(j, "done", saf
                                ? getString(R.string.c_dls_hevc_saf)
                                : getString(R.string.c_dls_hevc_gallery),
                                saved == null ? null : saved.toString());
                    } else {
                        broadcast(j, "done", doneText(j), saved == null ? null : saved.toString());
                    }
                    return;
                } catch (InvalidMediaException ime) {
                    lastErr = ime;
                    Extractors.banBackend(key, info.backend);
                    broadcast(j, "start", getString(R.string.c_dls_incompatible), null);
                    updateNotif(j, getString(R.string.c_dls_incompatible_short), -1);
                } catch (LinkExpiredException le) {
                    // signed URL died — resolve again, same backend is still fine
                    lastErr = le;
                    broadcast(j, "start", getString(R.string.c_dls_expired_reb), null);
                    updateNotif(j, getString(R.string.c_dls_expired_short), -1);
                }
            }
            throw lastErr == null ? new Exception(getString(R.string.c_dls_failed)) : lastErr;
        } catch (Exception e) {
            if (j.cancelled) return;
            String msg = friendly(e.getMessage(), LinkDetector.detect(j.url));
            // v7.1.3: failed legacy jobs keep a Download Center row too
            if (j.taskId <= 0) {
                try {
                    long tid = TaskDB.insert(this, j.url,
                            j.srcUrl != null ? j.srcUrl : j.url, j.plat,
                            "platform-rules", null, null, 0, null, 0);
                    TaskDB.state(this, tid, TaskDB.S_FAILED, msg);
                } catch (Exception ignored) {}
            }
            alert((NotificationManager) getSystemService(NOTIFICATION_SERVICE), msg, j.url);
            broadcast(j, "fail", msg, null);
        } finally {
            if (j.wl != null) {
                try { j.wl.release(); } catch (Exception ignored) {}
                j.wl = null;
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
            return getString(R.string.c_dls_f_short, name);
        }
        if (m.contains("403")) {
            return getString(R.string.c_dls_f_403, name);
        }
        if (m.contains("410")) {
            return getString(R.string.c_dls_f_410, name);
        }
        if (m.contains("429")) {
            return getString(R.string.c_dls_f_429, name);
        }
        if (m.contains("rate-limit")) {
            return getString(R.string.c_dls_f_rate);
        }
        if (m.contains("تسجيل دخول")) {
            return getString(R.string.c_dls_f_login);
        }
        if (m.contains("فشل الاستخراج")) {
            return getString(R.string.c_dls_f_extract);
        }
        return m.length() > 140 ? m.substring(0, 140) : m;
    }

    private Extractors.VideoInfo resolveWithRetry(ActiveJob j, LinkDetector.Platform p,
            String url, boolean firstCycle) throws Exception {
        try {
            return Extractors.resolveFresh(p, url, this);
        } catch (Exception e1) {
            if (!firstCycle) throw e1;
            broadcast(j, "start", getString(R.string.c_dls_retry1_b), null);
            updateNotif(j, getString(R.string.c_dls_retry1_s), -1);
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
        // v7.1.4: MPEG-TS — 0x47 sync byte at 0 and at packet 188
        if ((head[0] & 0xFF) == 0x47 && head.length > 188
                && (head[188] & 0xFF) == 0x47) return "ts";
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
            case "ts": return ".ts";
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
            case "ts": return "video/mp2t";
            default: return "video/mp4";
        }
    }

    /** Human label for the success notice. */
    private String kindLabel(String kind, int count) {
        switch (kind) {
            case "jpg": case "png": case "webp": case "gif":
                return count > 1 ? getString(R.string.c_dls_photos_n, String.valueOf(count))
                        : getString(R.string.c_dls_photo);
            case "m4a": case "mp3":
                return getString(R.string.c_dls_audio_label);
            default:
                return getString(R.string.c_dls_video_label);
        }
    }

    private String doneText(ActiveJob j) {
        // v7.1.3: the notice names WHERE the file lives — no more hunting
        // between the Studio, ملفاتي and the gallery after a download.
        // v7.1.4: it names the REAL destination of the last publish — a
        // SAF fallback (permission revoked, disk error) can no longer
        // claim the user's chosen folder.
        boolean saf = j.lastSaf;
        return getString(R.string.c_dls_done, j.kindLabel, fmtMB(j.savedBytes))
                + (j.savedCount > 1 ? getString(R.string.c_dls_done_multi, String.valueOf(j.savedCount)) : "")
                + getString(saf ? R.string.c_dls_done_where_saf : R.string.c_dls_done_where);
    }

    // ============================ download & publish ============================

    /**
     * Downloads every media of the post (photo posts carry several), each into
     * a temp file, classifies the real content, validates it, then publishes it
     * under the correct name/MIME. Nothing invalid reaches the gallery.
     */
    // ================= v7.0: HyperDownload engine2 (§6/§7/§12) =================

    private ChunkedTransfer.Control chunkCtlFor(long id) {
        ChunkedTransfer.Control c = new ChunkedTransfer.Control();
        c.pause.set(paused);
        chunkCtl.put(id, c);
        return c;
    }

    private SegFetch.Control segCtlFor(long id) {
        SegFetch.Control c = new SegFetch.Control();
        c.pause.set(paused);
        segCtlMap.put(id, c);
        return c;
    }

    private String engineName(Router.Plan plan) {
        String n = "";
        if (plan.meta != null && plan.meta.finalUrl != null) n = UrlIntel.suggestName(plan.meta.finalUrl);
        if (n.length() == 0 && plan.url != null) n = UrlIntel.suggestName(plan.url);
        String ext;
        if (Router.M_HLS.equals(plan.mode)) ext = ".ts";
        else if (Router.M_DASH.equals(plan.mode)) ext = ".mp4";
        else ext = "";
        if (ext.length() > 0) {
            int dot = n.lastIndexOf('.');
            n = (dot > 0 ? n.substring(0, dot) : n) + ext;
        }
        if (n.length() == 0 || n.length() > 100) {
            n = "aurora_" + String.format(java.util.Locale.US, "%d", System.currentTimeMillis() % 100000)
                    + (ext.length() > 0 ? ext : ".mp4");
        }
        return n;
    }

    private String engineMime(Router.Plan plan, String name) {
        if (plan.meta != null && plan.meta.mime != null
                && plan.meta.mime.startsWith("video") || plan.meta != null
                && plan.meta.mime != null && plan.meta.mime.startsWith("audio")
                || plan.meta != null && plan.meta.mime != null
                && plan.meta.mime.startsWith("image")) {
            return plan.meta.mime;
        }
        String n = name.toLowerCase();
        if (n.endsWith(".ts")) return "video/mp2t";
        if (n.endsWith(".m4a")) return "audio/mp4";
        if (n.endsWith(".mp3")) return "audio/mpeg";
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".png")) return "image/png";
        return "video/mp4";
    }

    /** Bridge ChunkedTransfer events into TaskDB/broadcasts — real values only (§12). */
    private ChunkedTransfer.Listener chunkListener(ActiveJob j, String fname, String mode) {
        return new ChunkedTransfer.Listener() {
            long lastDb = 0;
            final long[] sum = {0};

            @Override public void onState(String s) {
                if ("paused".equals(s)) TaskDB.state(DownloadService.this, j.taskId,
                        TaskDB.S_PAUSED, null);
                else if ("downloading".equals(s) || "merging".equals(s))
                    TaskDB.state(DownloadService.this, j.taskId, TaskDB.S_DOWNLOADING, null);
                else if ("cancelled".equals(s)) j.engResult = "cancelled";
            }

            @Override public void onProgress(long done, long total, long bps, int conns) {
                if (j.cancelled) chunkCtl.get(j.taskId).cancel.set(true);
                if (ctlPaused(j.taskId)) chunkCtl.get(j.taskId).pause.set(true);
                sum[0] = done;
                j.lastText = fname + " " + TaskDB.human(done)
                        + (total > 0 ? "/" + TaskDB.human(total) : "");
                if (total > 0) j.lastPct = (int) (done * 100 / total);
                long now = System.currentTimeMillis();
                if (now - lastDb > 800) {
                    lastDb = now;
                    TaskDB.progress(DownloadService.this, j.taskId, done, total);
                    long eta = bps > 0 && total > done ? (total - done) / bps : 0;
                    broadcast2(j, "progress", j.lastText, bps, eta);
                    updateNotif(j, j.lastText, j.lastPct);
                }
            }

            @Override public void onDone(File f) {
                enginePublish(j, f, fname, mode);
            }

            @Override public void onFail(int cls, String message) {
                engineFail(j, cls, message, mode);
            }
        };
    }

    private SegFetch.Listener segListener(ActiveJob j, String fname, String mode) {
        return new SegFetch.Listener() {
            long sum = 0;
            long lastDb = 0;

            @Override public void onSegment(int idx, int total, long bytes) {
                if (j.cancelled) segCtlMap.get(j.taskId).cancel.set(true);
                sum += bytes;
                j.lastText = fname + " — " + idx + "/" + total;
                long now = System.currentTimeMillis();
                if (now - lastDb > 800) {
                    lastDb = now;
                    TaskDB.progress(DownloadService.this, j.taskId, sum, 0);
                    broadcast2(j, "progress", j.lastText, 0, 0);
                    updateNotif(j, j.lastText, total > 0 ? idx * 100 / total : -1);
                }
            }

            @Override public void onState(String s) {
                if ("cancelled".equals(s)) j.engResult = "cancelled";
                else if ("merging".equals(s)) TaskDB.state(DownloadService.this,
                        j.taskId, TaskDB.S_DOWNLOADING, null);
            }

            @Override public void onDone(File f) {
                enginePublish(j, f, fname, mode);
            }

            @Override public void onFail(int cls, String message) {
                engineFail(j, cls, message, mode);
            }
        };
    }

    /** v7.1.4: superseded by audioStageListener + finishDash (the merge owns
     *  the audio publish now). */

    private boolean ctlPaused(long taskId) {
        ChunkedTransfer.Control c = chunkCtl.get(taskId);
        return c != null && c.pause.get();
    }

    /** v7.1.4: DASH side-audio staging — the merger (or the sidecar fallback)
     *  decides the publish; nothing lands here. */
    private SegFetch.Listener audioStageListener(ActiveJob j) {
        return new SegFetch.Listener() {
            @Override public void onSegment(int idx, int total, long bytes) {}

            @Override public void onState(String s) {
                if ("cancelled".equals(s)) j.engResult = "cancelled";
            }

            @Override public void onDone(File f) { j.stagedAudio = f; }

            @Override public void onFail(int cls, String message) {
                // the audio side is optional — the video still publishes,
                // nothing is silently dropped because nothing was saved
            }
        };
    }

    /** v7.1.4: publish the DASH result — merged video+audio first, the
     *  previous sidecar behavior only when the muxer cannot run. */
    private void finishDash(ActiveJob j, String fname, String mode) {
        File vf = j.stagedVideo;
        j.stagedVideo = null;
        File af = j.stagedAudio;
        j.stagedAudio = null;
        if (j.cancelled || "cancelled".equals(j.engResult)) {
            if (vf != null) vf.delete();
            if (af != null) af.delete();
            return; // runJob marks the task cancelled
        }
        if (vf == null || !vf.exists() || vf.length() == 0) return; // failed — handled
        j.deferPublish = false; // publish decisions are explicit from here on
        if (af != null && af.exists() && af.length() > 4096) {
            try {
                File merged = muxAv(vf, af);
                if (merged != null && merged.length() > 4096
                        && classifyBytes(readHead(merged)).equals("mp4")) {
                    File mf = merged;
                    enginePublish(j, mf, ensureExt(fname, ".mp4"), mode);
                    vf.delete();
                    af.delete();
                    if (!"done".equals(j.engResult)) mf.delete(); // failed publish — no temp litter
                    return; // success: enginePublish already consumed the merged temp
                }
                if (merged != null) merged.delete();
            } catch (Exception me) { /* fall through to the honest sidecar */ }
        }
        // fallback — the §6 honesty contract: the video publishes and the
        // audio is saved alongside instead of being silently dropped
        enginePublish(j, vf, fname, mode);
        if (af != null && af.exists() && af.length() > 4096) {
            try {
                Uri u = publishEngineFile(af, ensureExt(fname, ".m4a"), "audio/mp4");
                if (u != null) {
                    pingLibrary();
                    // v7.1.4: the sidecar audio gets its own done row — the
                    // Download Center remembers it after the service dies too
                    try {
                        long tid = TaskDB.insert(this, j.url,
                                j.srcUrl != null ? j.srcUrl : j.url, j.plat,
                                mode, ensureExt(fname, ".m4a"), "audio/mp4",
                                af.length(), u.toString(), 0);
                        TaskDB.progress(this, tid, af.length(), af.length());
                        TaskDB.state(this, tid, TaskDB.S_DONE, null);
                    } catch (Exception ignored) {}
                    android.widget.Toast.makeText(this,
                            getString(R.string.b_dc_audio_saved),
                            android.widget.Toast.LENGTH_SHORT).show();
                }
            } catch (Exception ignored) {}
        }
        vf.delete();
        if (af != null) af.delete();
    }

    /** v7.1.4: real A/V merge — both tracks copied untouched into one
     *  progressive MP4 via MediaMuxer. */
    private File muxAv(File videoF, File audioF) throws Exception {
        android.media.MediaExtractor vp = new android.media.MediaExtractor();
        android.media.MediaExtractor ap = new android.media.MediaExtractor();
        try {
            vp.setDataSource(videoF.getAbsolutePath());
            ap.setDataSource(audioF.getAbsolutePath());
            android.media.MediaFormat vf = trackFormat(vp, "video/");
            android.media.MediaFormat af = trackFormat(ap, "audio/");
            if (vf == null || af == null) {
                throw new Exception(getString(R.string.c_dls_mux_fail));
            }
            File out = new File(videoF.getAbsolutePath() + ".mux");
            android.media.MediaMuxer mux = new android.media.MediaMuxer(
                    out.getAbsolutePath(),
                    android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            try {
                int vIdx = mux.addTrack(vf);
                int aIdx = mux.addTrack(af);
                mux.start();
                boolean any = copyTrack(videoF.getAbsolutePath(), "video/", vIdx, mux);
                copyTrack(audioF.getAbsolutePath(), "audio/", aIdx, mux);
                if (!any) throw new Exception(getString(R.string.c_dls_mux_fail));
                return out;
            } finally {
                try { mux.stop(); } catch (Exception ignored) {}
                try { mux.release(); } catch (Exception ignored) {}
            }
        } finally {
            try { vp.release(); } catch (Exception ignored) {}
            try { ap.release(); } catch (Exception ignored) {}
        }
    }

    private android.media.MediaFormat trackFormat(android.media.MediaExtractor ex,
            String prefix) {
        for (int i = 0; i < ex.getTrackCount(); i++) {
            android.media.MediaFormat fmt = ex.getTrackFormat(i);
            String mime = fmt.getString(android.media.MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith(prefix)) return fmt;
        }
        return null;
    }

    private String ensureExt(String n, String ext) {
        String low = n == null ? "" : n.toLowerCase();
        if (low.endsWith(ext)) return n;
        int dot = n.lastIndexOf('.');
        return (dot > 0 ? n.substring(0, dot) : n) + ext;
    }

    /** v7.1.4: renew the 30-minute wake lock from progress callbacks — long
     *  downloads never fall into Doze mid-transfer. */
    private void refreshWake(ActiveJob j) {
        try {
            if (j.wl != null && !j.wl.isHeld()) j.wl.acquire(30 * 60 * 1000L);
        } catch (Exception ignored) {}
    }

    private void enginePublish(ActiveJob j, File f, String fname, String mode) {
        if (j.deferPublish) {
            // v7.1.4: staging for the DASH merger — the publish decision is
            // finishDash's (merged file first, honest sidecar as fallback)
            j.stagedVideo = f;
            j.engResult = "staged";
            return;
        }
        File use = f;
        String name = fname;
        try {
            // v7.1.3: HLS merges land as a raw MPEG-TS (.ts) — gallery apps and
            // WhatsApp choke on it. Repack into one clean progressive MP4 with
            // the untouched streams (same remux the legacy path trusts); the
            // .ts stays as the fallback only when the repack fails.
            if (name.toLowerCase().endsWith(".ts")) {
                try {
                    File fixed = remuxToProgressive(f);
                    if (fixed != null && fixed.length() > 4096
                            && classifyBytes(readHead(fixed)).equals("mp4")) {
                        use = fixed;
                        name = name.substring(0, name.length() - 3) + ".mp4";
                    } else if (fixed != null) fixed.delete();
                } catch (Exception rx) { /* keep the .ts — it may still play */ }
            }
            String mime = engineMimeFromName(name);
            // v7.1.4: the engine path used to publish whatever the transfer
            // produced — an HTML error page or an unknown blob could be
            // announced as «تم التحميل». Validate the real bytes first (the
            // legacy path has done this since v3.5); MPEG-TS stays exempt
            // (the honest .ts fallback when the repack fails).
            if (!name.toLowerCase().endsWith(".ts")) {
                String kind = classifyBytes(readHead(use));
                if (kind.equals("html") || kind.equals("unknown")) {
                    throw new Exception(getString(kind.equals("html")
                            ? R.string.c_dls_html : R.string.c_dls_bad_mp4));
                }
            }
            Uri uri = publishEngineFile(use, name, mime);
            j.lastPublished = uri;
            j.lastSaf = lastPublishSaf;
            j.lastFname = name;
            j.savedCount++;
            j.savedBytes = use.length();
            j.lastText = name;
            TaskDB.progress(this, j.taskId, use.length(), use.length());
            TaskDB.state(this, j.taskId, TaskDB.S_DONE, null);
            TaskDB.setDest(this, j.taskId, uri.toString());
            CapRegistry.record(j.plat, mode, true, System.currentTimeMillis() - j.engT0);
            saveCaps();
            pingLibrary();
            // v7.1.3: engine saves used to stay silent outside the Download
            // Center — the same «تم التحميل ✓» notification the legacy path
            // posts, with the working Open/Share buttons
            doneNotif(j, uri);
            broadcast2(j, "done", getString(R.string.b_dc_done_msg), 0, 0);
            j.engResult = "done";
            f.delete();
            if (use != f) use.delete();
        } catch (Exception e) {
            j.engResult = "failed";
            j.engMsg = String.valueOf(e);
            TaskDB.state(this, j.taskId, TaskDB.S_FAILED, j.engMsg);
            broadcast2(j, "fail", j.engMsg, 0, 0);
            alert((NotificationManager) getSystemService(NOTIFICATION_SERVICE),
                    j.engMsg, j.url);
        }
    }

    private void engineFail(ActiveJob j, int cls, String message, String mode) {
        CapRegistry.record(j.plat, mode, false, System.currentTimeMillis() - j.engT0);
        saveCaps();
        if (cls == RetryPolicy.EXPIRED) {
            j.engResult = "expired";
            j.engMsg = getString(R.string.b_dc_expired_msg);
        } else {
            j.engResult = "failed";
            j.engMsg = message;
        }
        TaskDB.state(this, j.taskId, TaskDB.S_FAILED, j.engMsg);
        broadcast2(j, "fail", j.engMsg, 0, 0);
        // v7.1.3: a failed engine job must be visible outside the Download
        // Center too — the same alert card the legacy path posts
        alert((NotificationManager) getSystemService(NOTIFICATION_SERVICE),
                j.engMsg, j.url);
    }

    private String engineMimeFromName(String name) {
        String n = name == null ? "" : name.toLowerCase();
        if (n.endsWith(".ts")) return "video/mp2t";
        if (n.endsWith(".m4a")) return "audio/mp4";
        if (n.endsWith(".mp3")) return "audio/mpeg";
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".gif")) return "image/gif";
        if (n.endsWith(".webm")) return "video/webm";
        return "video/mp4";
    }

    /** v7.0: publish a finished engine temp file into the gallery like legacy saves.
     *  v7.1.3: the user-chosen SAF save folder now wins here too — engine saves
     *  used to ignore it, so files landed in a place the user never picked. */
    private Uri publishEngineFile(File f, String name, String mime) throws Exception {
        String n = name.toLowerCase();
        boolean image = n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png")
                || n.endsWith(".webp") || n.endsWith(".gif");
        boolean audio = n.endsWith(".m4a") || n.endsWith(".mp3") || n.endsWith(".ogg")
                || n.endsWith(".opus") || n.endsWith(".wav");
        String sub = image ? Environment.DIRECTORY_PICTURES
                : audio ? Environment.DIRECTORY_MUSIC
                : Environment.DIRECTORY_MOVIES;
        String tree = getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)
                .getString("saf_tree", "");
        if (tree.length() > 0) {
            try {
                lastPublishSaf = true;
                return publishSaf(f, name, mime, tree);
            } catch (Exception e) { /* fall back to the gallery */ }
        }
        lastPublishSaf = false;
        if (Build.VERSION.SDK_INT >= 29) {
            android.content.ContentValues cv = new android.content.ContentValues();
            cv.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name);
            cv.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime);
            cv.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, sub + "/VideoSaver");
            cv.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1);
            android.net.Uri collection = image
                    ? android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    : audio ? android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                    : android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
            android.net.Uri uri = getContentResolver().insert(collection, cv);
            if (uri == null) throw new Exception("mediastore insert failed");
            try (java.io.OutputStream os = getContentResolver().openOutputStream(uri);
                 java.io.FileInputStream fi = new java.io.FileInputStream(f)) {
                byte[] b = new byte[128 * 1024];
                int r;
                while ((r = fi.read(b)) >= 0) os.write(b, 0, r);
            }
            android.content.ContentValues done = new android.content.ContentValues();
            done.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0);
            getContentResolver().update(uri, done, null, null);
            return uri;
        }
        File pub = new File(Environment.getExternalStoragePublicDirectory(sub), "VideoSaver");
        if (!pub.exists()) pub.mkdirs();
        File out = new File(pub, name);
        try (java.io.FileInputStream fi = new java.io.FileInputStream(f);
             java.io.FileOutputStream fo = new java.io.FileOutputStream(out)) {
            byte[] b = new byte[128 * 1024];
            int r;
            while ((r = fi.read(b)) >= 0) fo.write(b, 0, r);
        }
        android.media.MediaScannerConnection.scanFile(this,
                new String[]{out.getAbsolutePath()}, new String[]{mime}, null);
        return android.net.Uri.fromFile(out);
    }

    /** v7.0: full engine2 run for one plan (HLS/DASH/DIRECT with smart retry). */
    private void runEngine2(ActiveJob j, Router.Plan plan) throws Exception {
        enforceNetworkPref();
        enforceSpaceGuard();
        String fname = engineName(plan);
        String mode = plan.mode;
        TaskDB.setMethod(this, j.taskId, mode);
        TaskDB.setFilename(this, j.taskId, fname);
        File dest = new File(Router.workDir(this), fname);
        File metaF = new File(Router.workDir(this), fname + ".meta");
        broadcast2(j, "start", getString(R.string.c_dls_resolving), 0, 0);

        if (Router.M_HLS.equals(mode)) {
            Router.Plan hp = Router.resolveHls(plan.url);
            // v7.1.4: byte ranges + the page referer now reach the segment CDN
            SegFetch.fetch(hp.hls.segments, hp.hls.byteRanges, hp.hls.initUri, dest,
                    new File(Router.workDir(this), fname + "_seg"), 15000,
                    j.srcUrl, segCtlFor(j.taskId), segListener(j, fname, mode));
        } else if (Router.M_DASH.equals(mode)) {
            Router.Plan dp = Router.resolveDash(plan.url);
            if (dp.dash.bestVideo == null) throw new Exception("no video representation");
            MPD.Rep v = dp.dash.bestVideo;
            MPD.Rep a = dp.dash.bestAudio;
            // v7.1.4: real DASH merge — stage the video, fetch the separate
            // audio, mux ONE complete MP4 (§6 honesty keeps the sidecar as
            // the fallback when the muxer fails)
            j.deferPublish = a != null;
            if (v.segments.isEmpty() && v.baseUrl != null) {
                ChunkedTransfer.download(v.baseUrl, dest, metaF, null, 6, 15000,
                        chunkCtlFor(j.taskId), chunkListener(j, fname, mode));
            } else {
                SegFetch.fetch(v.segments, null, v.init, dest,
                        new File(Router.workDir(this), fname + "_seg"), 15000,
                        j.srcUrl, segCtlFor(j.taskId), segListener(j, fname, mode));
            }
            if (!j.deferPublish) return;          // muxed DASH: already published
            if (j.stagedVideo == null) return;    // failed/cancelled — handled
            j.engResult = null;
            if (a != null && (a.segments.size() > 0 || a.init != null
                    || a.baseUrl != null)) {
                File af = new File(Router.workDir(this), fname + "_audio.m4a");
                List<String> aSegs = (a.segments.isEmpty() && a.baseUrl != null)
                        ? java.util.Collections.singletonList(a.baseUrl) : a.segments;
                SegFetch.fetch(aSegs, null, a.init, af,
                        new File(Router.workDir(this), fname + "_aseg"), 15000,
                        j.srcUrl, segCtlFor(j.taskId), audioStageListener(j));
            }
            finishDash(j, fname, mode);
        } else {
            ChunkedTransfer.download(plan.url, dest, metaF, null, 6, 15000,
                    chunkCtlFor(j.taskId), chunkListener(j, fname, mode));
        }
    }

    private void saveCaps() {
        try {
            java.io.File f = new java.io.File(getFilesDir(), "aurora_caps.json");
            java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
            fo.write(CapRegistry.toJson().getBytes("UTF-8"));
            fo.close();
        } catch (Exception ignored) {}
    }

    private Uri downloadToGallery(ActiveJob j, Extractors.VideoInfo info,
            String baseName, boolean acceptHevc) throws Exception {
        List<String> urls = new ArrayList<>();
        urls.add(info.url);
        if ("image".equals(info.kind) && info.extraUrls != null) urls.addAll(info.extraUrls);
        boolean multi = urls.size() > 1;
        Uri first = null;
        j.savedCount = 0;
        j.savedBytes = 0;
        j.hevcWarn = false;
        j.transcoded = null;
        for (int i = 0; i < urls.size() && !j.cancelled; i++) {
            String suffix = multi ? String.format(Locale.US, "_%02d", i + 1) : "";
            // v6.0: the .part file is keyed by URL (not slot/time) so the
            // persisted byte offset keeps matching after a process kill
            File tmp = new File(getCacheDir(), "boooo_" + Transfer.keyFor(urls.get(i)) + "_" + i);
            File use = tmp; // may be swapped for the remuxed copy (v3.6)
            try {
                j.savedBytes += robustPipeToFile(j, urls.get(i), info.referer, tmp);
                byte[] head = readHead(tmp);
                String kind = classifyBytes(head);
                if (kind.equals("html")) {
                    throw new InvalidMediaException(getString(R.string.c_dls_html));
                }
                if (kind.equals("unknown")) {
                    throw new InvalidMediaException(getString(R.string.c_dls_bad_mp4));
                }
                // "فيديو نزل صورة": a video-expecting backend handing back a poster
                // image means that source is wrong — reject it, the next backend
                // (embed/graphql) returns the real video_url
                if ("video".equals(info.kind)
                        && (kind.equals("jpg") || kind.equals("png") || kind.equals("webp") || kind.equals("gif"))) {
                    throw new InvalidMediaException(getString(R.string.c_dls_got_image));
                }
                validateFile(j, tmp, head, kind, acceptHevc);
                if (j.transcoded != null) { // v3.7: the H.264 copy replaces the HEVC one
                    use = j.transcoded;
                    head = readHead(use);
                    kind = classifyBytes(head);
                }
                // v3.6: fragmented downloads (styp/msdh brand) confuse gallery
                // players and WhatsApp — repack into one clean progressive MP4
                String brand = new String(head, 8, 4, java.nio.charset.StandardCharsets.US_ASCII);
                if (j.transcoded == null && kind.equals("mp4")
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
                if (i == 0) j.kindLabel = kindLabel(kind, urls.size());
                publish(j, use, fname, mimeOf(kind), kind);
                j.savedCount++;
                if (first == null) first = galleryUri(j, fname);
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
            if (vf == null) throw new Exception(getString(R.string.c_dls_no_video_track));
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
                if (!any) throw new Exception(getString(R.string.c_dls_mux_fail));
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

    private byte[] readHead(File f) throws Exception {
        InputStream in = new FileInputStream(f);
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
    private void validateFile(ActiveJob j, File f, byte[] head, String kind,
            boolean acceptHevc) throws Exception {
        if (kind.equals("mp4")) {
            if (head.length < 30720) {
                throw new InvalidMediaException(getString(R.string.c_dls_truncated,
                        String.valueOf(head.length)));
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
                throw new InvalidMediaException(getString(R.string.c_dls_bad_mp4));
            }
            // full-file scan: WhatsApp status rejects H.265/HEVC
            InputStream in = new FileInputStream(f);
            boolean hevc = Extractors.streamContainsHevc(in);
            in.close();
            if (hevc) {
                if (!acceptHevc) {
                    throw new InvalidMediaException(getString(R.string.c_dls_hevc));
                }
                // v3.7: last cycle — try a REAL transcode to H.264 first.
                // Success = WhatsApp plays it. Any failure keeps the
                // save-with-warning path so the download is never lost.
                j.transcoded = null;
                if (Transcoder.canTranscode()) {
                    try {
                        File conv = Transcoder.toH264(f, frac -> {
                            int pct = Math.round(frac * 100f);
                            updateNotif(j, getString(R.string.c_dls_transcoding, String.valueOf(pct)), pct);
                        });
                        if (conv != null && conv.length() > 4096
                                && classifyBytes(readHead(conv)).equals("mp4")) {
                            j.transcoded = conv;
                        } else if (conv != null) conv.delete();
                    } catch (Exception tx) { /* warn path below */ }
                }
                if (j.transcoded == null) j.hevcWarn = true;
            }
        } else if (kind.equals("jpg")) {
            if (head.length < 3) throw new InvalidMediaException(getString(R.string.c_dls_img_corrupt));
        } else if (kind.equals("png") || kind.equals("gif") || kind.equals("webp")) {
            if (head.length < 12) throw new InvalidMediaException(getString(R.string.c_dls_img_corrupt));
        } else if (kind.equals("m4a") || kind.equals("mp3")) {
            if (head.length < 1024) throw new InvalidMediaException(getString(R.string.c_dls_audio_trunc));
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

    /** Videos land in Movies/VideoSaver, images in Pictures, audio in Music. */
    private void publish(ActiveJob j, File tmp, String name, String mime, String kind) throws Exception {
        j.lastPublished = null;
        j.lastFname = name;
        // v3.7: a user-chosen save folder (SAF) wins when set; any failure
        // falls back to the gallery path below
        String tree = getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)
                .getString("saf_tree", "");
        if (tree.length() > 0) {
            try {
                j.lastPublished = publishSaf(tmp, name, mime, tree);
                j.lastSaf = true;
                pingLibrary();
                return;
            } catch (Exception e) { /* fall back to the gallery */ }
        }
        j.lastSaf = false;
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
            if (uri == null) throw new Exception(getString(R.string.c_dls_publish_fail));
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
                j.lastPublished = uri;
            } catch (Exception e) {
                try { getContentResolver().delete(uri, null, null); } catch (Exception ignored) {}
                throw e;
            }
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(sub), "VideoSaver");
            if (!dir.exists() && !dir.mkdirs()) {
                throw new Exception(getString(R.string.c_dls_dir_fail));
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
            j.lastPublished = Uri.fromFile(f);
        }
        pingLibrary();
    }

    /** v7.1.3: one broadcast that makes every open screen re-scan its lists. */
    private void pingLibrary() {
        try {
            sendBroadcast(new Intent(ACTION_LIB_CHANGED).setPackage(getPackageName()));
        } catch (Exception ignored) {}
    }

    /** v3.7: writes into the user-chosen SAF folder when one is set. */
    private Uri publishSaf(File tmp, String name, String mime, String treeStr) throws Exception {
        android.net.Uri treeUri = android.net.Uri.parse(treeStr);
        android.net.Uri dirUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(
                treeUri, android.provider.DocumentsContract.getTreeDocumentId(treeUri));
        android.net.Uri doc = android.provider.DocumentsContract.createDocument(
                getContentResolver(), dirUri, mime, name);
        if (doc == null) throw new Exception(getString(R.string.c_dls_saf_create_fail));
        try {
            InputStream in = new FileInputStream(tmp);
            OutputStream os = getContentResolver().openOutputStream(doc, "w");
            if (os == null) throw new Exception(getString(R.string.c_dls_saf_open_fail));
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

    private Uri galleryUri(ActiveJob j, String name) {
        if (j.lastPublished != null) return j.lastPublished;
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
    /**
     * v6.0 Aurora Core: the resilient transfer lives in Transfer — Range
     * resume with persistent byte offsets + ETag/Last-Modified source
     * validation, exponential backoff with jitter, Retry-After respect,
     * Content-Length verification, SHA-256 streaming, fsync + atomic
     * .part rename. This adapter maps engine events to notifications/UI
     * and keeps the legacy exception contract for runJob.
     */
    private long robustPipeToFile(ActiveJob j, String url, String referer, File target) throws Exception {
        enforceNetworkPref();
        File stateFile = new File(getCacheDir(), "eng_" + Transfer.keyFor(url) + ".json");
        try {
            String sha = Transfer.pipeToFile(url, referer, target, stateFile,
                    new Transfer.Cb() {
                        @Override public boolean cancelled() { return j.cancelled; }
                        @Override public void onProgress(long done, long totalKnown,
                                double bps, long etaSec, int pct) {
                            refreshWake(j);
                            if (done < 0) {
                                // engine is sleeping out a Retry-After / backoff
                                updateNotif(j, getString(R.string.c_dls_backoff_wait,
                                        String.valueOf(Math.max(1, etaSec))), -1);
                                return;
                            }
                            String speed = String.format(Locale.US, "%.1f MB/s",
                                    bps / 1048576.0);
                            updateNotif(j, totalKnown > 0
                                    ? getString(R.string.c_dls_prog_full,
                                            fmtMB(done), fmtMB(totalKnown), speed)
                                    : getString(R.string.c_dls_prog_partial,
                                            fmtMB(done), speed), pct);
                            broadcastProgressEta(j, pct, Math.round(bps), etaSec);
                        }
                    }, 6);
            j.sha256 = sha;
            return target.length();
        } catch (Transfer.Expired e) {
            throw new LinkExpiredException(getString(R.string.c_dls_link_expired));
        } catch (Transfer.FatalCode fc) {
            throw new Exception(getString(R.string.c_dls_http_fail, String.valueOf(fc.code)));
        } catch (InterruptedException ie) {
            throw new Exception("cancelled");
        } catch (java.io.IOException ioe) {
            String m = ioe.getMessage() == null ? "" : ioe.getMessage();
            if (m.startsWith("size mismatch") || m.equals("empty body")) {
                throw new InvalidMediaException(getString(R.string.c_dls_corrupt));
            }
            throw new Exception(getString(R.string.c_dls_conn_fail));
        }
    }

    /**
     * Wi-Fi-only setting (v3.4): when enabled, jobs on metered connections
     * (mobile data / hotspots) refuse politely instead of burning the quota.
     */
    /** v6.7: refuse to start when free space is critically low (150 MB). */
    private void enforceSpaceGuard() throws Exception {
        long free;
        try {
            File probe = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "VideoSaver");
            free = new android.os.StatFs(probe.getAbsolutePath()).getAvailableBytes();
        } catch (Exception ignored) { return; } // probe unavailable — never block
        if (free > 0 && free < 150L * 1024L * 1024L)
            throw new Exception(getString(R.string.c_dls_space_low));
    }

    private void enforceNetworkPref() throws Exception {
        android.content.SharedPreferences sp =
                getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE);
        if (sp.getInt("wifi_only", 0) != 1) return;
        android.net.ConnectivityManager cm =
                (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (cm == null) return;
        android.net.Network n = cm.getActiveNetwork();
        if (n == null) throw new Exception(getString(R.string.c_dls_no_net));
        android.net.NetworkCapabilities cap = cm.getNetworkCapabilities(n);
        if (cap == null || !cap.hasCapability(
                android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
            throw new Exception(getString(R.string.c_dls_unstable));
        }
        boolean metered = !cap.hasCapability(
                android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        if (metered) throw new Exception(getString(R.string.c_dls_wifi_only));
    }

    private void doneNotif(ActiveJob j, Uri uri) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CH_ALERTS)
                : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_down)
                .setContentTitle(getString(R.string.c_dls_done_title))
                .setContentText(getString(R.string.c_dls_done_open, doneText(j)))
                .setAutoCancel(true);
        if (uri != null) {
            Intent open = new Intent(Intent.ACTION_VIEW);
            open.setDataAndType(uri, guessMime(uri));
            open.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent openPi = PendingIntent.getActivity(this, 1001, open,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            b.setContentIntent(openPi);
            // v3.4: an explicit open button next to the share one
            b.addAction(0, getString(R.string.c_dls_open), openPi);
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
            Intent chooser = Intent.createChooser(share, getString(R.string.c_dls_share_title));
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            b.addAction(0, getString(R.string.c_dls_share), PendingIntent.getActivity(this, 1002, chooser,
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

    private void broadcast(ActiveJob j, String state, String msg, String uri) {
        Intent i = new Intent(ACTION_STATE).setPackage(getPackageName());
        i.putExtra(EXTRA_STATE, state);
        i.putExtra(EXTRA_MSG, msg);
        if (uri != null) i.putExtra(EXTRA_URI, uri);
        if (j.plat != null) i.putExtra(EXTRA_PLAT, j.plat);
        if (j.srcUrl != null) i.putExtra(EXTRA_SRC_URL, j.srcUrl);
        if (pendingPh != null) i.putExtra(EXTRA_PHASH, pendingPh);
        if (pendingDup != null) i.putExtra(EXTRA_DUPNAME, pendingDup);
        pendingPh = null;
        pendingDup = null;
        i.putExtra(EXTRA_SLOT, j.slot);
        if (j.taskId > 0) i.putExtra(EXTRA_TASK_ID, j.taskId);
        sendBroadcast(i);
    }

    /** v7.0: state broadcast with real speed/eta from the engine (§12). */
    private void broadcast2(ActiveJob j, String state, String msg, long bps, long eta) {
        Intent i = new Intent(ACTION_STATE).setPackage(getPackageName());
        i.putExtra(EXTRA_STATE, state);
        i.putExtra(EXTRA_MSG, msg);
        i.putExtra(EXTRA_SLOT, j.slot);
        if (j.taskId > 0) i.putExtra(EXTRA_TASK_ID, j.taskId);
        if (j.plat != null) i.putExtra(EXTRA_PLAT, j.plat);
        if (j.srcUrl != null) i.putExtra(EXTRA_SRC_URL, j.srcUrl);
        if (bps > 0) i.putExtra(EXTRA_BPS, bps);
        if (eta > 0) i.putExtra(EXTRA_ETA, eta);
        sendBroadcast(i);
    }

    /** Static-context broadcast (queue-full before any job object exists). */
    private void broadcastStatic(String state, String msg, String uri, String srcUrl, String plat) {
        Intent i = new Intent(ACTION_STATE).setPackage(getPackageName());
        i.putExtra(EXTRA_STATE, state);
        i.putExtra(EXTRA_MSG, msg);
        if (uri != null) i.putExtra(EXTRA_URI, uri);
        if (srcUrl != null) i.putExtra(EXTRA_SRC_URL, srcUrl);
        if (plat != null) i.putExtra(EXTRA_PLAT, plat);
        sendBroadcast(i);
    }

    /** Live progress line for the floating panel chip. */
    private void broadcastProgress(ActiveJob j, int pct) {
        broadcastProgressEta(j, pct, -1, -1);
    }

    /** v6.0: progress + REAL measured speed (bytes/s) + ETA in seconds. */
    private void broadcastProgressEta(ActiveJob j, int pct, long bps, long etaSec) {
        Intent i = new Intent(ACTION_STATE).setPackage(getPackageName());
        i.putExtra(EXTRA_STATE, "progress");
        i.putExtra(EXTRA_MSG, pct >= 0
                ? getString(R.string.c_dls_prog_pct, String.valueOf(pct))
                : getString(R.string.c_dls_prog));
        if (j.srcUrl != null) i.putExtra(EXTRA_SRC_URL, j.srcUrl);
        i.putExtra(EXTRA_SLOT, j.slot);
        i.putExtra(EXTRA_BPS, bps);
        i.putExtra(EXTRA_ETA, etaSec);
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
