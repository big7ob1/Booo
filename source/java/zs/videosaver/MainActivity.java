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
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final int[] ICONS = {R.drawable.ic_b1, R.drawable.ic_b2, R.drawable.ic_b3, R.drawable.ic_b4};
    private static final int[] BG_SEL = {R.drawable.bg_icon_selected, R.drawable.bg_icon_normal};

    private EditText etLink;
    private TextView tvStatus, tvOpacity, tvHistory, tvHistoryTitle, tvPlatHint;
    private ImageView[] iconViews = new ImageView[4];
    private SeekBar sbOpacity;
    private Switch swEdge;
    private SharedPreferences sp;

    private class StateRx extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            String st = i.getStringExtra(DownloadService.EXTRA_STATE);
            String msg = i.getStringExtra(DownloadService.EXTRA_MSG);
            String uri = i.getStringExtra(DownloadService.EXTRA_URI);
            String plat = i.getStringExtra(DownloadService.EXTRA_PLAT);
            if ("done".equals(st)) {
                tvStatus.setText("تم: " + msg);
                tvStatus.setTextColor(0xFF34D399);
                addHistory(msg, uri, plat);
                refreshStats();
            } else if ("fail".equals(st)) {
                tvStatus.setText("فشل: " + msg);
                tvStatus.setTextColor(0xFFF87171);
            } else {
                tvStatus.setText(msg);
                tvStatus.setTextColor(0xFF8FA3BF);
            }
        }
    }

    private final StateRx stateRx = new StateRx();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        sp = getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE);

        etLink = findViewById(R.id.etLink);
        tvStatus = findViewById(R.id.tvStatus);
        tvOpacity = findViewById(R.id.tvOpacity);
        tvHistory = findViewById(R.id.tvHistory);
        tvHistoryTitle = findViewById(R.id.tvHistoryTitle);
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
        findViewById(R.id.btnAudio).setOnClickListener(v -> startAudioFromMain());
        findViewById(R.id.btnBrowser).setOnClickListener(v ->
                startActivity(new Intent(this, BrowserActivity.class)));

        findViewById(R.id.btnSettings).setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));

        btnPaste.setOnClickListener(v -> pasteInto(etLink, false));

        // v3.0 tools bento
        findViewById(R.id.btnCopy).setOnClickListener(v -> {
            String u = LinkDetector.cleanUrl(etLink.getText().toString().trim());
            if (u == null || u.length() < 10) {
                toast("مفيش رابط صالح للنسخ");
                return;
            }
            etLink.setText(u);
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(android.content.ClipData.newPlainText("u", u));
                toast("الرابط النظيف اتنسخ ✓");
            }
        });
        findViewById(R.id.btnOpenLast).setOnClickListener(v -> openLastFile());
        findViewById(R.id.btnEye).setOnClickListener(v -> {
            boolean show = tvHistory.getVisibility() != View.VISIBLE
                    || tvHistoryTitleHidden();
            showHistory(show);
        });
        findViewById(R.id.btnDesigner).setOnClickListener(v ->
                startActivity(new Intent(this, DesignerActivity.class)));
        findViewById(R.id.btnShareApp).setOnClickListener(v -> {
            Intent s = new Intent(Intent.ACTION_SEND);
            s.setType("text/plain");
            s.putExtra(Intent.EXTRA_TEXT,
                    "Boooo — بوووو: نزّل فيديوهات " + LinkDetector.supportedList()
                            + " بزر عائم فوق الشاشة"
                            + " — تصميم وتطوير محمود صوان");
            startActivity(Intent.createChooser(s, "مشاركة التطبيق"));
        });
        // press-scale micro animation on the accent actions
        pressFX(findViewById(R.id.btnDownload));
        pressFX(btnBubble);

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
                    tvPlatHint.setText("المنصة: " + LinkDetector.platformEmoji(p) + " "
                            + LinkDetector.platformName(p) + " — مدعوم ✓");
                }
            }
        });

        btnBubble.setOnClickListener(v -> enableBubble());
        btnStopBubble.setOnClickListener(v -> {
            if (OverlayService.running) {
                startService(new Intent(this, OverlayService.class).setAction(OverlayService.ACTION_HIDE));
                toast("تم إخفاء الزر");
            } else toast("الزر مش شغال أصلاً");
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
        if (in != null && Intent.ACTION_SEND.equals(in.getAction())) {
            String t = in.getStringExtra(Intent.EXTRA_TEXT);
            if (t != null && t.length() > 0) {
                etLink.setText(t.trim());
                startFromMain();
            }
        }

        requestNeededPermissions();
        IntentFilter f = new IntentFilter(DownloadService.ACTION_STATE);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(stateRx, f, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(stateRx, f);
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
    }

    /** Theme color from settings tints the hero actions (v3.0 accents). */
    private void applyTheme() {
        int theme = sp.getInt("theme", 0);
        theme = Math.max(0, Math.min(SettingsActivity.THEME_COLORS.length - 1, theme));
        int color = SettingsActivity.THEME_COLORS[theme];
        android.content.res.ColorStateList tint = android.content.res.ColorStateList.valueOf(color);
        View dl = findViewById(R.id.btnDownload);
        if (dl != null) dl.setBackgroundTintList(tint);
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
            tvStatus.setText("لقيت رابط في الحافظة — اضغط تنزيل ✓");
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

    private void addHistory(String msg, String uri, String plat) {
        try {
            org.json.JSONArray old = new org.json.JSONArray(sp.getString("history", "[]"));
            int max = sp.getInt("hist_max", 1) == 0 ? 10 : sp.getInt("hist_max", 1) == 1 ? 25 : 50;
            org.json.JSONArray out = new org.json.JSONArray();
            org.json.JSONObject e = new org.json.JSONObject();
            e.put("msg", msg);
            e.put("uri", uri == null ? "" : uri);
            e.put("plat", plat == null ? "" : plat);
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
        } else {
            tvHistory.setVisibility(View.GONE);
            tvHistoryTitle.setVisibility(View.GONE);
            toast("السجل مخفي");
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
            toast("لسه مفيش ملفات محفوظة");
        } catch (Exception ex) {
            toast("تعذر فتح الملف");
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

    private void refreshHistory() {
        try {
            org.json.JSONArray arr = new org.json.JSONArray(sp.getString("history", "[]"));
            if (arr.length() == 0) {
                tvHistory.setVisibility(View.GONE);
                tvHistoryTitle.setVisibility(View.GONE);
                return;
            }
            java.text.SimpleDateFormat df = new java.text.SimpleDateFormat("HH:mm dd/MM", java.util.Locale.getDefault());
            // every entry opens its file on tap; long-press shares the newest one
            StringBuilder sb = new StringBuilder();
            final java.util.List<Uri> uris = new java.util.ArrayList<>();
            java.util.List<Integer> spans = new java.util.ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject e = arr.optJSONObject(i);
                if (e == null) continue;
                spans.add(sb.length());
                sb.append(platEmoji(e.optString("plat", ""))).append(' ')
                        .append(df.format(new java.util.Date(e.optLong("ts"))))
                        .append(" — ").append(e.optString("msg", ""));
                String u = e.optString("uri", "");
                if (u.startsWith("content") || u.startsWith("file")) uris.add(Uri.parse(u));
                sb.append('\n');
            }
            android.text.SpannableString ss = new android.text.SpannableString(sb.toString());
            for (int i = 0; i < spans.size(); i++) {
                final Uri target = i < uris.size() ? uris.get(i) : null;
                final int lineStart = spans.get(i);
                final int lineEnd = i + 1 < spans.size() ? spans.get(i + 1) : sb.length();
                if (target == null) continue;
                ss.setSpan(new android.text.style.ClickableSpan() {
                    @Override public void onClick(View widget) {
                        try {
                            Intent open = new Intent(Intent.ACTION_VIEW);
                            open.setDataAndType(target, guessMime(target.toString()));
                            open.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                            startActivity(open);
                        } catch (Exception ex) {
                            toast("تعذر فتح الملف");
                        }
                    }
                }, lineStart, lineEnd, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            tvHistory.setText(ss);
            tvHistory.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
            if (!uris.isEmpty()) {
                final Uri newest = uris.get(0);
                tvHistory.setOnLongClickListener(v -> {
                    try {
                        Intent share = new Intent(Intent.ACTION_SEND);
                        share.setType(guessMime(newest.toString()));
                        share.putExtra(Intent.EXTRA_STREAM, newest);
                        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(share, "مشاركة آخر ملف"));
                    } catch (Exception ex) {
                        toast("تعذر فتح المشاركة");
                    }
                    return true;
                });
            }
            tvHistory.setVisibility(View.VISIBLE);
            tvHistoryTitle.setVisibility(View.VISIBLE);
        } catch (Exception ignored) {}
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
                toast("تم لصق الرابط ✓");
                if (start) startFromMain();
                return;
            }
        }
        toast("الحافظة فاضية");
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && Intent.ACTION_SEND.equals(intent.getAction())) {
            String t = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (t != null && t.length() > 0) {
                etLink.setText(t.trim());
                startFromMain();
            }
        }
    }

    private void startFromMain() {
        String raw = etLink.getText().toString().trim();
        if (raw.length() == 0) {
            toast("الصق الرابط الأول");
            return;
        }
        // share sheets wrap the URL in titles/text — pull the link itself out
        String url = LinkDetector.cleanUrl(raw);
        LinkDetector.Platform p = LinkDetector.detect(url);
        if (p == LinkDetector.Platform.UNKNOWN) {
            toast("مدعوم حاليًا: " + LinkDetector.supportedList());
            return;
        }
        if (!url.equals(raw)) etLink.setText(url);
        tvStatus.setText("بدأ التحميل من " + LinkDetector.platformName(p) + "…");
        Intent i = new Intent(this, DownloadService.class)
                .putExtra(DownloadService.EXTRA_URL, url);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
        etLink.setText("");
        tvPlatHint.setVisibility(View.GONE);
    }

    /** v3.3: audio-only download — the post's own sound track as MP3/M4A. */
    private void startAudioFromMain() {
        String raw = etLink.getText().toString().trim();
        if (raw.length() == 0) {
            toast("الصق الرابط الأول");
            return;
        }
        String url = LinkDetector.cleanUrl(raw);
        LinkDetector.Platform p = LinkDetector.detect(url);
        if (p == LinkDetector.Platform.UNKNOWN) {
            toast("مدعوم حاليًا: " + LinkDetector.supportedList());
            return;
        }
        tvStatus.setText("جاري استخراج الصوت من " + LinkDetector.platformName(p) + "…");
        Intent i = new Intent(this, DownloadService.class)
                .putExtra(DownloadService.EXTRA_URL, url)
                .putExtra(DownloadService.EXTRA_AUDIO, 1);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
        etLink.setText("");
        tvPlatHint.setVisibility(View.GONE);
    }

    private void enableBubble() {
        if (!Settings.canDrawOverlays(this)) {
            toast("فعّل صلاحية العرض فوق التطبيقات ثم ارجع واضغط تاني");
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } else {
            Intent i = new Intent(this, OverlayService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
            else startService(i);
            toast("الزر العائم ظهر فوق الشاشة");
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

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onDestroy() {
        try { unregisterReceiver(stateRx); } catch (Exception ignored) {}
        super.onDestroy();
    }
}
