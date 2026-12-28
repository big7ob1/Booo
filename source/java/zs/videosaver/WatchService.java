package zs.videosaver;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * v5.0 (ج1) — account watcher. A chained one-shot alarm wakes this service
 * every N minutes; it checks every enabled watched account for NEW posts and
 * feeds any newcomer straight into the normal download queue. First check of
 * a fresh account baselines the feed and downloads the newest item once (a
 * taste, not a flood); later checks only download what appeared after it.
 * All heavy work happens on one background thread; the service is
 * foreground-brief (silent notification) so it survives the network round
 * trips, then stops itself and schedules the next check.
 */
public class WatchService extends Service {

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(Loc.wrap(base));
    }

    public static final String ACTION_CHECK = "zs.videosaver.WATCH_CHECK";
    private static final String CH_WATCH = "watch_quiet";
    private static final String CH_WATCH_A = "watch_alerts";
    private static final int NOTIF_FG = 90;
    private static final int PI_ALARM = 9001;
    private static final int NEW_PER_ACCT = 3;
    private static final int NEW_PER_CYCLE = 6;

    @Override public IBinder onBind(Intent intent) { return null; }

    // ================= scheduling =================

    /** Minutes per the interval setting: 15 / 30 (default) / 60. */
    private static int intervalMin(Context c) {
        int p = c.getSharedPreferences(OverlayService.PREFS, Context.MODE_PRIVATE)
                .getInt("watch_interval", 1);
        return p == 0 ? 15 : p == 2 ? 60 : 30;
    }

    private static PendingIntent alarmPi(Context c) {
        Intent i = new Intent(c, WatchService.class).setAction(ACTION_CHECK);
        // v7.1.4: a foreground-service PI — the check starts startForeground()
        // immediately, and Android 12+ forbids background service starts that
        // don't declare it (the old getService PI could throw on deliver)
        int fl = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 26) {
            return PendingIntent.getForegroundService(c, PI_ALARM, i, fl);
        }
        return PendingIntent.getService(c, PI_ALARM, i, fl);
    }

    /** (Re)arms the next check — call after any setting change, boot, or check. */
    public static void scheduleNext(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        android.content.SharedPreferences sp =
                c.getSharedPreferences(OverlayService.PREFS, Context.MODE_PRIVATE);
        PendingIntent pi = alarmPi(c);
        if (sp.getInt("watch_on", 0) != 1) {
            am.cancel(pi);
            return;
        }
        long at = System.currentTimeMillis() + intervalMin(c) * 60_000L;
        // v7.1.4 FIX: RTC_WAKEUP takes wall-clock millis. The old call passed
        // currentTimeMillis() into ELAPSED_REALTIME_WAKEUP (a since-boot base),
        // so the alarm landed decades out — background checks silently died
        // after the first one. Verified defect from the Phase-3 audit.
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
    }

    /** Immediate manual check («افحص الآن»). */
    public static void checkNow(Context c) {
        Intent i = new Intent(c, WatchService.class).setAction(ACTION_CHECK);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    // ================= lifecycle =================

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel q = new NotificationChannel(CH_WATCH, getString(R.string.c_wsv_chan_name), NotificationManager.IMPORTANCE_MIN);
            q.setShowBadge(false);
            nm.createNotificationChannel(q);
            NotificationChannel a = new NotificationChannel(CH_WATCH_A, getString(R.string.c_wsv_chan_alerts), NotificationManager.IMPORTANCE_HIGH);
            nm.createNotificationChannel(a);
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CH_WATCH)
                : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_down)
                .setContentTitle("Boooo")
                .setContentText(getString(R.string.c_wsv_fg_text))
                .setOngoing(true);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_FG, b.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_FG, b.build());
        }
        if (getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)
                .getInt("watch_on", 0) != 1) {
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        new Thread(() -> {
            String summary;
            try {
                summary = runChecks();
            } catch (Exception e) {
                summary = getString(R.string.c_wsv_check_fail,
                        e.getMessage() == null ? getString(R.string.c_set_unknown_err) : e.getMessage());
            }
            android.content.SharedPreferences sp =
                    getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE);
            sp.edit()
                    .putLong("watch_last_ts", System.currentTimeMillis())
                    .putString("watch_last_msg", summary)
                    .apply();
            scheduleNext(this);
            stopForeground(true);
            stopSelf();
        }, "boooo-watch").start();
        return START_NOT_STICKY;
    }

    /** Checks every enabled account; returns a one-line human summary. */
    private String runChecks() {
        List<JSONObject> accounts = WatchStore.list(this);
        List<String> checked = new ArrayList<>();
        List<String> errs = new ArrayList<>();
        int fresh = 0;
        for (JSONObject acct : accounts) {
            if (fresh >= NEW_PER_CYCLE) break;
            if (acct.optInt("on", 1) != 1) continue;
            String plat = acct.optString("plat", "");
            String handle = acct.optString("handle", "");
            if (plat.length() == 0 || handle.length() == 0) continue;
            try {
                List<String> latest = WatchEngine.fetchLatest(this, plat, handle, 8);
                List<String> seen = WatchStore.seen(this, plat, handle);
                List<String> freshUrls = new ArrayList<>();
                for (String u : latest) {
                    if (!seen.contains(u) && !freshUrls.contains(u)) freshUrls.add(u);
                }
                if (seen.isEmpty()) {
                    // baseline: remember everything, taste-test the newest one
                    if (!latest.isEmpty()) {
                        enqueue(latest.get(0));
                        fresh += 1;
                        notifyNew(getString(R.string.c_wsv_baseline, handle), latest.get(0));
                    }
                } else if (!freshUrls.isEmpty()) {
                    int cap = Math.min(freshUrls.size(),
                            Math.min(NEW_PER_ACCT, NEW_PER_CYCLE - fresh));
                    for (int i = 0; i < cap; i++) enqueue(freshUrls.get(i));
                    fresh += cap;
                    if (freshUrls.size() > cap) {
                        notifyNew(getString(R.string.c_wsv_capped, handle,
                                String.valueOf(freshUrls.size()), String.valueOf(cap)),
                                freshUrls.get(0));
                    } else {
                        notifyNew(getString(R.string.c_wsv_new_posts, handle, String.valueOf(cap)),
                                freshUrls.get(0));
                    }
                }
                WatchStore.remember(this, plat, handle, latest);
                checked.add(handle);
            } catch (Exception e) {
                String msg = e.getMessage() == null ? getString(R.string.c_set_unknown_err) : e.getMessage();
                errs.add(handle + ": " + (msg.length() > 80 ? msg.substring(0, 80) : msg));
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append(checked.isEmpty() && errs.isEmpty()
                ? getString(R.string.c_wsv_none_enabled)
                : getString(R.string.c_wsv_checked_n,
                        String.valueOf(checked.size() + errs.size())));
        if (fresh > 0) sb.append(getString(R.string.c_wsv_fresh_n, String.valueOf(fresh)));
        if (!errs.isEmpty()) sb.append(getString(R.string.c_wsv_problems_n, String.valueOf(errs.size())));
        return sb.toString();
    }

    private void enqueue(String pageUrl) {
        Intent i = new Intent(this, DownloadService.class)
                .putExtra(DownloadService.EXTRA_URL, pageUrl);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
    }

    private void notifyNew(String line, String firstUrl) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CH_WATCH_A)
                : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_stat_down)
                .setContentTitle(getString(R.string.c_wsv_chan_name))
                .setContentText(line)
                .setAutoCancel(true);
        // v6.2: rich alert — the post's real thumbnail as large icon + big
        // picture. Any failure (resolve, fetch, decode) falls back to text.
        try {
            if (firstUrl != null && firstUrl.startsWith("http")) {
                LinkDetector.Platform p = LinkDetector.detect(firstUrl);
                if (p != LinkDetector.Platform.UNKNOWN) {
                    Extractors.VideoInfo vi = Extractors.resolve(p, firstUrl,
                            getApplicationContext());
                    if (vi.thumbUrl != null && vi.thumbUrl.length() > 0) {
                        HttpUtil.FetchResult r = HttpUtil.get(vi.thumbUrl, HttpUtil.UA_MOBILE);
                        android.graphics.Bitmap bm = r.body == null ? null
                                : android.graphics.BitmapFactory.decodeByteArray(
                                        r.body, 0, r.body.length);
                        if (bm != null) {
                            b.setLargeIcon(bm);
                            Notification.BigPictureStyle st =
                                    new Notification.BigPictureStyle(b);
                            st.setBigContentTitle(getString(R.string.c_wsv_chan_name));
                            st.bigPicture(bm);
                            st.setSummaryText(line);
                            b.setStyle(st);
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
        nm.notify((int) (System.currentTimeMillis() % 100000), b.build());
    }
}
