package zs.videosaver;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

public class MainActivity extends Activity {

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(Loc.wrap(base));
    }

    private static final int[] ICONS = {R.drawable.ic_b1, R.drawable.ic_b2, R.drawable.ic_b3, R.drawable.ic_b4};
    private static final int[] BG_SEL = {R.drawable.bg_icon_selected, R.drawable.bg_icon_normal};

    private EditText etLink;
    // v6.7 trust layer fields live with their methods below
    private TextView tvStatus, tvOpacity, tvPlatHint;
    private android.widget.LinearLayout llHistory, histHeader;
    private TextView tvHistoryTitle, tvTicker;
    private ImageView[] iconViews = new ImageView[4];
    private SeekBar sbOpacity;
    private Switch swEdge;
    private SharedPreferences sp;
    private CyberBar dlBar;
    private TextView etaView;

    private class StateRx extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            String st = i.getStringExtra(DownloadService.EXTRA_STATE);
            String msg = i.getStringExtra(DownloadService.EXTRA_MSG);
            String uri = i.getStringExtra(DownloadService.EXTRA_URI);
            String plat = i.getStringExtra(DownloadService.EXTRA_PLAT);
            String src = i.getStringExtra(DownloadService.EXTRA_SRC_URL);
            String ph = i.getStringExtra(DownloadService.EXTRA_PHASH);
            String dupName = i.getStringExtra(DownloadService.EXTRA_DUPNAME);
            if ("done".equals(st)) {
                tvStatus.setText(getString(R.string.b_main_state_done, msg));
                tvStatus.setTextColor(0xFF34D399);
                dlBar.setVisibility(View.GONE);
                etaView.setVisibility(View.GONE);
                addHistory(msg, uri, plat, src, ph);
                if (dupName != null) {
                    toast(getString(R.string.c_dls_dedup_warn, dupName));
                }
                refreshStats();
            } else if ("fail".equals(st)) {
                tvStatus.setText(getString(R.string.b_main_state_fail, msg));
                tvStatus.setTextColor(0xFFF87171);
                dlBar.setVisibility(View.GONE);
                etaView.setVisibility(View.GONE);
            } else if ("progress".equals(st)) {
                // v5.1: live percent → the cyber bar; text without a number → comet mode
                java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("\\d+").matcher(msg == null ? "" : msg);
                if (m.find()) dlBar.setProgress(Integer.parseInt(m.group()));
                else dlBar.setIndeterminate(true);
                dlBar.setVisibility(View.VISIBLE);
                // v6.0 Aurora Core: REAL ETA seconds broadcast by the engine
                long eta = i.getLongExtra(DownloadService.EXTRA_ETA, -1);
                if (eta > 0 && eta < 3600) {
                    etaView.setText(getString(R.string.c_dls_eta, fmtEta(eta)));
                    etaView.setVisibility(View.VISIBLE);
                } else {
                    etaView.setVisibility(View.GONE);
                }
            } else {
                tvStatus.setText(msg);
                tvStatus.setTextColor(0xFF8FA3BF);
                etaView.setVisibility(View.GONE);
                if ("start".equals(st)) {
                    dlBar.setIndeterminate(true);
                    dlBar.setVisibility(View.VISIBLE);
                }
            }
        }
    }

    /** v6.0: "12 ث" / "3 د 20 ث" — short HUD countdown format. */
    private static String fmtEta(long sec) {
        if (sec < 60) return sec + " ث";
        return (sec / 60) + " د " + (sec % 60) + " ث";
    }

    private final StateRx stateRx = new StateRx();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        Night.apply(this); // v6.2 auto day/night background
        sp = getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE);
        // v5.1: one-shot HUD boot overlay (scanlines + glitch logotype)
        Neon.boot(this);

        etLink = findViewById(R.id.etLink);
        tvStatus = findViewById(R.id.tvStatus);
        tvOpacity = findViewById(R.id.tvOpacity);
        tvHistoryTitle = findViewById(R.id.tvHistoryTitle);
        llHistory = findViewById(R.id.llHistory);
        histHeader = findViewById(R.id.histHeader);
        // v5.0: date-range chips + export ride right under the history header
        try {
            android.view.ViewGroup hp = (android.view.ViewGroup) histHeader.getParent();
            hp.addView(buildDateChips(), hp.indexOfChild(histHeader) + 1);
        } catch (Exception ignored) {}
        tvPlatHint = findViewById(R.id.tvPlatHint);
        iconViews[0] = findViewById(R.id.ivIcon1);
        iconViews[1] = findViewById(R.id.ivIcon2);
        iconViews[2] = findViewById(R.id.ivIcon3);
        iconViews[3] = findViewById(R.id.ivIcon4);
        sbOpacity = findViewById(R.id.sbOpacity);
        swEdge = findViewById(R.id.swEdge);
        Button btnDownload = findViewById(R.id.btnDownload);
        Button btnPaste = findViewById(R.id.btnPaste);
        Button btnBubble = findViewById(R.id.btnBubble);
        Button btnStopBubble = findViewById(R.id.btnStopBubble);

        btnDownload.setOnClickListener(v -> startFromMain());
        // v7.0: Aurora Download Center (real engine states, §12)
        android.widget.TextView btnCenter = findViewById(R.id.btnCenter);
        if (btnCenter != null) btnCenter.setOnClickListener(v -> {
            Neon.haptic(v);
            Neon.go(this, new Intent(this, DownloadCenterActivity.class));
        });
        findViewById(R.id.btnAudio).setOnClickListener(v -> startAudioFromMain());
        findViewById(R.id.btnClearHist).setOnClickListener(v -> clearHistory());
        findViewById(R.id.btnSearchHist).setOnClickListener(v -> searchHistory());

        btnPaste.setOnClickListener(v -> pasteInto(etLink, false));

        // Aurora Orbit: the command core (inside the rings) and the dock core
        // reuse the exact same smart-paste flow as btnPaste — one action, three doors
        View orbitCore = findViewById(R.id.btnCore);
        orbitCore.setOnClickListener(v -> pasteInto(etLink, false));
        pressFX(orbitCore);
        // v5.1: the pinned dock is wired once — tab-style jumps with the neon
        // transition; the core keeps the smart-paste promise
        Neon.dock(this, -1, () -> pasteInto(etLink, false));
        // v5.1: live download bar right under the status line
        dlBar = new CyberBar(this);
        android.widget.LinearLayout.LayoutParams dlb = new android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(5));
        dlb.topMargin = dp(6);
        dlBar.setLayoutParams(dlb);
        dlBar.setVisibility(View.GONE);
        ((ViewGroup) tvStatus.getParent()).addView(dlBar,
                ((ViewGroup) tvStatus.getParent()).indexOfChild(tvStatus) + 1);
        // v6.0: live ETA line under the bar (real seconds from the engine)
        etaView = new TextView(this);
        etaView.setTextColor(Neon.CYAN);
        etaView.setTextSize(11);
        etaView.setTypeface(Typeface.MONOSPACE);
        etaView.setVisibility(View.GONE);
        android.widget.LinearLayout.LayoutParams elp = new android.widget.LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.topMargin = dp(4);
        etaView.setLayoutParams(elp);
        ((ViewGroup) dlBar.getParent()).addView(etaView,
                ((ViewGroup) dlBar.getParent()).indexOfChild(dlBar) + 1);
        // one-time soft entrance for the command zone (no looping animations)
        View orbitZone = findViewById(R.id.orbitZone);
        orbitZone.setAlpha(0f);
        orbitZone.animate().alpha(1f).setDuration(320).setStartDelay(60).start();

        // v3.0 tools bento
        findViewById(R.id.btnCopy).setOnClickListener(v -> {
            String u = LinkDetector.cleanUrl(etLink.getText().toString().trim());
            if (u == null || u.length() < 10) {
                toast(getString(R.string.b_main_no_link_copy));
                return;
            }
            etLink.setText(u);
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(android.content.ClipData.newPlainText("u", u));
                toast(getString(R.string.b_main_clean_copied));
            }
        });
        findViewById(R.id.btnOpenLast).setOnClickListener(v -> openLastFile());
        findViewById(R.id.btnEye).setOnClickListener(v -> {
            boolean show = histHeader.getVisibility() != View.VISIBLE
                    || tvHistoryTitleHidden();
            showHistory(show);
        });
        findViewById(R.id.btnShareApp).setOnClickListener(v -> {
            Intent s = new Intent(Intent.ACTION_SEND);
            s.setType("text/plain");
            s.putExtra(Intent.EXTRA_TEXT,
                    getString(R.string.b_main_share_text, LinkDetector.supportedList()));
            startActivity(Intent.createChooser(s, getString(R.string.b_main_share_app)));
        });
        // press-scale micro animation on the accent actions
        pressFX(findViewById(R.id.btnDownload));
        pressFX(btnBubble);
        Neon.press(findViewById(R.id.btnEye));

        // v3.3: live platform badge under the link field
        etLink.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                LinkDetector.Platform p = LinkDetector.detect(s.toString());
                if (p == LinkDetector.Platform.UNKNOWN) {
                    tvPlatHint.setVisibility(View.GONE);
                } else {
                    tvPlatHint.setVisibility(View.VISIBLE);
                    tvPlatHint.setText(getString(R.string.b_main_platform_badge,
                            LinkDetector.platformEmoji(p), LinkDetector.platformName(p)));
                }
            }
        });

        btnBubble.setOnClickListener(v -> enableBubble());
        btnStopBubble.setOnClickListener(v -> {
            if (OverlayService.running) {
                startService(new Intent(this, OverlayService.class).setAction(OverlayService.ACTION_HIDE));
                toast(getString(R.string.b_main_bubble_hidden));
            } else toast(getString(R.string.b_main_bubble_not_running));
        });

        for (int i = 0; i < 4; i++) {
            final int idx = i;
            iconViews[i].setOnClickListener(v -> {
                sp.edit().putInt("icon", idx).apply();
                refreshIconRow();
                applyToOverlay();
            });
        }

        sbOpacity.setMax(70);
        sbOpacity.setProgress(sp.getInt("opacity", 100) - 30);
        sbOpacity.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int val, boolean fromUser) {
                int pct = val + 30;
                tvOpacity.setText(getString(R.string.bubble_opacity_label) + ": " + pct + "%");
                if (fromUser) {
                    sp.edit().putInt("opacity", pct).apply();
                    applyToOverlay();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });

        swEdge.setOnCheckedChangeListener((b, checked) -> {
            sp.edit().putInt("edge", checked ? 1 : 0).apply();
            applyToOverlay();
        });

        Intent in = getIntent();
        // v5.1: dock-core on other screens jumps here and auto-runs smart paste
        if (in != null && "1".equals(in.getStringExtra("ny_go"))) {
            pasteInto(etLink, true);
        }
        if (in != null && Intent.ACTION_SEND.equals(in.getAction())) {
            String t = in.getStringExtra(Intent.EXTRA_TEXT);
            if (t != null && t.length() > 0) {
                etLink.setText(t.trim());
                startFromMain();
            }
        }

        // the version badge reads the real installed version (was stale static text)
        TextView tvVer = findViewById(R.id.tvVer);
        try {
            tvVer.setText("v" + UpdateChecker.installedVersionName(this) + " • Aurora Orbit");
        } catch (Exception ignored) {}

        // v6.6 rescue path: the updater button lives in Settings — when the
        // v6.5 crash took Settings down, stranded users could never reach it
        // again. The version badge now doubles as the update hotspot: a
        // 6-hour-throttled background check turns it into a one-tap
        // download + SHA-verify + install, straight from the main screen.
        final TextView verBadge = tvVer;
        autoUpdateCheck(verBadge);

        requestNeededPermissions();
        IntentFilter f = new IntentFilter(DownloadService.ACTION_STATE);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(stateRx, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(stateRx, f);
        Neon.applySecure(this);
        onCreateTail();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshIconRow();
        int pct = sp.getInt("opacity", 100);
        sbOpacity.setProgress(Math.max(0, Math.min(70, pct - 30)));
        tvOpacity.setText(getString(R.string.bubble_opacity_label) + ": " + pct + "%");
        swEdge.setChecked(sp.getInt("edge", 1) == 1);
        refreshHistory();
        autoPaste();
        applyTheme();
        refreshStats();
        refreshTicker();
        Night.apply(this); // v6.4: everything dynamic re-inked in day mode
        Neon.applySecure(this);
        maybeCaptureClipboard();
    }

    /** v5.1: the HUD status ticker — marquee line under the identity bar. */
    private void refreshTicker() {
        if (tvTicker == null) {
            ViewGroup idBar = (ViewGroup) findViewById(R.id.tvVer).getParent();
            tvTicker = new TextView(this);
            tvTicker.setTextColor(Neon.DIM);
            tvTicker.setTextSize(9);
            tvTicker.setTypeface(Typeface.MONOSPACE);
            tvTicker.setLetterSpacing(0.14f);
            tvTicker.setSingleLine(true);
            tvTicker.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
            tvTicker.setMarqueeRepeatLimit(-1);
            tvTicker.setSelected(true);
            android.widget.LinearLayout.LayoutParams tlp =
                    new android.widget.LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.topMargin = dp(6);
            idBar.addView(tvTicker, tlp);
        }
        String ver = "";
        try { ver = UpdateChecker.installedVersionName(this); } catch (Exception ignored) {}
        tvTicker.setText(getString(R.string.d_ny_ticker,
                (int) sp.getLong("total_dl", 0),
                getString(OverlayService.running ? R.string.d_ny_on : R.string.d_ny_off),
                ver));
    }

    /** Theme color from settings tints the bubble CTA (v3.0 accents) — the
     * download CTA keeps its fixed Aurora gradient in the Orbit redesign. */
    private void applyTheme() {
        int theme = sp.getInt("theme", 0);
        theme = Math.max(0, Math.min(SettingsActivity.THEME_COLORS.length - 1, theme));
        int color = SettingsActivity.THEME_COLORS[theme];
        android.content.res.ColorStateList tint = android.content.res.ColorStateList.valueOf(color);
        View bb = findViewById(R.id.btnBubble);
        if (bb != null) bb.setBackgroundTintList(tint);
    }

    /** Grabs a supported link straight from the clipboard on app open. */
    private void autoPaste() {
        if (etLink.getText().toString().trim().length() > 0) return;
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null
                    || cm.getPrimaryClip().getItemCount() == 0) return;
            CharSequence t = cm.getPrimaryClip().getItemAt(0).getText();
            if (t == null || t.length() < 12) return;
            String u = t.toString().trim();
            if (LinkDetector.detect(u) == LinkDetector.Platform.UNKNOWN) return;
            etLink.setText(u);
            etLink.setSelection(u.length());
            tvStatus.setText(getString(R.string.b_main_clipboard_found));
        } catch (Exception ignored) {}
    }

    // ---- download history (clickable, platform-tagged, size configurable) ----

    private String platEmoji(String plat) {
        if (plat == null || plat.length() == 0) return "•";
        for (LinkDetector.Platform p : LinkDetector.Platform.values()) {
            if (p.name().equals(plat)) return LinkDetector.platformEmoji(p);
        }
        return "•";
    }

    private void addHistory(String msg, String uri, String plat, String srcUrl, String phash) {
        try {
            org.json.JSONArray old = new org.json.JSONArray(sp.getString("history", "[]"));
            int max = sp.getInt("hist_max", 1) == 0 ? 10 : sp.getInt("hist_max", 1) == 1 ? 25 : 50;
            org.json.JSONArray out = new org.json.JSONArray();
            org.json.JSONObject e = new org.json.JSONObject();
            e.put("msg", msg);
            e.put("uri", uri == null ? "" : uri);
            e.put("plat", plat == null ? "" : plat);
            e.put("url", srcUrl == null ? "" : srcUrl); // v3.5: re-download needs the source
            if (phash != null && phash.length() > 0) e.put("ph", phash); // v6.5 dedup fingerprint
            e.put("ts", System.currentTimeMillis());
            out.put(e);
            for (int i = 0; i < old.length() && i < max - 1; i++) {
                org.json.JSONObject o = old.optJSONObject(i);
                if (o != null) out.put(o);
            }
            sp.edit().putString("history", out.toString()).apply();
            refreshHistory();
        } catch (Exception ignored) {}
    }

    private boolean tvHistoryTitleHidden() {
        return tvHistoryTitle == null || tvHistoryTitle.getVisibility() != View.VISIBLE;
    }

    private void showHistory(boolean show) {
        if (show) {
            refreshHistory();
            // v6.1: fluid accordion entrance instead of a hard pop-in
            if (llHistory.getVisibility() == View.VISIBLE) Neon.expand(llHistory, true, true);
        } else {
            histHeader.setVisibility(View.GONE);
            Neon.expand(llHistory, false, true);
            toast(getString(R.string.b_main_hist_hidden));
        }
    }

    private void openLastFile() {
        try {
            org.json.JSONArray arr = new org.json.JSONArray(sp.getString("history", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject e = arr.optJSONObject(i);
                String u = e == null ? "" : e.optString("uri", "");
                if (u.startsWith("content") || u.startsWith("file")) {
                    Uri target = Uri.parse(u);
                    Intent open = new Intent(Intent.ACTION_VIEW);
                    open.setDataAndType(target, guessMime(u));
                    open.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(open);
                    return;
                }
            }
            toast(getString(R.string.b_main_no_saved_files));
        } catch (Exception ex) {
            toast(getString(R.string.b_main_open_failed));
        }
    }

    /** Live counters for the stats bento — persisted across sessions. */
    private void refreshStats() {
        TextView dl = findViewById(R.id.tvStatDl);
        TextView mb = findViewById(R.id.tvStatMb);
        long n = sp.getLong("total_dl", 0);
        long b = sp.getLong("total_bytes", 0);
        dl.setText(String.valueOf(n));
        mb.setText(b >= 1073741824L
                ? String.format(java.util.Locale.US, "%.1f GB", b / 1073741824.0)
                : String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0));
        // tiny bounce when the numbers move
        dl.animate().scaleX(1.15f).scaleY(1.15f).setDuration(120)
                .withEndAction(() -> dl.animate().scaleX(1f).scaleY(1f).setDuration(120).start()).start();
    }

    /** Press micro-animation: shrink on touch, restore on release. */
    private void pressFX(View v) {
        if (v == null) return;
        v.setOnTouchListener((vv, ev) -> {
            switch (ev.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    vv.animate().scaleX(0.96f).scaleY(0.96f).setDuration(70).start();
                    break;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    vv.animate().scaleX(1f).scaleY(1f).setDuration(110).start();
                    break;
            }
            return false; // let the click handler run
        });
    }

    /**
     * v3.5 history rows: tap opens the file, long-press shares that exact
     * file, ↻ re-downloads from the source link, ✕ deletes the entry, 🔎
     * filters by text and the "مسح" chip wipes the whole log (files stay on
     * disk).
     */
    private String histFilter = "";
    /** v6.1: main screen keeps a compact preview (HIST_PREVIEW rows); the full log
     *  expands in place through the footer chip — no vertical wall of rows. */
    private boolean histExpanded = false;
    private static final int HIST_PREVIEW = 3;
    /** v5.0 date range: 0 = all, 1 = today, 2 = this week, 3 = this month (30d). */
    private int histDate = 0;
    private TextView[] dateChips = new TextView[4];

    /** v5.0: [الكل|اليوم|أسبوع|شهر] filter chips + 📤 export, one row. */
    private View buildDateChips() {
        android.widget.LinearLayout row = new android.widget.LinearLayout(this);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(6), 0, dp(2));
        String[] labels = {getString(R.string.b_main_chip_all), getString(R.string.b_main_chip_today),
                getString(R.string.b_main_chip_week), getString(R.string.b_main_chip_month)};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView chip = new TextView(this);
            chip.setText(labels[i]);
            chip.setTextSize(11.5f);
            chip.setPadding(dp(10), dp(4), dp(10), dp(4));
            android.widget.LinearLayout.LayoutParams clp =
                    new android.widget.LinearLayout.LayoutParams(
                            android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                            android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) clp.leftMargin = dp(6);
            chip.setLayoutParams(clp);
            chip.setOnClickListener(v -> {
                histDate = idx;
                styleDateChips();
                refreshHistory();
            });
            dateChips[i] = chip;
            row.addView(chip);
        }
        styleDateChips();
        TextView spacer = new TextView(this);
        spacer.setLayoutParams(new android.widget.LinearLayout.LayoutParams(0, 1, 1f));
        row.addView(spacer);
        TextView ex = new TextView(this);
        ex.setText(getString(R.string.b_main_export_chip));
        ex.setTextSize(11.5f);
        ex.setTextColor(0xFF9FC2FF);
        ex.setPadding(dp(8), dp(4), dp(8), dp(4));
        ex.setOnClickListener(v -> exportHistory());
        row.addView(ex);
        return row;
    }

    private void styleDateChips() {
        for (int i = 0; i < dateChips.length; i++) {
            if (dateChips[i] == null) continue;
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(999));
            if (i == histDate) {
                g.setColor(0x552563EB);
                g.setStroke(dp(1), 0xFF2563EB);
                dateChips[i].setTextColor(0xFFBFD3FF);
            } else {
                g.setColor(0x22071022);
                g.setStroke(dp(1), 0x2F96B4FF);
                dateChips[i].setTextColor(0xFF8FA3BF);
            }
            dateChips[i].setBackground(g);
        }
    }

    /** v5.0: dumps the history log (with dates + links) into a text file in
     *  Downloads/VideoSaver — shareable/back-up-able without any SAF dance. */
    private void exportHistory() {
        try {
            org.json.JSONArray arr = new org.json.JSONArray(sp.getString("history", "[]"));
            if (arr.length() == 0) {
                toast(getString(R.string.b_main_export_empty));
                return;
            }
            java.text.SimpleDateFormat df = new java.text.SimpleDateFormat(
                    "yyyy-MM-dd HH:mm", java.util.Locale.getDefault());
            StringBuilder sb = new StringBuilder();
            sb.append(getString(R.string.b_main_export_file_title, arr.length())).append("\n");
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject e = arr.optJSONObject(i);
                if (e == null) continue;
                sb.append(df.format(new java.util.Date(e.optLong("ts"))))
                        .append(" | ").append(e.optString("plat", "")).append(" | ")
                        .append(e.optString("msg", ""));
                String u = e.optString("url", "");
                if (u.startsWith("http")) sb.append(" | ").append(u);
                sb.append("\n");
            }
            byte[] data = sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            String name = "boooo_history_"
                    + new java.text.SimpleDateFormat("yyyyMMdd_HHmm", java.util.Locale.US)
                            .format(new java.util.Date()) + ".txt";
            Uri saved = null;
            if (Build.VERSION.SDK_INT >= 29) {
                android.content.ContentValues cv = new android.content.ContentValues();
                cv.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name);
                cv.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain");
                cv.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/VideoSaver");
                cv.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1);
                Uri uri = getContentResolver().insert(
                        android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    java.io.OutputStream os = getContentResolver().openOutputStream(uri);
                    os.write(data);
                    os.close();
                    cv.clear();
                    cv.put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0);
                    getContentResolver().update(uri, cv, null, null);
                    saved = uri;
                }
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), "VideoSaver");
                if (!dir.exists()) dir.mkdirs();
                File f = new File(dir, name);
                java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
                fo.write(data);
                fo.close();
                saved = Uri.fromFile(f);
            }
            toast(saved != null ? getString(R.string.b_main_export_done)
                    : getString(R.string.b_main_export_failed));
        } catch (Exception ex) {
            toast(getString(R.string.b_main_export_failed));
        }
    }

    private void refreshHistory() {
        try {
            org.json.JSONArray arr = new org.json.JSONArray(sp.getString("history", "[]"));
            llHistory.removeAllViews();
            int vis = 0;   // rows actually rendered now
            int total = 0; // entries matching the filters (drives the footer chip)
            java.text.SimpleDateFormat df = new java.text.SimpleDateFormat(
                    "HH:mm dd/MM", java.util.Locale.getDefault());
            String f = histFilter.toLowerCase();
            // v5.0 date-range cutoff combined with the text filter
            long cutoff = histDate == 0 ? 0
                    : System.currentTimeMillis()
                            - (histDate == 1 ? 1 : histDate == 2 ? 7 : 30) * 86_400_000L;
            for (int i = 0; i < arr.length(); i++) {
                final org.json.JSONObject e = arr.optJSONObject(i);
                if (e == null) continue;
                String hay = (e.optString("msg", "") + " " + e.optString("url", "")
                        + " " + e.optString("plat", "")).toLowerCase();
                if (f.length() > 0 && !hay.contains(f)) continue;
                if (e.optLong("ts", 0) < cutoff) continue;
                total++;
                // v6.1 compact preview: count the rest, build only the first rows
                if (!histExpanded && total > HIST_PREVIEW) continue;
                vis++;
                final Uri target = Uri.parse(e.optString("uri", ""));
                boolean openable = target.toString().startsWith("content")
                        || target.toString().startsWith("file");
                final String srcUrl = e.optString("url", "");
                android.widget.LinearLayout row = new android.widget.LinearLayout(this);
                row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                row.setBackgroundResource(R.drawable.bg_glass_v4);
                row.setPadding(dp(12), dp(8), dp(8), dp(8));
                android.widget.LinearLayout.LayoutParams rlp =
                        new android.widget.LinearLayout.LayoutParams(
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
                if (vis > 1) rlp.topMargin = dp(6);
                row.setLayoutParams(rlp);

                TextView main = new TextView(this);
                main.setLayoutParams(new android.widget.LinearLayout.LayoutParams(
                        0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                main.setTextSize(12f);
                main.setTextColor(0xFFDCE7F5);
                String line = platEmoji(e.optString("plat", "")) + " "
                        + df.format(new java.util.Date(e.optLong("ts")))
                        + " — " + e.optString("msg", "");
                main.setText(line);
                main.setMaxLines(1);
                main.setEllipsize(android.text.TextUtils.TruncateAt.END);
                if (openable) {
                    main.setOnClickListener(v -> {
                        try {
                            String gm = guessMime(target.toString());
                            // v6.2: video & audio open in the built-in player
                            if (gm.startsWith("video") || gm.startsWith("audio")) {
                                startActivity(new Intent(this, PlayerActivity.class)
                                        .putExtra("uri", target.toString())
                                        .putExtra("mime", gm)
                                        .putExtra("title", e.optString("msg", "")));
                                return;
                            }
                            Intent open = new Intent(Intent.ACTION_VIEW);
                            open.setDataAndType(target, gm);
                            open.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                                    | Intent.FLAG_ACTIVITY_NEW_TASK);
                            startActivity(open);
                        } catch (Exception ex) {
                            toast(getString(R.string.b_main_open_failed));
                        }
                    });
                    main.setOnLongClickListener(v -> {
                        try {
                            Intent share = new Intent(Intent.ACTION_SEND);
                            share.setType(guessMime(target.toString()));
                            share.putExtra(Intent.EXTRA_STREAM, target);
                            share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                            startActivity(Intent.createChooser(share, getString(R.string.b_main_share_file)));
                        } catch (Exception ex) {
                            toast(getString(R.string.b_main_share_open_failed));
                        }
                        return true;
                    });
                }
                row.addView(main);

                // v3.5: ↻ re-download from the stored source link
                if (srcUrl != null && srcUrl.startsWith("http")) {
                    TextView redl = new TextView(this);
                    android.widget.LinearLayout.LayoutParams rlp2 =
                            new android.widget.LinearLayout.LayoutParams(
                                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
                    rlp2.leftMargin = dp(6);
                    redl.setLayoutParams(rlp2);
                    redl.setText("↻");
                    redl.setTextSize(14);
                    redl.setTextColor(0xFF9FC2FF);
                    redl.setPadding(dp(6), dp(4), dp(6), dp(4));
                    redl.setOnClickListener(v -> {
                        Intent di = new Intent(this, DownloadService.class)
                                .putExtra(DownloadService.EXTRA_URL, srcUrl);
                        if (Build.VERSION.SDK_INT >= 26) startForegroundService(di);
                        else startService(di);
                        toast(getString(R.string.b_main_redownload_started));
                    });
                    row.addView(redl);
                }

                TextView del = new TextView(this);
                android.widget.LinearLayout.LayoutParams dlp =
                        new android.widget.LinearLayout.LayoutParams(
                                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
                dlp.leftMargin = dp(4);
                del.setLayoutParams(dlp);
                del.setText("✕");
                del.setTextSize(13);
                del.setTextColor(0xFFF87171);
                del.setPadding(dp(6), dp(4), dp(6), dp(4));
                del.setOnClickListener(v -> {
                    deleteHistory(e.optLong("ts", 0));
                    toast(getString(R.string.b_main_hist_entry_deleted));
                });
                row.addView(del);
                Neon.press(main);
                llHistory.addView(row);
            }
            // v6.1: footer chip — the full log expands on demand instead of
            // stretching the main screen vertically
            if (total > HIST_PREVIEW) {
                TextView foot = new TextView(this);
                foot.setBackgroundResource(R.drawable.bg_chip_v4);
                foot.setPadding(dp(14), dp(7), dp(14), dp(7));
                foot.setTextColor(0xFF9FC2FF);
                foot.setTextSize(11f);
                foot.setTypeface(null, android.graphics.Typeface.BOLD);
                foot.setGravity(android.view.Gravity.CENTER);
                android.widget.LinearLayout.LayoutParams flp =
                        new android.widget.LinearLayout.LayoutParams(
                                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
                flp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
                flp.topMargin = dp(8);
                foot.setLayoutParams(flp);
                foot.setText(histExpanded
                        ? getString(R.string.b_lay_hist_less)
                        : getString(R.string.b_lay_hist_more, total));
                foot.setOnClickListener(v -> {
                    histExpanded = !histExpanded;
                    refreshHistory();
                });
                Neon.press(foot);
                llHistory.addView(foot);
            }
            if (total == 0) {
                histHeader.setVisibility(View.GONE);
                // v5.1: a brand-new user gets the animated radar instead of nothing
                boolean virgin = sp.getLong("total_dl", 0) == 0 && f.length() == 0 && histDate == 0;
                if (virgin) {
                    llHistory.setVisibility(View.VISIBLE);
                    android.widget.LinearLayout emptyBox = new android.widget.LinearLayout(this);
                    emptyBox.setOrientation(android.widget.LinearLayout.VERTICAL);
                    emptyBox.setGravity(android.view.Gravity.CENTER);
                    emptyBox.setPadding(0, dp(28), 0, dp(28));
                    RadarView rv = new RadarView(this);
                    android.widget.LinearLayout.LayoutParams rvp =
                            new android.widget.LinearLayout.LayoutParams(dp(116), dp(116));
                    rvp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
                    rv.setLayoutParams(rvp);
                    emptyBox.addView(rv);
                    TextView et = new TextView(this);
                    et.setText(getString(R.string.d_ny_empty_hist));
                    et.setTextColor(Neon.DIM);
                    et.setTextSize(12);
                    et.setGravity(android.view.Gravity.CENTER);
                    et.setPadding(0, dp(12), 0, 0);
                    emptyBox.addView(et);
                    llHistory.addView(emptyBox);
                    Neon.stagger(llHistory);
                } else {
                    llHistory.setVisibility(View.GONE);
                }
                return;
            }
            histHeader.setVisibility(View.VISIBLE);
            llHistory.setVisibility(View.VISIBLE);
            Neon.stagger(llHistory);
        } catch (Exception ignored) {}
        Night.apply(this); // v6.4: re-ink rows built after the boot pass
    }

    private String guessMime(String s) {
        s = s.toLowerCase();
        if (s.contains(".jpg") || s.contains(".jpeg")) return "image/jpeg";
        if (s.contains(".png")) return "image/png";
        if (s.contains(".webp")) return "image/webp";
        if (s.contains(".gif")) return "image/gif";
        if (s.contains(".m4a")) return "audio/mp4";
        if (s.contains(".mp3")) return "audio/mpeg";
        return "video/mp4";
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** Removes one history entry by timestamp — the file itself stays on disk. */
    private void deleteHistory(long ts) {
        try {
            org.json.JSONArray arr = new org.json.JSONArray(sp.getString("history", "[]"));
            org.json.JSONArray out = new org.json.JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject e = arr.optJSONObject(i);
                if (e == null || e.optLong("ts", 0) == ts) continue;
                out.put(e);
            }
            sp.edit().putString("history", out.toString()).apply();
            refreshHistory();
        } catch (Exception ignored) {}
    }

    private void clearHistory() {
        sp.edit().putString("history", "[]").apply();
        histFilter = "";
        refreshHistory();
        toast(getString(R.string.b_main_hist_cleared));
    }

    /** v3.5: 🔎 filters history rows by any word in the message or link. */
    private void searchHistory() {
        android.widget.EditText in = new android.widget.EditText(this);
        in.setHint(getString(R.string.b_main_search_hint));
        in.setTextColor(0xFFDCE7F5);
        in.setHintTextColor(0xFF5A6B85);
        in.setText(histFilter);
        in.setSelection(in.getText().length());
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(8), dp(18), dp(4));
        box.addView(in);
        new android.app.AlertDialog.Builder(this)
                .setTitle(getString(R.string.b_main_search_title))
                .setView(box)
                .setPositiveButton(getString(R.string.b_main_search_ok), (d, w) -> {
                    histFilter = in.getText().toString().trim();
                    refreshHistory();
                    toast(histFilter.length() == 0
                            ? getString(R.string.b_main_filter_all)
                            : getString(R.string.b_main_filter_applied, histFilter));
                })
                .setNegativeButton(getString(R.string.b_main_cancel), null)
                .show();
    }

    private void refreshIconRow() {
        int sel = sp.getInt("icon", 0);
        for (int i = 0; i < 4; i++) {
            iconViews[i].setBackgroundResource(i == sel ? BG_SEL[0] : BG_SEL[1]);
        }
    }

    private void applyToOverlay() {
        if (OverlayService.running) {
            startService(new Intent(this, OverlayService.class).setAction(OverlayService.ACTION_APPLY));
        }
    }

    private void pasteInto(EditText et, boolean start) {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null
                && cm.getPrimaryClip().getItemCount() > 0) {
            CharSequence t = cm.getPrimaryClip().getItemAt(0).getText();
            if (t != null && t.length() > 0) {
                String clean = LinkDetector.cleanUrl(t.toString().trim());
                et.setText(clean);
                et.setSelection(et.getText().length());
                toast(getString(R.string.b_main_paste_done));
                if (start) startFromMain();
                return;
            }
        }
        toast(getString(R.string.b_main_clipboard_empty));
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && "1".equals(intent.getStringExtra("ny_go"))) {
            pasteInto(etLink, true);
            return;
        }
        if (intent != null && Intent.ACTION_SEND.equals(intent.getAction())) {
            String t = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (t != null && t.length() > 0) {
                etLink.setText(t.trim());
                startFromMain();
            }
        }
    }

    // ================= v6.7: trust & privacy layer =================

    private long lastBack = 0L;
    private static volatile boolean sessionUnlocked = false;
    private static boolean healthAsked = false;

    /** Cold-start tail of the trust layer (once, from onCreate). */
    private void onCreateTail() {
        Neon.applySecure(this);
        handleSendIntent(getIntent());
        maybePermissionHealth();
        if (lockNeeded()) showLock();
        else { sessionUnlocked = true; maybeShowWelcome(); maybeShowWhatsNew(); }
    }

    /** v6.7: accidental-exit guard — double back leaves the app. */
    @Override
    public void onBackPressed() {
        long now = System.currentTimeMillis();
        if (now - lastBack < 2200L) { super.onBackPressed(); return; }
        lastBack = now;
        Neon.haptic(getWindow().getDecorView());
        toast(getString(R.string.b_main_exit_hint));
    }

    /** v6.7: cold-start path for links shared from other apps. */
    private void handleSendIntent(Intent in) {
        try {
            if (in == null || !Intent.ACTION_SEND.equals(in.getAction())) return;
            String t = in.getStringExtra(Intent.EXTRA_TEXT);
            if (t == null || t.trim().length() == 0) return;
            etLink.setText(t.trim());
            toast(getString(R.string.b_main_share_in));
            startFromMain();
        } catch (Exception ignored) {}
    }

    /** v6.7: clipboard watcher — offer one-tap analysis of a fresh link. */
    private void maybeCaptureClipboard() {
        try {
            if (sp.getInt("clip_watch", 1) == 0) return;
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return;
            android.content.ClipDescription cd = cm.getPrimaryClipDescription();
            if (cd == null || !cd.hasMimeType("text/*")) return;
            android.content.ClipData data = cm.getPrimaryClip();
            if (data == null || data.getItemCount() == 0) return;
            CharSequence cs = data.getItemAt(0).getText();
            if (cs == null) return;
            String raw = cs.toString().trim();
            if (raw.length() == 0 || raw.length() > 500) return;
            String url = LinkDetector.cleanUrl(raw);
            if (LinkDetector.detect(url) == LinkDetector.Platform.UNKNOWN) return;
            String last = sp.getString("clip_last", "");
            if (url.equals(last) || url.equals(LinkDetector.cleanUrl(
                    etLink.getText().toString().trim()))) return;
            sp.edit().putString("clip_last", url).apply();
            new android.app.AlertDialog.Builder(this)
                    .setTitle(getString(R.string.b_main_clip_title))
                    .setMessage(getString(R.string.b_main_clip_body,
                            LinkDetector.platformName(LinkDetector.detect(url))))
                    .setPositiveButton(getString(R.string.b_main_clip_go), (d, w) -> {
                        etLink.setText(url);
                        startFromMain();
                    })
                    .setNegativeButton(getString(R.string.b_main_clip_no), null)
                    .show();
        } catch (Exception ignored) {}
    }

    private boolean lockNeeded() {
        return sp.getString("pin_hash", "").length() > 0 && !sessionUnlocked;
    }

    /** v6.7: PIN gate — nothing of the app is reachable until it passes. */
    private void showLock() {
        final android.widget.EditText in = new android.widget.EditText(this);
        in.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        in.setHint(getString(R.string.b_main_locked_hint));
        in.setMaxLines(1);
        android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setPadding(Neon.dp(this, 24), Neon.dp(this, 12), Neon.dp(this, 24), 0);
        box.addView(in, new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
        new android.app.AlertDialog.Builder(this)
                .setTitle(getString(R.string.b_main_locked_title))
                .setMessage(getString(R.string.b_main_locked_msg))
                .setView(box)
                .setCancelable(false)
                .setPositiveButton(getString(R.string.b_main_locked_ok), (d, w) -> {
                    if (Neon.sha256Hex(in.getText().toString().trim())
                            .equals(sp.getString("pin_hash", ""))) {
                        sessionUnlocked = true;
                        maybeShowWelcome();
                        maybeShowWhatsNew();
                    } else {
                        toast(getString(R.string.b_main_locked_wrong));
                        finish();
                    }
                })
                .setNegativeButton(getString(R.string.b_main_locked_exit),
                        (d, w) -> finish())
                .show();
    }

    /** v6.7: first-run welcome — what it does + the privacy promise. */
    private void maybeShowWelcome() {
        if (sp.getInt("welcomed", 0) == 1) return;
        sp.edit().putInt("welcomed", 1).apply();
        new android.app.AlertDialog.Builder(this)
                .setTitle(getString(R.string.b_main_welcome_title))
                .setMessage(getString(R.string.b_main_welcome_body))
                .setPositiveButton(getString(R.string.b_main_welcome_ok), null)
                .show();
    }

    /** v6.7: what's-new dialog — once per installed build. */
    private void maybeShowWhatsNew() {
        int code = 0;
        try { code = UpdateChecker.installedVersionCode(this); }
        catch (Exception ignored) {}
        if (code <= 0 || sp.getInt("seen_build", 0) >= code) return;
        sp.edit().putInt("seen_build", code).apply();
        new android.app.AlertDialog.Builder(this)
                .setTitle(getString(R.string.b_main_wn_title))
                .setMessage(getString(R.string.c_whats_new_body))
                .setPositiveButton(getString(R.string.b_main_wn_ok), null)
                .show();
    }

    /** v6.7: permission health — one honest line instead of silent breakage. */
    private void maybePermissionHealth() {
        boolean ok;
        if (Build.VERSION.SDK_INT >= 33) {
            ok = checkSelfPermission(android.Manifest.permission.READ_MEDIA_IMAGES)
                    == PackageManager.PERMISSION_GRANTED
                    && checkSelfPermission(android.Manifest.permission.READ_MEDIA_VIDEO)
                    == PackageManager.PERMISSION_GRANTED;
        } else {
            ok = checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED;
        }
        if (ok || healthAsked) return;
        healthAsked = true;
        new android.app.AlertDialog.Builder(this)
                .setTitle(getString(R.string.b_main_perm_title))
                .setMessage(getString(R.string.b_main_perm_body))
                .setNegativeButton(getString(R.string.b_main_perm_later), null)
                .setPositiveButton(getString(R.string.b_main_perm_fix),
                        (d, w) -> requestNeededPermissions())
                .show();
    }

    private void startFromMain() {
        String raw = etLink.getText().toString().trim();
        if (raw.length() == 0) {
            toast(getString(R.string.b_main_paste_first));
            return;
        }
        // v3.4 batch mode: every link inside the pasted text gets queued
        java.util.List<String> urls = LinkDetector.allUrls(raw);
        int started = 0, unsupported = 0;
        for (String u : urls) {
            if (LinkDetector.detect(u) == LinkDetector.Platform.UNKNOWN) { unsupported++; continue; }
            if (!u.equals(raw)) etLink.setText(u);
            Intent i = new Intent(this, DownloadService.class)
                    .putExtra(DownloadService.EXTRA_URL, u)
                    .putExtra(DownloadService.EXTRA_PRIO, 1);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
            started++;
        }
        if (started == 0) {
            toast(getString(R.string.b_main_supported_list, LinkDetector.supportedList()));
            return;
        }
        tvStatus.setText(started == 1
                ? getString(R.string.b_main_dl_started_from,
                        LinkDetector.platformName(LinkDetector.detect(urls.get(0))))
                : getString(R.string.b_main_batch_queued, started));
        if (unsupported > 0) toast(getString(R.string.b_main_unsupported_skipped, unsupported));
        etLink.setText("");
        tvPlatHint.setVisibility(View.GONE);
    }

    /** v3.3: audio-only download — the post's own sound track as MP3/M4A. */
    private void startAudioFromMain() {
        String raw = etLink.getText().toString().trim();
        if (raw.length() == 0) {
            toast(getString(R.string.b_main_paste_first));
            return;
        }
        String url = LinkDetector.cleanUrl(raw);
        LinkDetector.Platform p = LinkDetector.detect(url);
        if (p == LinkDetector.Platform.UNKNOWN) {
            toast(getString(R.string.b_main_supported_list, LinkDetector.supportedList()));
            return;
        }
        tvStatus.setText(getString(R.string.b_main_audio_extracting, LinkDetector.platformName(p)));
        Intent i = new Intent(this, DownloadService.class)
                .putExtra(DownloadService.EXTRA_URL, url)
                .putExtra(DownloadService.EXTRA_AUDIO, 1)
                .putExtra(DownloadService.EXTRA_PRIO, 1);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
        etLink.setText("");
        tvPlatHint.setVisibility(View.GONE);
    }

    private void enableBubble() {
        if (!Settings.canDrawOverlays(this)) {
            toast(getString(R.string.b_main_overlay_perm_needed));
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } else {
            Intent i = new Intent(this, OverlayService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
            toast(getString(R.string.b_main_bubble_shown));
        }
    }

    private void requestNeededPermissions() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 11);
        }
        if (Build.VERSION.SDK_INT < 29
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 12);
        }
    }

    // ================= v6.6 update rescue path =================

    private volatile boolean updBusy = false;

    /** Throttled background check; flips the badge into an install button. */
    private void autoUpdateCheck(final TextView badge) {
        try {
            long last = sp.getLong("upd_auto_last", 0);
            if (System.currentTimeMillis() - last < 6 * 3600_000L) return;
            new Thread(() -> {
                try {
                    UpdateChecker.ManifestInfo m = UpdateChecker.check(this);
                    sp.edit().putLong("upd_auto_last", System.currentTimeMillis()).apply();
                    int installed = UpdateChecker.installedVersionCode(this);
                    if (m == null || m.versionCode <= installed) return;
                    runOnUiThread(() -> offerUpdate(badge, m));
                } catch (Exception ignored) {}
            }, "boooo-auto-upd").start();
        } catch (Exception ignored) {}
    }

    /** Badge becomes the offer: text, color and the confirm dialog. */
    private void offerUpdate(final TextView badge, final UpdateChecker.ManifestInfo m) {
        if (updBusy) return;
        badge.setText(getString(R.string.b_main_upd_available, m.versionName));
        badge.setTextColor(0xFF8FE8C2);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                .setTitle(getString(R.string.b_main_upd_title, m.versionName))
                .setMessage(getString(R.string.b_main_upd_body, m.versionName,
                        String.valueOf(m.versionCode)))
                .setNegativeButton(getString(R.string.b_main_upd_later), null)
                .setPositiveButton(getString(R.string.b_main_upd_go),
                        (d, w) -> runUpdate(badge, m))
                .show());
        toast(getString(R.string.b_main_upd_toast, m.versionName));
    }

    /** Same contract as the Settings updater: download → SHA-256 → install. */
    private void runUpdate(final TextView badge, final UpdateChecker.ManifestInfo m) {
        if (updBusy) return;
        updBusy = true;
        badge.setTextColor(0xFF9FC2FF);
        final File dst = new File(UpdateChecker.updateDir(this),
                "boooo-update-" + m.versionCode + ".apk");
        new Thread(() -> {
            try {
                UpdateChecker.download(this, dst, m.apkUrl, (done, total) -> {
                    final String s = total > 0
                            ? getString(R.string.b_main_upd_prog,
                                    (int) (done * 100 / total))
                            : getString(R.string.b_main_upd_prog_mb,
                                    (int) (done / 1048576.0));
                    runOnUiThread(() -> badge.setText(s));
                });
                boolean ok = false;
                try { ok = UpdateChecker.shaMatches(dst, m.sha256); }
                catch (Exception ignored) {}
                final boolean fok = ok;
                runOnUiThread(() -> {
                    updBusy = false;
                    if (!fok) {
                        dst.delete();
                        badge.setText(getString(R.string.b_main_upd_fail));
                        toast(getString(R.string.b_main_upd_fail));
                        return;
                    }
                    toast(getString(R.string.b_main_upd_ready));
                    if (UpdateChecker.canInstall(this)) {
                        UpdateChecker.install(this, dst);
                    } else {
                        UpdateChecker.openInstallPermissionSettings(this);
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    updBusy = false;
                    badge.setText(getString(R.string.b_main_upd_fail));
                    toast(e.getMessage() == null
                            ? getString(R.string.b_main_upd_fail) : e.getMessage());
                });
            }
        }, "boooo-upd-dl").start();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onDestroy() {
        try { unregisterReceiver(stateRx); } catch (Exception ignored) {}
        super.onDestroy();
    }
}
