package zs.videosaver;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.Point;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Display;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/** Floating bubble v2: draggable, snaps to edges, collapses to a small edge tab,
 *  with user settings (icon, opacity, edge-hide) applied live. */
public class OverlayService extends Service {

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(Loc.wrap(base));
    }

    public static final String ACTION_HIDE = "zs.videosaver.HIDE_OVERLAY";
    public static final String ACTION_APPLY = "zs.videosaver.APPLY_SETTINGS";
    public static final String PREFS = "boooo_prefs";
    public static volatile boolean running = false;

    private static final int[] ICONS = {R.drawable.ic_b1, R.drawable.ic_b2, R.drawable.ic_b3, R.drawable.ic_b4};

    private WindowManager wm;
    private View root, bubble, tab, ring;
    private WindowManager.LayoutParams params;
    private boolean collapsed = false;
    private boolean panelOpen = false;
    private int screenW, screenH;
    private float density;
    private int iconIdx, opacityPct, edgeMode;
    private final Handler h = new Handler(Looper.getMainLooper());

    // link probe (preview + qualities shown live while the user types/pastes)
    private int probeGen = 0;
    private String currentProbeUrl = null;
    private String selectedUrl = null;
    private String selectedRef = null;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        density = getResources().getDisplayMetrics().density;
        Display d = wm.getDefaultDisplay();
        Point p = new Point();
        d.getSize(p);
        screenW = p.x;
        screenH = p.y;
        readPrefs();
        startForegroundNow();
        buildBubbleRoot();
        showBubbleRoot();
        IntentFilter f = new IntentFilter(DownloadService.ACTION_STATE);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(stateRx, f, android.content.Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(stateRx, f);
    }

    private void readPrefs() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        iconIdx = sp.getInt("icon", 0);
        opacityPct = sp.getInt("opacity", 100);
        edgeMode = sp.getInt("edge", 1);
        themeColor = SettingsActivity.THEME_COLORS[
                Math.max(0, Math.min(SettingsActivity.THEME_COLORS.length - 1, sp.getInt("theme", 0)))];
        // v6.2: the dark switch became the automatic day/night clock
        darkMode = Night.dark(this);
        // v5.0: panel appearance — 0 follows the theme, 1 always light glass,
        // 2 always dark glass (settings section 04)
        int pm = sp.getInt("panel_mode", 0);
        panelDark = pm == 2 || (pm == 0 && darkMode);
        bubbleScale = sp.getInt("bubble_size", 1) == 0 ? 0.8f
                : sp.getInt("bubble_size", 1) == 2 ? 1.25f : 1f;
        Extractors.applyPrefs(this);
    }

    // theme (v2.0): color + dark mode reach the panel and the bubble live
    private int themeColor = 0xFF2563EB;
    private boolean darkMode = false;
    private boolean panelDark = false;
    private float bubbleScale = 1f;

    /** Downloads state → the panel's meta line doubles as a progress chip. */
    private class StateRx extends android.content.BroadcastReceiver {
        @Override public void onReceive(android.content.Context c, Intent i) {
            if (panel == null) return;
            String st = i.getStringExtra(DownloadService.EXTRA_STATE);
            String msg = i.getStringExtra(DownloadService.EXTRA_MSG);
            TextView mm = panel.findViewById(R.id.tvMeta);
            if (mm == null || st == null) return;
            mm.setVisibility(View.VISIBLE);
            if ("progress".equals(st)) mm.setText(msg);
            else if ("done".equals(st)) mm.setText(getString(R.string.c_ovl_state_done, msg == null ? "" : msg));
            else if ("fail".equals(st)) mm.setText(getString(R.string.c_ovl_state_fail, msg));
            else if ("start".equals(st) && msg != null && msg.contains("طابور")) mm.setText(msg);
        }
    }
    private final StateRx stateRx = new StateRx();

    private void startForegroundNow() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel("overlay_svc", getString(R.string.c_ovl_chan_name), NotificationManager.IMPORTANCE_MIN);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, "overlay_svc")
                : new Notification.Builder(this);
        Intent hide = new Intent(this, OverlayService.class).setAction(ACTION_HIDE);
        b.setSmallIcon(R.drawable.ic_stat_down)
                .setContentTitle("Boooo")
                .setContentText(getString(R.string.c_ovl_fg_text))
                .setOngoing(true)
                .setContentIntent(PendingIntent.getService(this, 7, hide,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(10, b.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(10, b.build());
        }
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    private void buildBubbleRoot() {
        root = LayoutInflater.from(this).inflate(R.layout.view_bubble, null);
        bubble = root.findViewById(R.id.btnBubble);
        tab = root.findViewById(R.id.tabHandle);
        ring = root.findViewById(R.id.bubbleRing);
        params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        params.x = sp.getInt("pos_x", dp(20));
        params.y = sp.getInt("pos_y", dp(300));
        clampXY();
        applyLook();
        attachTouch();
        // long-press = quick menu (settings / hide / open app) instead of hiding outright
        bubble.setOnLongClickListener(v -> { showQuickMenu(); return true; });
        tab.setOnLongClickListener(v -> { showQuickMenu(); return true; });
    }

    private void applyLook() {
        ((ImageView) bubble).setImageResource(ICONS[Math.max(0, Math.min(ICONS.length - 1, iconIdx))]);
        bubble.setAlpha(opacityPct / 100f);
        tab.setAlpha(opacityPct / 100f);
        // v5.1 fix: the halo follows the opacity setting too
        if (ring != null) ring.setAlpha(opacityPct / 100f * 0.9f);
        // theme color + size (v2.0 settings)
        bubble.setBackgroundTintList(android.content.res.ColorStateList.valueOf(themeColor));
        bubble.setScaleX(bubbleScale);
        bubble.setScaleY(bubbleScale);
    }

    /** Long-press bubble menu — v5.1: neon HUD chips that cascade in. */
    private void showQuickMenu() {
        if (menuView != null) { dismissQuickMenu(); return; }
        NeonCard m = new NeonCard(this);
        m.setBrackets(true);
        m.setBodyFill(0xEE0B1326);
        m.setPadding(dp(10), dp(10), dp(10), dp(10));
        m.setElevation(dp(8));
        TextView head = new TextView(this);
        head.setText(getString(R.string.d_ny_menu_title));
        head.setTextColor(Neon.CYAN);
        head.setTextSize(10);
        head.setTypeface(Typeface.MONOSPACE);
        head.setLetterSpacing(0.2f);
        head.setPadding(dp(6), dp(2), dp(6), dp(8));
        m.addView(head);
        String[][] items = {
                {"⚙", getString(R.string.c_ovl_menu_settings)},
                {"📁", getString(R.string.b_lib_title)},
                {"👁", getString(R.string.c_ovl_menu_hide)},
                {"🚀", getString(R.string.c_ovl_menu_open)}};
        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(Neon.panel(this, 0xFF0E1830, 0x26223258, 12));
            row.setPadding(dp(14), dp(11), dp(14), dp(11));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) rlp.topMargin = dp(6);
            row.setLayoutParams(rlp);
            TextView ic = new TextView(this);
            ic.setText(items[i][0]);
            ic.setTextSize(15);
            row.addView(ic);
            TextView label = new TextView(this);
            label.setText(items[i][1]);
            label.setTextColor(0xFFDCE7F5);
            label.setTextSize(13.5f);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            llp.leftMargin = dp(10);
            label.setLayoutParams(llp);
            row.addView(label);
            TextView arrow = new TextView(this);
            arrow.setText("‹");
            arrow.setTextColor(Neon.DIM);
            arrow.setTextSize(15);
            row.addView(arrow);
            row.setOnClickListener(v -> {
                dismissQuickMenu();
                if (idx == 0) {
                    Intent s = new Intent(this, SettingsActivity.class);
                    s.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(s);
                } else if (idx == 1) {
                    Intent l = new Intent(this, LibraryActivity.class);
                    l.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(l);
                } else if (idx == 2) {
                    hideEverything();
                } else {
                    Intent a = new Intent(this, MainActivity.class);
                    a.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(a);
                    collapsePanel();
                }
            });
            Neon.press(row);
            m.addView(row);
            // cascade: each chip pops in slightly after the previous one
            row.setAlpha(0f);
            row.setScaleX(0.92f);
            row.animate().alpha(1f).scaleX(1f).setStartDelay(40 + i * 45L)
                    .setDuration(180)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(1.2f))
                    .start();
        }
        WindowManager.LayoutParams mp = new WindowManager.LayoutParams(
                dp(210), WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        mp.gravity = Gravity.TOP | Gravity.START;
        mp.x = Math.max(0, params.x - dp(150));
        mp.y = Math.min(screenH - dp(260), params.y + dp(64));
        try {
            wm.addView(m, mp);
            menuView = m;
            h.postDelayed(this::dismissQuickMenu, 6000);
        } catch (Exception ignored) {}
    }

    private View menuView;

    private void dismissQuickMenu() {
        if (menuView != null) {
            try { wm.removeView(menuView); } catch (Exception ignored) {}
            menuView = null;
        }
    }

    private void showBubbleRoot() {
        if (root == null || root.getParent() != null) return;
        try {
            wm.addView(root, params);
            pulse(3); // alive-on-arrival: three soft pulses then rest
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.c_ovl_need_perm), Toast.LENGTH_LONG).show();
            stopSelf();
        }
    }

    /** Soft scale pulse for the bubble — n repeats, then stops (battery kind). */
    private void pulse(int repeats) {
        if (bubble == null || repeats <= 0) return;
        bubble.animate().scaleX(bubbleScale * 1.08f).scaleY(bubbleScale * 1.08f).setDuration(240)
                .withEndAction(() -> bubble.animate().scaleX(bubbleScale).scaleY(bubbleScale)
                        .setDuration(240).withEndAction(() -> pulse(repeats - 1)).start()).start();
    }

    private void removeBubbleRoot() {
        if (root != null && root.getParent() != null) {
            try { wm.removeView(root); } catch (Exception ignored) {}
        }
    }

    private int dp(float v) { return (int) (v * density); }

    private void clampXY() {
        // v5.1 fix: the window grew to 76dp (halo ring) — clamp against that
        int maxX = screenW - dp(74);
        int maxY = screenH - dp(74);
        if (params.x < 0) params.x = 0;
        if (params.y < 0) params.y = 0;
        if (!collapsed && params.x > maxX) params.x = maxX;
        if (params.y > maxY) params.y = maxY;
    }

    private void attachTouch() {
        final float[] down = new float[2];
        final int[] start = new int[2];
        final boolean[] moved = {false};
        View.OnTouchListener tl = (vv, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    down[0] = ev.getRawX();
                    down[1] = ev.getRawY();
                    start[0] = params.x;
                    start[1] = params.y;
                    moved[0] = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = ev.getRawX() - down[0];
                    float dy = ev.getRawY() - down[1];
                    if (!moved[0] && Math.abs(dx) < dp(8) && Math.abs(dy) < dp(8)) return true;
                    moved[0] = true;
                    if (collapsed) {
                        params.y = start[1] + (int) dy;
                        if (params.y < 0) params.y = 0;
                        if (params.y > screenH - dp(46)) params.y = screenH - dp(46);
                    } else {
                        params.x = start[0] + (int) dx;
                        params.y = start[1] + (int) dy;
                        clampXY();
                    }
                    try { wm.updateViewLayout(root, params); } catch (Exception ignored) {}
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    if (!moved[0]) {
                        if (collapsed) uncollapse();
                        else expandPanel();
                        return true;
                    }
                    if (!collapsed) {
                        boolean nearLeft = params.x < dp(30);
                        boolean nearRight = params.x > screenW - dp(74) - dp(30);
                        if (edgeMode == 1 && (nearLeft || nearRight)) {
                            collapseToEdge(nearLeft);
                        } else {
                            // magnet: stick to the nearest side (76dp window math)
                            boolean left = params.x + dp(37) < screenW / 2f;
                            params.x = left ? dp(8) : screenW - dp(74);
                            try { wm.updateViewLayout(root, params); } catch (Exception ignored) {}
                        }
                    }
                    savePos();
                    return true;
                }
            }
            return true;
        };
        bubble.setOnTouchListener(tl);
        tab.setOnTouchListener(tl);
        bubble.setOnClickListener(v -> { /* handled in touch */ });
        tab.setOnClickListener(v -> { /* handled in touch */ });
    }

    private void savePos() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        sp.edit().putInt("pos_x", params.x).putInt("pos_y", params.y).apply();
    }

    /** Collapses the bubble into a small tab stuck to the left or right edge. */
    private void collapseToEdge(boolean left) {
        collapsed = true;
        bubble.setVisibility(View.GONE);
        tab.setVisibility(View.VISIBLE);
        // v5.1 fix: the spinning halo must not glow behind the edge tab
        if (ring != null) ring.setVisibility(View.GONE);
        params.x = left ? 0 : screenW - dp(16);
        if (params.y > screenH - dp(46)) params.y = screenH - dp(46);
        if (params.y < 0) params.y = 0;
        try { wm.updateViewLayout(root, params); } catch (Exception ignored) {}
        savePos();
        Toast.makeText(this, getString(R.string.c_ovl_collapsed), Toast.LENGTH_SHORT).show();
    }

    private void uncollapse() {
        collapsed = false;
        bubble.setVisibility(View.VISIBLE);
        tab.setVisibility(View.GONE);
        if (ring != null) ring.setVisibility(View.VISIBLE);
        boolean wasLeft = params.x < screenW / 2f;
        params.x = wasLeft ? dp(16) : screenW - dp(74) - dp(16);
        clampXY();
        try { wm.updateViewLayout(root, params); } catch (Exception ignored) {}
        savePos();
    }

    // ================= Panel =================

    private View panel;
    private WindowManager.LayoutParams panelParams;
    private CyberBar probeBar;

    private void expandPanel() {
        if (panelOpen) return;
        panelOpen = true;
        removeBubbleRoot();
        panel = LayoutInflater.from(this).inflate(R.layout.view_panel, null);
        panelParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                0, // focusable so the EditText can type + keyboard shows
                PixelFormat.TRANSLUCENT);
        panelParams.gravity = Gravity.TOP | Gravity.START;
        panelParams.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE;
        applyPanelTheme();
        // v5.1: scan strip along the top edge + live probe loader line
        try {
            LinearLayout pc = (LinearLayout) panel;
            Scanlines strip = new Scanlines(this);
            strip.setSweep(true);
            strip.setAlpha(0.65f);
            pc.addView(strip, 0, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));
            probeBar = new CyberBar(this);
            probeBar.setVisibility(View.GONE);
            View metaAnchor = panel.findViewById(R.id.tvMeta);
            int at = metaAnchor == null ? pc.getChildCount() : pc.indexOfChild(metaAnchor) + 1;
            pc.addView(probeBar, at, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(4)));
        } catch (Exception ignored) {}
        final EditText et = panel.findViewById(R.id.etLink);
        panel.findViewById(R.id.btnStart).setOnClickListener(v -> {
            // quality picked in the probe → download it directly; otherwise full flow
            if (selectedUrl != null && currentProbeUrl != null) startDirect();
            else startFromPanel(et);
        });
        panel.findViewById(R.id.btnClose).setOnClickListener(v -> collapsePanel());
        panel.findViewById(R.id.btnSettingsPanel).setOnClickListener(v -> {
            Intent s = new Intent(this, SettingsActivity.class);
            s.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(s);
            collapsePanel();
        });
        // v3.3: audio-only + built-in browser entries from the floating panel
        panel.findViewById(R.id.btnAudioPanel).setOnClickListener(v ->
                startAudioFromPanel(et));
        panel.findViewById(R.id.btnBrowserPanel).setOnClickListener(v -> {
            Intent b = new Intent(this, BrowserActivity.class);
            b.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(b);
            collapsePanel();
        });
        panel.findViewById(R.id.btnPastePanel).setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null
                    && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence t = cm.getPrimaryClip().getItemAt(0).getText();
                if (t != null && t.length() > 0) {
                    String clean = LinkDetector.cleanUrl(t.toString().trim());
                    et.setText(clean);
                    et.setSelection(et.getText().length());
                    Toast.makeText(this, getString(R.string.c_ovl_pasted), Toast.LENGTH_SHORT).show();
                    return;
                }
            }
            Toast.makeText(this, getString(R.string.c_ovl_clip_empty), Toast.LENGTH_SHORT).show();
        });
        // live probe: as soon as a supported link appears (paste or typing)
        et.addTextChangedListener(new TextWatcher() {
            private Runnable pending;
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                if (pending != null) h.removeCallbacks(pending);
                pending = () -> {
                    String u = et.getText().toString().trim();
                    if (u.length() > 12 && LinkDetector.detect(u) != LinkDetector.Platform.UNKNOWN) probe(u);
                };
                h.postDelayed(pending, 700);
            }
        });
        try {
            wm.addView(panel, panelParams);
        } catch (Exception e) {
            panel = null;
            panelOpen = false;
            showBubbleRoot();
            return;
        }
        // entrance effect: slide down + fade in (v3.0)
        panel.setTranslationY(-dp(36));
        panel.setAlpha(0f);
        panel.animate().translationY(0f).alpha(1f).setDuration(240).start();
        et.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        imm.showSoftInput(et, InputMethodManager.SHOW_IMPLICIT);
    }

    /** Aurora Orbit: the panel is a glass top-sheet (flat top edge under the
     * status bar, rounded bottom edge) — the download CTA keeps its Aurora
     * gradient; v5.0 adds a dedicated appearance setting (panel_mode). */
    private void applyPanelTheme() {
        if (panel == null) return;
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(panelDark ? 0xF20E1426 : 0xF216223E);
        bg.setCornerRadii(new float[]{0, 0, 0, 0, dp(24), dp(24), dp(24), dp(24)});
        bg.setStroke(dp(1), 0x3396B4FF);
        panel.setBackground(bg);
        TextView meta = panel.findViewById(R.id.tvMeta);
        if (meta != null) meta.setTextColor(panelDark ? 0xFF9AA8C2 : 0xFFC9D6EC);
    }

    private void startFromPanel(EditText et) {
        String text = et.getText().toString().trim();
        if (text.length() == 0) {
            Toast.makeText(this, getString(R.string.c_ovl_paste_first), Toast.LENGTH_SHORT).show();
            return;
        }
        // v3.4 batch mode — same as the main screen: queue every link found
        java.util.List<String> urls = LinkDetector.allUrls(text);
        int started = 0, unsupported = 0;
        for (String u : urls) {
            if (LinkDetector.detect(u) == LinkDetector.Platform.UNKNOWN) { unsupported++; continue; }
            startDownload(u);
            started++;
        }
        if (started == 0) {
            Toast.makeText(this, getString(R.string.c_ovl_unsupported_multi, LinkDetector.supportedList()),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (started > 1) Toast.makeText(this,
                getString(R.string.c_ovl_queued_n, String.valueOf(started)), Toast.LENGTH_SHORT).show();
        if (unsupported > 0) Toast.makeText(this,
                getString(R.string.c_ovl_ignored_n, String.valueOf(unsupported)), Toast.LENGTH_SHORT).show();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(et.getWindowToken(), 0);
        collapsePanel();
    }

    /** v3.3: audio-only flow from the floating panel (post's own sound track). */
    private void startAudioFromPanel(EditText et) {
        String url = et.getText().toString().trim();
        if (url.length() == 0) {
            Toast.makeText(this, getString(R.string.c_ovl_paste_first), Toast.LENGTH_SHORT).show();
            return;
        }
        if (LinkDetector.detect(url) == LinkDetector.Platform.UNKNOWN) {
            Toast.makeText(this, getString(R.string.c_ovl_unsupported_one, LinkDetector.supportedList()),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(this, DownloadService.class)
                .putExtra(DownloadService.EXTRA_URL, LinkDetector.cleanUrl(url))
                .putExtra(DownloadService.EXTRA_AUDIO, 1)
                .putExtra(DownloadService.EXTRA_PRIO, 1);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
        Toast.makeText(this, getString(R.string.c_ovl_audio_start), Toast.LENGTH_SHORT).show();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(et.getWindowToken(), 0);
        collapsePanel();
    }

    private void startDownload(String url) {
        Intent i = new Intent(this, DownloadService.class)
                .putExtra(DownloadService.EXTRA_URL, url)
                .putExtra(DownloadService.EXTRA_PRIO, 1);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
        Toast.makeText(this, getString(R.string.c_ovl_dl_started), Toast.LENGTH_SHORT).show();
    }

    private void startDirect() {
        Intent i = new Intent(this, DownloadService.class)
                .putExtra(DownloadService.EXTRA_URL, currentProbeUrl)
                .putExtra(DownloadService.EXTRA_DIRECT, selectedUrl)
                .putExtra(DownloadService.EXTRA_REF, selectedRef)
                .putExtra(DownloadService.EXTRA_PRIO, 1);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
        Toast.makeText(this, getString(R.string.c_ovl_dl_direct), Toast.LENGTH_SHORT).show();
    }

    // ================= Probe: thumbnail + qualities =================

    private void probe(final String url) {
        probeGen++;
        final int gen = probeGen;
        currentProbeUrl = url;
        selectedUrl = null;
        selectedRef = null;
        hideProbeViews(true);
        final android.content.Context ctx = getApplicationContext();
        new Thread(() -> {
            try {
                LinkDetector.Platform p = LinkDetector.detect(url);
                Extractors.VideoInfo info = Extractors.resolve(p, url, ctx);
                List<Extractors.Variant> rest = new ArrayList<>();
                try {
                    List<Extractors.Variant> q = Extractors.qualityVariants(p, url, ctx);
                    if (q != null) {
                        for (Extractors.Variant v : q) {
                            if (!v.url.equals(info.url) && !urlIn(rest, v.url)) rest.add(v);
                        }
                    }
                } catch (Exception ignored) {}
                final List<Extractors.Variant> all = new ArrayList<>();
                all.add(new Extractors.Variant(info.url, getString(R.string.c_ovl_best), 0));
                all.addAll(rest);
                final String thumb = info.thumbUrl;
                final String title = info.title;
                final String ref = info.referer;
                final String kind = info.kind;
                final String audio = info.audioUrl;
                if (gen != probeGen) return;
                h.post(() -> showProbe(gen, all, thumb, title, ref, kind, audio));
            } catch (Exception e) {
                if (gen != probeGen) return;
                final boolean ig = LinkDetector.detect(url) == LinkDetector.Platform.INSTAGRAM;
                h.post(() -> {
                    if (panel == null || gen != probeGen) return;
                    if (probeBar != null) probeBar.setVisibility(View.GONE);
                    TextView mm = panel.findViewById(R.id.tvMeta);
                    if (mm != null) {
                        mm.setVisibility(View.VISIBLE);
                        mm.setText(getString(R.string.c_ovl_probe_fail)
                                + (ig ? getString(R.string.c_ovl_probe_fail_ig) : ""));
                    }
                });
            }
        }).start();
    }

    private boolean urlIn(List<Extractors.Variant> list, String url) {
        for (Extractors.Variant v : list) if (v.url.equals(url)) return true;
        return false;
    }

    private void hideProbeViews(boolean waiting) {
        if (panel == null) return;
        ImageView iv = panel.findViewById(R.id.ivThumb);
        if (iv != null) { iv.setVisibility(View.GONE); iv.setImageDrawable(null); }
        HorizontalScrollView hs = panel.findViewById(R.id.hsQualities);
        if (hs != null) hs.setVisibility(View.GONE);
        if (probeBar != null) {
            probeBar.setIndeterminate(waiting);
            probeBar.setVisibility(waiting ? View.VISIBLE : View.GONE);
        }
        TextView mm = panel.findViewById(R.id.tvMeta);
        if (mm != null) {
            if (waiting) {
                mm.setVisibility(View.VISIBLE);
                mm.setText(getString(R.string.c_ovl_probing));
                startDots(mm); // animated … dots while waiting
            } else {
                stopDots();
                mm.setVisibility(View.GONE);
            }
        }
    }

    /** Three-frame … dots animation on any waiting text (v3.0 effect). */
    private Runnable dotsRunnable;
    private int dotsPhase = 0;

    private void startDots(TextView tv) {
        stopDots();
        dotsRunnable = new Runnable() {
            @Override public void run() {
                if (panel == null || tv == null || tv.getVisibility() != View.VISIBLE) return;
                String base = getString(R.string.c_ovl_probing_base);
                tv.setText(base + (dotsPhase == 0 ? "" : dotsPhase == 1 ? "." : dotsPhase == 2 ? ".." : "..."));
                dotsPhase = (dotsPhase + 1) % 4;
                h.postDelayed(this, 450);
            }
        };
        h.postDelayed(dotsRunnable, 450);
    }

    private void stopDots() {
        if (dotsRunnable != null) { h.removeCallbacks(dotsRunnable); dotsRunnable = null; }
    }

    private void showProbe(int gen, List<Extractors.Variant> list, String thumb, String title,
                           String ref, String kind, String audioUrl) {
        if (panel == null || gen != probeGen) return;
        stopDots();
        if (probeBar != null) probeBar.setVisibility(View.GONE);
        selectedUrl = list.get(0).url;
        selectedRef = ref;
        TextView meta = panel.findViewById(R.id.tvMeta);
        if (meta != null) {
            meta.setVisibility(View.VISIBLE);
            String base = title == null || title.trim().length() == 0
                    ? getString(R.string.c_ovl_ready)
                    : title;
            if ("image".equals(kind)) base = getString(R.string.c_ovl_kind_image);
            else if ("audio".equals(kind)) base = getString(R.string.c_ovl_kind_audio);
            else if (audioUrl != null && audioUrl.length() > 0)
                base = base + getString(R.string.c_ovl_audio_avail);
            meta.setText(base);
        }
        LinearLayout row = panel.findViewById(R.id.llQualities);
        if (row != null) {
            row.removeAllViews();
            final LinearLayout fRow = row;
            // settings: الأعلى دايمًا → keep first; اسألني → remember last pick per platform
            LinkDetector.Platform pl = LinkDetector.detect(currentProbeUrl);
            String qKey = "lastq_" + (pl == null ? "x" : pl.name());
            int pre = getSharedPreferences(PREFS, MODE_PRIVATE).getInt(qKey, -1);
            // eco mode: default to the lightest rendition to save data
            boolean eco = getSharedPreferences(PREFS, MODE_PRIVATE).getInt("eco", 0) == 1;
            // v6.2 F10: preferred quality is remembered and applied by default —
            // "أعلى جودة" still wins when the user picks it in settings (qdef=0)
            int preIdx = eco ? list.size() - 1
                    : getSharedPreferences(PREFS, MODE_PRIVATE).getInt("qdef", 1) == 1
                    && pre >= 0 && pre < list.size() ? pre : 0;
            for (int vi = 0; vi < list.size(); vi++) {
                final int fVi = vi;
                final Extractors.Variant v = list.get(vi);
                Button b = new Button(this);
                b.setAllCaps(false);
                b.setMinimumWidth(0);
                b.setPadding(dp(16), dp(8), dp(16), dp(8));
                b.setTextSize(13);
                String txt = v.label;
                if (v.size > 0) txt += " • " + String.format(java.util.Locale.US, "%.1fMB", v.size / 1048576.0);
                b.setText(txt);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, 0, dp(8), 0);
                    b.setLayoutParams(lp);
                    Neon.press(b);
                    b.setOnClickListener(vv -> {
                    selectedUrl = v.url;
                    selectedRef = ref;
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(qKey, fVi).apply();
                    styleQualities(fRow, b);
                });
                row.addView(b);
            }
            View preSel = row.getChildAt(Math.min(preIdx, Math.max(0, row.getChildCount() - 1)));
            selectedUrl = list.get(Math.min(preIdx, list.size() - 1)).url;
            selectedRef = ref;
            styleQualities(row, preSel);
            HorizontalScrollView hs = panel.findViewById(R.id.hsQualities);
            if (hs != null) hs.setVisibility(View.VISIBLE);
        }
        if (thumb != null && thumb.length() > 0) loadThumb(thumb, gen);
    }

    /** Selected chip gets the theme look, the rest stay dark. */
    private void styleQualities(LinearLayout row, View selected) {
        for (int i = 0; i < row.getChildCount(); i++) {
            View c = row.getChildAt(i);
            boolean sel = c == selected;
            c.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                    sel ? themeColor : 0xFF2A3247));
            ((Button) c).setTextColor(sel ? 0xFFFFFFFF : 0xFF9FC2FF);
        }
    }

    private void loadThumb(final String url, final int gen) {
        new Thread(() -> {
            try {
                HttpUtil.FetchResult r = HttpUtil.get(url, HttpUtil.UA_MOBILE);
                final Bitmap bm = decodeSampled(r.body);
                if (bm == null) return;
                h.post(() -> {
                    if (panel == null || gen != probeGen) return;
                    ImageView iv = panel.findViewById(R.id.ivThumb);
                    if (iv != null) {
                        iv.setVisibility(View.VISIBLE);
                        iv.setImageBitmap(bm);
                    }
                });
            } catch (Exception ignored) {}
        }).start();
    }

    private Bitmap decodeSampled(byte[] data) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        int sample = 1;
        while (o.outWidth / (sample * 2) >= 720) sample *= 2;
        BitmapFactory.Options o2 = new BitmapFactory.Options();
        o2.inSampleSize = sample;
        return BitmapFactory.decodeByteArray(data, 0, data.length, o2);
    }

    /** v3.8: removes the panel without re-showing the bubble — the teardown
     * half of collapsePanel, safe to call from onDestroy (re-adding a view
     * while the service dies leaked the window on some devices). */
    private void teardownPanel() {
        probeGen++;
        selectedUrl = null;
        selectedRef = null;
        currentProbeUrl = null;
        if (panel != null) {
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            imm.hideSoftInputFromWindow(panel.getWindowToken(), 0);
            if (panel.getParent() != null) {
                try { wm.removeView(panel); } catch (Exception ignored) {}
            }
            panel = null;
        }
        panelOpen = false;
    }

    private void collapsePanel() {
        teardownPanel();
        showBubbleRoot();
    }

    // ================= Lifecycle =================

    private void hideEverything() {
        h.post(() -> {
            dismissQuickMenu();
            removeBubbleRoot();
            collapsePanel();
            stopForeground(true);
            stopSelf();
            Toast.makeText(this, getString(R.string.c_ovl_hidden), Toast.LENGTH_SHORT).show();
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_HIDE.equals(intent.getAction())) {
            hideEverything();
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_APPLY.equals(intent.getAction())) {
            readPrefs();
            applyLook();
            if (edgeMode == 0 && collapsed) uncollapse();
            if (root != null && root.getParent() != null) {
                try { wm.updateViewLayout(root, params); } catch (Exception ignored) {}
            }
            return START_STICKY;
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        try { unregisterReceiver(stateRx); } catch (Exception ignored) {}
        // v3.8: panel first, bubble second — and nothing is re-added here
        // (collapsePanel used to resurrect the bubble during teardown)
        try { teardownPanel(); } catch (Exception ignored) {}
        try { removeBubbleRoot(); } catch (Exception ignored) {}
        super.onDestroy();
    }
}
