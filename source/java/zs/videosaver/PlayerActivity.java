package zs.videosaver;

import android.app.Activity;
import android.graphics.Color;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

/**
 * v6.2 — the built-in player. VideoView plays both video and audio-only
 * content through content/file URIs, so one code path serves the library,
 * the home history and the status archive. Minimal HUD controls: play/pause,
 * seek bar with position text, ±10s steps, horizontal drag scrubbing, and an
 * auto-hiding overlay like every mainstream player.
 */
public class PlayerActivity extends Activity {

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(Loc.wrap(base));
    }

    private VideoView vv;
    private View controls;
    private SeekBar seek;
    private TextView tvPos, tvTitle;
    private final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean uiHidden = false;
    private boolean prepared = false;
    private boolean userSeeking = false;
    private long dur = 0;
    private float lastDragX = -1;
    private Runnable hideRun = () -> { if (prepared) setUiVisible(false); };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Uri uri = Uri.parse(getIntent().getStringExtra("uri"));
        String title = getIntent().getStringExtra("title");
        boolean audioOnly = getIntent().getStringExtra("mime") != null
                && getIntent().getStringExtra("mime").startsWith("audio");

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);

        vv = new VideoView(this);
        root.addView(vv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER));

        // audio-only: a calm centered card instead of a black void
        if (audioOnly) {
            TextView disc = new TextView(this);
            disc.setText("🎧");
            disc.setTextSize(64);
            disc.setGravity(Gravity.CENTER);
            root.addView(disc, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            View shade = new View(this);
            shade.setBackgroundColor(0x6604060E);
            root.addView(shade, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        // title ribbon
        tvTitle = new TextView(this);
        tvTitle.setText(title == null || title.trim().length() == 0
                ? getString(R.string.app_name) : title);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(14);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tvTitle.setBackgroundColor(0x5504060E);
        tvTitle.setPadding(dp(16), dp(10), dp(16), dp(10));
        root.addView(tvTitle, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP));

        // bottom control deck
        controls = buildControls();
        root.addView(controls, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM));

        // tap anywhere toggles the HUD; horizontal drag scrubs
        root.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastDragX = ev.getX();
                    h.removeCallbacks(hideRun);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (prepared && dur > 0 && Math.abs(ev.getX() - lastDragX) > dp(24)) {
                        float span = Math.max(1, v.getWidth());
                        long delta = (long) ((ev.getX() - lastDragX) / span * Math.min(dur, 90_000L));
                        long to = clamp(vv.getCurrentPosition() + delta, 0, dur);
                        seek.setProgress((int) (to * 1000L / dur));
                        tvPos.setText(fmt(to) + " / " + fmt(dur));
                        lastDragX = ev.getX();
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    if (prepared && dur > 0 && Math.abs(ev.getX() - lastDragX) < dp(6)) {
                        setUiVisible(uiHidden);
                    }
                    lastDragX = -1;
                    armHide();
                    break;
            }
            return true;
        });

        setContentView(root);
        Neon.applySecure(this);

        vv.setOnPreparedListener(mp -> {
            prepared = true;
            dur = mp.getDuration();
            mp.setLooping(false);
            seek.setMax(1000);
            vv.start();
            armHide();
        });
        vv.setOnCompletionListener(mp -> finish());
        vv.setOnErrorListener((mp, what, extra) -> {
            Toast.makeText(this, getString(R.string.c_pl_err), Toast.LENGTH_SHORT).show();
            finish();
            return true;
        });
        vv.setVideoURI(uri);

        h.post(tick);
    }

    private View buildControls() {
        LinearLayout deck = new LinearLayout(this);
        deck.setOrientation(LinearLayout.VERTICAL);
        deck.setBackgroundColor(0xAA04060E);
        deck.setPadding(dp(14), dp(8), dp(14), dp(12));

        seek = new SeekBar(this);
        seek.setMax(1000);
        seek.getProgressDrawable().setColorFilter(Neon.CYAN,
                android.graphics.PorterDuff.Mode.SRC_IN);
        seek.getThumb().setColorFilter(Color.WHITE, android.graphics.PorterDuff.Mode.SRC_IN);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser && prepared && dur > 0) {
                    tvPos.setText(fmt(p * dur / 1000) + " / " + fmt(dur));
                }
            }
            public void onStartTrackingTouch(SeekBar s) { userSeeking = true; }
            public void onStopTrackingTouch(SeekBar s) {
                userSeeking = false;
                if (prepared && dur > 0) vv.seekTo((int) (s.getProgress() * dur / 1000));
                armHide();
            }
        });
        deck.addView(seek, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView back = ctrl("⏮");
        back.setOnClickListener(v -> { if (prepared) vv.seekTo((int) Math.max(0, vv.getCurrentPosition() - 10_000)); armHide(); });
        row.addView(back);

        TextView play = ctrl("⏸");
        play.setOnClickListener(v -> {
            if (!prepared) return;
            if (vv.isPlaying()) { vv.pause(); play.setText("▶"); }
            else { vv.start(); play.setText("⏸"); }
            armHide();
        });
        row.addView(play);

        TextView fwd = ctrl("⏭");
        fwd.setOnClickListener(v -> { if (prepared) vv.seekTo((int) Math.min(dur, vv.getCurrentPosition() + 10_000)); armHide(); });
        row.addView(fwd);

        tvPos = new TextView(this);
        tvPos.setText("0:00 / 0:00");
        tvPos.setTextColor(0xFFDCE7F5);
        tvPos.setTextSize(12);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        plp.leftMargin = dp(10);
        tvPos.setLayoutParams(plp);
        row.addView(tvPos);

        TextView close = new TextView(this);
        close.setText(getString(R.string.c_pl_back) + " ✕");
        close.setTextColor(Neon.CYAN);
        close.setTextSize(13);
        close.setPadding(dp(12), dp(6), dp(4), dp(6));
        close.setOnClickListener(v -> finish());
        row.addView(close);

        deck.addView(row);
        return deck;
    }

    private TextView ctrl(String glyph) {
        TextView t = new TextView(this);
        t.setText(glyph);
        t.setTextColor(Color.WHITE);
        t.setTextSize(20);
        t.setPadding(dp(14), dp(6), dp(14), dp(6));
        Neon.press(t);
        return t;
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (prepared && !userSeeking && dur > 0) {
                long pos = vv.getCurrentPosition();
                seek.setProgress((int) (pos * 1000 / dur));
                tvPos.setText(fmt(pos) + " / " + fmt(dur));
            }
            h.postDelayed(this, 500);
        }
    };

    private void setUiVisible(boolean show) {
        uiHidden = !show;
        controls.animate().alpha(show ? 1f : 0f).setDuration(180).start();
        tvTitle.animate().alpha(show ? 1f : 0f).setDuration(180).start();
        controls.setVisibility(show ? View.VISIBLE : View.GONE);
        tvTitle.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) armHide();
    }

    private void armHide() {
        h.removeCallbacks(hideRun);
        h.postDelayed(hideRun, 3200);
    }

    private static long clamp(long v, long a, long b) {
        return v < a ? a : Math.min(v, b);
    }

    private static String fmt(long ms) {
        long s = ms / 1000;
        return String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60);
    }

    @Override protected void onPause() { if (vv != null) vv.pause(); super.onPause(); }
    @Override protected void onResume() { if (vv != null && prepared) vv.start(); super.onResume(); }
    @Override protected void onDestroy() { h.removeCallbacksAndMessages(null); if (vv != null) vv.stopPlayback(); super.onDestroy(); }

    private int dp(int v) { return Neon.dp(this, v); }
}
