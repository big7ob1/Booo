package zs.videosaver;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import zs.videosaver.engine.ChunkedTransfer;
import zs.videosaver.engine.Router;
import zs.videosaver.engine.TaskDB;

/**
 * Aurora Download Center (v7.0, §12) — every number on screen comes from the
 * live engine state (TaskDB rows + STATE broadcasts); nothing is simulated.
 * Controls: pause/resume/cancel/retry/priority/open/share + global pause.
 */
public class DownloadCenterActivity extends Activity {

    private LinearLayout list;
    private TextView tvHead, tvAnalysis;
    private final Map<Long, LinearLayout> rows = new HashMap<>();
    private final Handler ui = new Handler();
    private boolean rxLive = false;
    private boolean globalPaused = false;
    private Runnable ticker;

    // last live speed/eta per task from STATE broadcasts (real engine values)
    private final java.util.Map<Long, Long> lastBps = new java.util.HashMap<>();
    private final java.util.Map<Long, Long> lastEta = new java.util.HashMap<>();

    private final BroadcastReceiver stateRx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            long id = i.getLongExtra(DownloadService.EXTRA_TASK_ID, -1);
            if (id > 0) {
                long bps = i.getLongExtra(DownloadService.EXTRA_BPS, 0);
                long eta = i.getLongExtra(DownloadService.EXTRA_ETA, 0);
                if (bps > 0) lastBps.put(id, bps);
                if (eta > 0) lastEta.put(id, eta);
            }
            ui.post(() -> reload(false));
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Neon.applySecure(this);
        Neon.boot(this);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Night.pageBg(this)); // v7.1: follows day/night

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        root.addView(col, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // header
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        head.setPadding(Neon.dp(this, 18), Neon.dp(this, 14), Neon.dp(this, 18), Neon.dp(this, 6));
        TextView back = new TextView(this);
        back.setText("←");
        back.setTextColor(Neon.CYAN);
        back.setTextSize(20);
        back.setPadding(0, 0, Neon.dp(this, 14), 0);
        back.setOnClickListener(v -> Neon.back(this));
        head.addView(back);
        tvHead = new TextView(this);
        tvHead.setText(getString(R.string.b_dc_title));
        tvHead.setTextColor(Neon.TXT);
        tvHead.setTextSize(17);
        tvHead.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        android.widget.LinearLayout.LayoutParams hlp = new android.widget.LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        head.addView(tvHead, hlp);
        final TextView gPause = new TextView(this);
        gPause.setTextSize(13);
        gPause.setPadding(Neon.dp(this, 12), Neon.dp(this, 7), Neon.dp(this, 12), Neon.dp(this, 7));
        gPause.setOnClickListener(v -> {
            globalPaused = !globalPaused;
            Intent i = new Intent(this, DownloadService.class)
                    .setAction(DownloadService.ACTION_PAUSE); // toggle (v6.0 semantics)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
            paintGlobalPause(gPause);
            Toast.makeText(this, globalPaused ? getString(R.string.b_dc_paused_all)
                    : getString(R.string.b_dc_resumed_all), Toast.LENGTH_SHORT).show();
        });
        globalPaused = getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)
                .getInt("dl_global_pause", 0) == 1;
        paintGlobalPause(gPause);
        head.addView(gPause);
        col.addView(head);

        tvAnalysis = new TextView(this);
        tvAnalysis.setTextColor(Neon.DIM);
        tvAnalysis.setTextSize(12);
        tvAnalysis.setPadding(Neon.dp(this, 18), 0, Neon.dp(this, 18), Neon.dp(this, 8));
        col.addView(tvAnalysis);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(Neon.dp(this, 12), Neon.dp(this, 4), Neon.dp(this, 12), Neon.dp(this, 90));
        sv.addView(list);
        col.addView(sv, new android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // footer: clear finished
        TextView clear = new TextView(this);
        clear.setText(getString(R.string.b_dc_clear_done));
        clear.setTextColor(0xFFFF6B81);
        clear.setTextSize(13);
        clear.setGravity(android.view.Gravity.CENTER);
        clear.setPadding(0, Neon.dp(this, 12), 0, Neon.dp(this, 14));
        clear.setOnClickListener(v -> {
            TaskDB.clearFinished(this);
            reload(false);
        });
        col.addView(clear);

        setContentView(root);
        Night.apply(this); // v7.1: day/night transform reaches the center
        Neon.stagger(list);
    }

    private void paintGlobalPause(TextView v) {
        v.setText(globalPaused ? getString(R.string.b_dc_resume_all) : getString(R.string.b_dc_pause_all));
        v.setTextColor(globalPaused ? Neon.LIME : Neon.DIM);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(Neon.dp(this, 14));
        g.setColor(globalPaused ? 0x2B00E5FF : 0x1A223258);
        g.setStroke(Neon.dp(this, 1), globalPaused ? 0x5500E5FF : 0x33223258);
        v.setBackground(g);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!rxLive) {
            IntentFilter f = new IntentFilter(DownloadService.ACTION_STATE);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(stateRx, f, Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(stateRx, f);
            rxLive = true;
        }
        reload(true);
        ticker = new Runnable() {
            @Override public void run() { reload(false); ui.postDelayed(this, 1500); }
        };
        ui.postDelayed(ticker, 1500);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (rxLive) { unregisterReceiver(stateRx); rxLive = false; }
        if (ticker != null) ui.removeCallbacks(ticker);
    }

    // ===================== rendering (real engine states only) =====================

    private void reload(boolean force) {
        try {
            List<TaskDB.Row> all = TaskDB.list(this, false);
            if (all.size() > 60) all = new ArrayList<>(all.subList(0, 60));
            tvAnalysis.setText(getString(R.string.b_dc_analysis, TaskDB.analysisLine(this)));
            rows.clear();
            list.removeAllViews();
            if (all.isEmpty()) {
                TextView e = new TextView(this);
                e.setText(getString(R.string.b_dc_empty));
                e.setTextColor(Neon.DIM);
                e.setTextSize(13);
                e.setGravity(android.view.Gravity.CENTER);
                e.setPadding(0, Neon.dp(this, 60), 0, 0);
                list.addView(e);
                return;
            }
            for (TaskDB.Row r : all) list.addView(row(r));
            Night.reink(this); // v7.1: rows rebuilt live — re-ink every pass
        } catch (Exception ignored) {}
    }

    private LinearLayout row(TaskDB.Row r) {
        android.graphics.drawable.GradientDrawable card = new android.graphics.drawable.GradientDrawable();
        card.setCornerRadius(Neon.dp(this, 14));
        card.setColor(Neon.PANEL);
        card.setStroke(Neon.dp(this, 1), Neon.LINE);
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setPadding(Neon.dp(this, 12), Neon.dp(this, 10), Neon.dp(this, 12), Neon.dp(this, 10));
        android.widget.LinearLayout.LayoutParams clp = new android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, 0, 0, Neon.dp(this, 8));
        cell.setLayoutParams(clp);
        cell.setBackground(card);
        Neon.press(cell);

        // line 1: name + state badge
        LinearLayout l1 = new LinearLayout(this);
        l1.setOrientation(LinearLayout.HORIZONTAL);
        l1.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView name = new TextView(this);
        name.setText((r.filename == null || r.filename.length() == 0 ? r.plat : r.filename));
        name.setTextColor(Neon.TXT);
        name.setTextSize(13);
        name.setMaxLines(1);
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        l1.addView(name, new android.widget.LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView st = new TextView(this);
        st.setText(stateLabel(r.state));
        st.setTextSize(11);
        st.setTextColor(stateColor(r.state));
        st.setPadding(Neon.dp(this, 8), Neon.dp(this, 3), Neon.dp(this, 8), Neon.dp(this, 3));
        android.graphics.drawable.GradientDrawable stBg = new android.graphics.drawable.GradientDrawable();
        stBg.setCornerRadius(Neon.dp(this, 10));
        stBg.setColor(0x1A223258);
        st.setBackground(stBg);
        l1.addView(st);
        cell.addView(l1);

        // line 2: plat / method / queue position / retries
        TextView meta = new TextView(this);
        String m = (r.plat == null ? "?" : r.plat) + " · " + methodLabel(r.method)
                + (r.prio == 1 ? " · " + getString(R.string.b_dc_prio_high) : "")
                + (r.retries > 0 ? " · " + getString(R.string.b_dc_retries, r.retries) : "");
        meta.setText(m);
        meta.setTextColor(Neon.DIM);
        meta.setTextSize(11);
        meta.setPadding(0, Neon.dp(this, 3), 0, Neon.dp(this, 4));
        cell.addView(meta);

        // line 3: real progress bar (downloaded/expected bytes from the engine)
        FrameLayout barWrap = new FrameLayout(this);
        View track = new View(this);
        track.setBackgroundColor(0x22325866);
        barWrap.addView(track, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Neon.dp(this, 5)));
        View fill = new View(this);
        android.graphics.drawable.GradientDrawable fg = new android.graphics.drawable.GradientDrawable();
        fg.setCornerRadius(Neon.dp(this, 3));
        fg.setColor(r.state.equals(TaskDB.S_DONE) ? Neon.LIME
                : r.state.equals(TaskDB.S_FAILED) ? Neon.RED : Neon.CYAN);
        fill.setBackground(fg);
        float pct = r.expected > 0 ? Math.min(1f, (float) r.downloaded / (float) r.expected) : 0f;
        barWrap.addView(fill, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Neon.dp(this, 5)));
        barWrap.post(() -> fill.getLayoutParams().width =
                (int) (barWrap.getWidth() * pct));
        cell.addView(barWrap, new android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // line 4: bytes / speed / eta — real values only
        TextView nums = new TextView(this);
        StringBuilder sb = new StringBuilder();
        sb.append(TaskDB.human(r.downloaded));
        if (r.expected > 0) sb.append(" / ").append(TaskDB.human(r.expected));
        if (r.state.equals(TaskDB.S_DOWNLOADING)) {
            Long bps = lastBps.get(r.id);
            Long eta = lastEta.get(r.id);
            if (bps != null && bps > 0) sb.append(" · ").append(TaskDB.human(bps)).append("/s");
            if (eta != null && eta > 0) sb.append(" · ").append(getString(R.string.b_dc_eta, timeFmt(eta)));
        }
        if (r.state.equals(TaskDB.S_FAILED) && r.err != null && r.err.length() > 0)
            sb.append(" · ").append(shortErr(r.err));
        nums.setText(sb.toString());
        nums.setTextColor(0xFF8FA3BF);
        nums.setTextSize(11);
        nums.setPadding(0, Neon.dp(this, 5), 0, 0);
        cell.addView(nums);

        // line 5: controls
        LinearLayout ctl = new LinearLayout(this);
        ctl.setOrientation(LinearLayout.HORIZONTAL);
        ctl.setPadding(0, Neon.dp(this, 6), 0, 0);
        if (r.state.equals(TaskDB.S_DOWNLOADING) || r.state.equals(TaskDB.S_PAUSED)) {
            ctl.addView(mini(r.state.equals(TaskDB.S_PAUSED)
                    ? getString(R.string.b_dc_resume) : getString(R.string.b_dc_pause), Neon.CYAN, v -> {
                Intent i = new Intent(this, DownloadService.class)
                        .setAction(r.state.equals(TaskDB.S_PAUSED)
                                ? DownloadService.ACTION_RESUME_ONE : DownloadService.ACTION_PAUSE_ONE)
                        .putExtra(DownloadService.EXTRA_TASK_ID, r.id);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
                else startService(i);
            }));
        }
        if (r.state.equals(TaskDB.S_FAILED) || r.state.equals(TaskDB.S_CANCELLED)
                || r.state.equals(TaskDB.S_DONE)) {
            ctl.addView(mini(getString(R.string.b_dc_retry), Neon.CYAN, v -> {
                Intent i = new Intent(this, DownloadService.class)
                        .setAction(DownloadService.ACTION_RETRY_ONE)
                        .putExtra(DownloadService.EXTRA_TASK_ID, r.id);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
                else startService(i);
                Toast.makeText(this, getString(R.string.b_dc_requeued), Toast.LENGTH_SHORT).show();
            }));
        }
        if (r.state.equals(TaskDB.S_DOWNLOADING) || r.state.equals(TaskDB.S_PAUSED)
                || r.state.equals(TaskDB.S_QUEUED) || r.state.equals(TaskDB.S_RESOLVING)) {
            ctl.addView(mini(getString(R.string.b_dc_cancel), 0xFFFF6B81, v -> {
                if (r.method != null && r.method.startsWith("platform")) {
                    // legacy job → cancel by slot broadcast path (existing behavior)
                    Intent i = new Intent(this, DownloadService.class)
                            .setAction(DownloadService.ACTION_CANCEL);
                    if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
                    else startService(i);
                } else {
                    Intent i = new Intent(this, DownloadService.class)
                            .setAction(DownloadService.ACTION_CANCEL_TASK)
                            .putExtra(DownloadService.EXTRA_TASK_ID, r.id);
                    if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
                    else startService(i);
                }
            }));
            ctl.addView(mini(getString(R.string.b_dc_prio), 0xFFFFD166, v -> {
                TaskDB.setPrio(this, r.id, r.prio == 1 ? 0 : 1);
                reload(false);
            }));
        }
        if (r.dest != null && r.dest.length() > 0 && r.state.equals(TaskDB.S_DONE)) {
            ctl.addView(mini(getString(R.string.b_dc_open), Neon.LIME, v -> open(r.dest)));
            ctl.addView(mini(getString(R.string.b_dc_share), Neon.VIO, v -> share(r.dest, r.filename, r.mime)));
        }
        cell.addView(ctl);
        return cell;
    }

    private TextView mini(String label, int color, View.OnClickListener onClick) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextColor(color);
        t.setTextSize(12);
        t.setPadding(Neon.dp(this, 10), Neon.dp(this, 5), Neon.dp(this, 10), Neon.dp(this, 5));
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setCornerRadius(Neon.dp(this, 12));
        g.setColor(0x1A223258);
        t.setBackground(g);
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Neon.dp(this, 8);
        t.setLayoutParams(lp);
        t.setOnClickListener(v -> { Neon.haptic(t); onClick.onClick(v); });
        return t;
    }

    private void open(String uri) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW).setData(android.net.Uri.parse(uri))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.b_dc_open_failed), Toast.LENGTH_SHORT).show();
        }
    }

    private void share(String uri, String name, String mime) {
        try {
            Intent s = new Intent(Intent.ACTION_SEND)
                    .setType(mime == null || mime.length() == 0 ? "*/*" : mime)
                    .putExtra(Intent.EXTRA_STREAM, android.net.Uri.parse(uri))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(s, name == null ? getString(R.string.b_dc_share) : name));
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.b_dc_open_failed), Toast.LENGTH_SHORT).show();
        }
    }

    private String stateLabel(String s) {
        if (s == null) return "?";
        switch (s) {
            case TaskDB.S_QUEUED: return getString(R.string.b_dc_st_queued);
            case TaskDB.S_RESOLVING: return getString(R.string.b_dc_st_resolving);
            case TaskDB.S_DOWNLOADING: return getString(R.string.b_dc_st_downloading);
            case TaskDB.S_PAUSED: return getString(R.string.b_dc_st_paused);
            case TaskDB.S_DONE: return getString(R.string.b_dc_st_done);
            case TaskDB.S_FAILED: return getString(R.string.b_dc_st_failed);
            case TaskDB.S_CANCELLED: return getString(R.string.b_dc_st_cancelled);
            default: return s;
        }
    }

    private int stateColor(String s) {
        if (TaskDB.S_DONE.equals(s)) return Neon.LIME;
        if (TaskDB.S_FAILED.equals(s)) return Neon.RED;
        if (TaskDB.S_PAUSED.equals(s)) return 0xFFFFD166;
        if (TaskDB.S_CANCELLED.equals(s)) return Neon.DIM;
        return Neon.CYAN;
    }

    private String methodLabel(String m) {
        if (m == null) return "?";
        switch (m) {
            case Router.M_DIRECT: return getString(R.string.b_dc_m_direct);
            case Router.M_HLS: return "HLS";
            case Router.M_DASH: return "DASH";
            case Router.M_CLOUD: return getString(R.string.b_dc_m_cloud);
            case Router.M_LEGACY: return getString(R.string.b_dc_m_legacy);
            default: return m;
        }
    }

    /** seconds → m:ss (ETA is a real engine value; never fabricated). */
    private String timeFmt(long sec) {
        long m = Math.max(0, sec) / 60;
        long s = Math.max(0, sec) % 60;
        return m + ":" + String.format(java.util.Locale.US, "%02d", s);
    }

    private String shortErr(String e) {
        if (e.contains("expired")) return getString(R.string.b_dc_expired_msg);
        if (e.contains("HTTP 403") || e.contains("HTTP 404")) return getString(R.string.b_dc_expired_msg);
        if (e.contains("space") || e.contains("150")) return getString(R.string.b_dc_space);
        return e.length() > 42 ? e.substring(0, 42) + "…" : e;
    }

}
