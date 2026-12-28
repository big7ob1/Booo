package zs.videosaver;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.EditText;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;

/**
 * Settings screen (Aurora Orbit redesign): the same 20+ settings of the old
 * flat card list are re-organized into numbered accordion sections with a
 * search box. Every preference key, default and live-apply behavior is
 * identical to v3.8 — only the visual structure changed.
 */
public class SettingsActivity extends Activity {

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(Loc.wrap(base));
    }

    static final int[] THEME_COLORS = {
            0xFF2563EB, // أزرق
            0xFF10B981, // أخضر
            0xFF8B5CF6, // بنفسجي
            0xFFF97316, // برتقالي
            0xFFEF4444, // أحمر
            0xFF14B8A6, // تركواز (v3.4)
            0xFFEC4899, // وردي (v3.4)
            0xFFF59E0B  // ذهبي (v3.4)
    };

    /** Theme names resolve at call time so they follow the app locale. */
    private String[] themeNames() {
        return new String[]{getString(R.string.c_set_theme_blue), getString(R.string.c_set_theme_green),
                getString(R.string.c_set_theme_purple), getString(R.string.c_set_theme_orange),
                getString(R.string.c_set_theme_red), getString(R.string.c_set_theme_teal),
                getString(R.string.c_set_theme_pink), getString(R.string.c_set_theme_gold)};
    }

    /** Platform display names for the watch picker (PLATS holds the ids). */
    private String[] platNames() {
        return new String[]{getString(R.string.c_set_plat_ig), getString(R.string.c_set_plat_tt),
                getString(R.string.c_set_plat_rd), getString(R.string.c_set_plat_pin),
                getString(R.string.c_set_plat_tum)};
    }

    private LinearLayout root;
    private int themeIdx;

    // self-update state
    private TextView updBtn;
    private TextView updStatus;
    private CyberBar updBar;
    // v5.0 (ج1) — account watcher UI
    private android.widget.LinearLayout llAccts;
    private android.widget.TextView tvWatchStatus;
    private File pendingInstall;
    private boolean checking;

    // save folder (SAF) card state
    private TextView safNote;

    // ---- accordion ----
    private class Group {
        LinearLayout wrap, header, content;
        TextView chevron;
        String hay = "";
    }
    private final ArrayList<Group> groups = new ArrayList<>();

    /** v7.1.2: system back routes home like every dock tab. */
    @Override
    public void onBackPressed() {
        Neon.back(this);
    }

    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScrollView sc = new ScrollView(this);
        sc.setFillViewport(true);
        sc.setBackgroundResource(R.drawable.bg_deep_v4);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(0, dp(10), 0, dp(24));
        root.setLayoutParams(new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sc.addView(root);
        setContentView(sc);
        // v5.1: HUD boot line on entry + staggered section entrance
        Neon.boot(this);

        // aurora header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable hg = new GradientDrawable();
        hg.setCornerRadii(new float[]{dp(26), dp(26), dp(26), dp(26), dp(26), dp(26), dp(26), dp(26)});
        hg.setColors(new int[]{0xFF7C3AED, 0xFF4F46E5, 0xFF0EA5E9});
        header.setBackground(hg);
        header.setPadding(dp(20), dp(18), dp(20), dp(18));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.setMargins(dp(14), dp(6), dp(14), 0);
        header.setLayoutParams(hlp);
        TextView t1 = title(getString(R.string.c_set_title), 24, true);
        t1.setTextColor(Color.WHITE);
        header.addView(t1);
        TextView t2 = note(getString(R.string.c_set_header_note));
        t2.setTextColor(0xE6EAF2FF);
        header.addView(t2);
        root.addView(header);

        // search pill
        android.widget.EditText search = new android.widget.EditText(this);
        search.setHint(getString(R.string.c_set_search_hint));
        search.setTextColor(Color.WHITE);
        search.setHintTextColor(0xFF5F6F94);
        search.setTextSize(13);
        GradientDrawable sg = new GradientDrawable();
        sg.setColor(0xB9070E1C);
        sg.setCornerRadius(dp(26));
        sg.setStroke(dp(1), 0x3F96B4FF);
        search.setBackground(sg);
        search.setPadding(dp(16), dp(12), dp(16), dp(12));
        search.setSingleLine(true);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(dp(14), dp(10), dp(14), 0);
        search.setLayoutParams(slp);
        root.addView(search);
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                filterGroups(s.toString().trim().toLowerCase());
            }
        });

        // ================= self-update card — FIXED slot (v5.0.1) =================
        // User report: the update button "disappeared". Root cause: the card
        // lived inside the collapsible «حول Boooo» accordion which got
        // renumbered 06→07 when the watcher section landed — collapsed by
        // default, it looked gone. It now sits above the accordion, always
        // visible, and can never be hidden by collapse or search again.
        LinearLayout cUpd = card(cardColor(), 14);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ulp.setMargins(dp(14), dp(10), dp(14), dp(2));
        cUpd.setLayoutParams(ulp);
        cUpd.addView(title(getString(R.string.c_set_upd_title), 14, true));
        cUpd.addView(note(getString(R.string.c_set_upd_note)));
        int verCode = 0;
        try {
            verCode = UpdateChecker.installedVersionCode(this);
        } catch (Exception ignored) {}
        String verLine = getString(R.string.c_set_ver_line,
                UpdateChecker.installedVersionName(this), String.valueOf(verCode));
        long lastCheck = getSp().getLong("upd_last_check", 0);
        if (lastCheck > 0) {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.getDefault());
            verLine += getString(R.string.c_set_last_check, f.format(new java.util.Date(lastCheck)));
        }
        TextView vl = note(verLine);
        vl.setTextColor(0xFF9FC2FF);
        cUpd.addView(vl);
        updStatus = new TextView(this);
        updStatus.setText("");
        updStatus.setTextSize(13);
        updStatus.setTextColor(0xFFD8E2FF);
        updStatus.setPadding(0, dp(6), 0, 0);
        cUpd.addView(updStatus);
        // v5.1: loader line + traveling border light + HUD brackets
        updBar = new CyberBar(this);
        LinearLayout.LayoutParams ublp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(5));
        ublp.topMargin = dp(8);
        updBar.setLayoutParams(ublp);
        updBar.setVisibility(View.GONE);
        cUpd.addView(updBar);
        ((NeonCard) cUpd).setBrackets(true);
        ((NeonCard) cUpd).setSweepOn(true);
        ((NeonCard) cUpd).setAccent(THEME_COLORS[getSp().getInt("theme", 0)]);
        updBtn = new TextView(this);
        updBtn.setText(getString(R.string.c_set_upd_btn));
        updBtn.setTextColor(Color.WHITE);
        updBtn.setTextSize(15);
        updBtn.setTypeface(Typeface.DEFAULT_BOLD);
        updBtn.setGravity(Gravity.CENTER);
        updBtn.setPadding(dp(16), dp(12), dp(16), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(18));
        bg.setColor(THEME_COLORS[getSp().getInt("theme", 0)]);
        updBtn.setBackground(bg);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.setMargins(dp(8), dp(10), dp(8), 0);
        updBtn.setLayoutParams(bp);
        updBtn.setOnClickListener(v -> checkForUpdate());
        cUpd.addView(updBtn);
        root.addView(cUpd);

        // ================= v6.7: Privacy & Comfort studio =================
        LinearLayout cSec = card(cardColor(), 14);
        LinearLayout.LayoutParams seclp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        seclp.setMargins(dp(14), dp(10), dp(14), dp(2));
        cSec.setLayoutParams(seclp);
        cSec.addView(title(getString(R.string.c_set_sec_title), 14, true));
        cSec.addView(note(getString(R.string.c_set_sec_note)));
        TextView pinBtn = miniBtn(getSp().getString("pin_hash", "").length() > 0
                ? getString(R.string.c_set_pin_change) : getString(R.string.c_set_pin_btn));
        pinBtn.setOnClickListener(v -> pinDialog());
        cSec.addView(pinBtn);
        if (getSp().getString("pin_hash", "").length() > 0) {
            TextView pinRm = miniBtn(getString(R.string.c_set_pin_remove));
            pinRm.setOnClickListener(v -> pinRemoveDialog());
            cSec.addView(pinRm);
        }
        toggleRow(cSec, getString(R.string.c_set_secure_label),
                getString(R.string.c_set_secure_hint), "secure_on", 0);
        toggleRow(cSec, getString(R.string.c_set_sound_label),
                getString(R.string.c_set_sound_hint), "snd_done", 0);
        toggleRow(cSec, getString(R.string.c_set_haptic_label),
                getString(R.string.c_set_haptic_hint), "haptic", 1);
        TextView crashBtn = miniBtn(getString(R.string.c_set_crash_btn));
        crashBtn.setOnClickListener(v -> shareCrashReport());
        cSec.addView(crashBtn);
        root.addView(cSec);

        // ================= v7.0: Aurora Cloud Resolver (optional, §8) =================
        try {
            LinearLayout cCl = card(cardColor(), 14);
            LinearLayout.LayoutParams cllp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cllp.setMargins(dp(14), dp(10), dp(14), dp(2));
            cCl.setLayoutParams(cllp);
            cCl.addView(title(getString(R.string.c_cloud_title), 14, true));
            cCl.addView(note(getString(R.string.c_cloud_note)));
            toggleRow(cCl, getString(R.string.c_cloud_on),
                    getString(R.string.c_cloud_on_hint), "cloud_on", 0);
            TextView cfgBtn = miniBtn(getString(R.string.c_cloud_cfg));
            cfgBtn.setOnClickListener(v -> cloudConfigDialog());
            cCl.addView(cfgBtn);
            TextView testBtn = miniBtn(getString(R.string.c_cloud_test));
            testBtn.setOnClickListener(v -> cloudTest());
            cCl.addView(testBtn);
            root.addView(cCl);
        } catch (Exception ignored) { }

        // ================= Aurora Status Studio — fixed card (v6.0) =================
        // Grants SAF access to the WhatsApp / WhatsApp Business status folders
        // and the optional save destination. Nothing is scanned until granted.
        LinearLayout cSt = card(cardColor(), 14);
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stlp.setMargins(dp(14), dp(10), dp(14), dp(2));
        cSt.setLayoutParams(stlp);
        cSt.addView(title(getString(R.string.c_st_title), 14, true));
        cSt.addView(note(getString(R.string.c_st_note)));
        cSt.addView(stBtn(getString(R.string.c_st_grant_wa), 41,
                "primary%3AAndroid%2Fmedia%2Fcom.whatsapp"));
        cSt.addView(stBtn(getString(R.string.c_st_grant_w4b), 42,
                "primary%3AAndroid%2Fmedia%2Fcom.whatsapp.w4b"));
        cSt.addView(stBtn(getString(R.string.c_st_grant_dest), 43, null));
        TextView stNote = note(StatusStore.treeUri(this, "st_dest").length() > 0
                ? getString(R.string.c_st_dest_set) : getString(R.string.c_st_media_path));
        cSt.addView(stNote);
        // v6.2: auto-save switch — new statuses save themselves on scan
        TextView autoRow = new TextView(this);
        Runnable[] autoPaint = new Runnable[1];
        autoPaint[0] = () -> {
            boolean on = getSp().getInt("st_autosave", 0) == 1;
            autoRow.setText((on ? "✅ " : "⬜ ") + getString(R.string.c_st_autosave_label));
            autoRow.setTextColor(on ? Neon.LIME : 0xFFDCE7F5);
        };
        autoRow.setTextSize(14);
        autoRow.setPadding(dp(4), dp(10), dp(4), dp(4));
        autoRow.setOnClickListener(v -> {
            boolean on = getSp().getInt("st_autosave", 0) == 1;
            getSp().edit().putInt("st_autosave", on ? 0 : 1).apply();
            autoPaint[0].run();
            Toast.makeText(this, getString(R.string.c_set_applied), Toast.LENGTH_SHORT).show();
        });
        autoRow.setClickable(true);
        autoPaint[0].run();
        cSt.addView(autoRow);
        cSt.addView(note(getString(R.string.c_st_autosave_hint)));
        root.addView(cSt);

        // ================= v6.0.2: last-crash card =================
        // App has caught every uncaught crash since v3.8 — surface the stored
        // report here instead of burying it in the diagnostics clipboard, so
        // any user can screenshot or copy it straight to the developer
        final String crashTxt = App.lastCrash(this);
        if (crashTxt != null) {
            LinearLayout cCr = card(cardColor(), 14);
            LinearLayout.LayoutParams crlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            crlp.setMargins(dp(14), dp(10), dp(14), dp(2));
            cCr.setLayoutParams(crlp);
            TextView crT = title(getString(R.string.c_cr_title), 14, true);
            crT.setTextColor(0xFFFF6B8A);
            cCr.addView(crT);
            TextView crBody = new TextView(this);
            crBody.setText(crashTxt.length() > 700
                    ? crashTxt.substring(0, 700) + " …" : crashTxt);
            crBody.setTextColor(Neon.DIM);
            crBody.setTextSize(11);
            crBody.setTypeface(Typeface.MONOSPACE);
            crBody.setPadding(dp(4), dp(8), dp(4), dp(4));
            cCr.addView(crBody);
            LinearLayout crRow = new LinearLayout(this);
            crRow.setOrientation(LinearLayout.HORIZONTAL);
            crRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView crCopy = new TextView(this);
            crCopy.setText(getString(R.string.c_cr_copy));
            crCopy.setTextColor(Neon.CYAN);
            crCopy.setTextSize(13);
            crCopy.setTypeface(Typeface.DEFAULT_BOLD);
            GradientDrawable crBg = new GradientDrawable();
            crBg.setCornerRadius(dp(12));
            crBg.setColor(0x1400E5FF);
            crCopy.setBackground(crBg);
            crCopy.setPadding(dp(14), dp(8), dp(14), dp(8));
            crCopy.setOnClickListener(v -> {
                android.content.ClipboardManager clm = (android.content.ClipboardManager)
                        getSystemService(CLIPBOARD_SERVICE);
                if (clm != null) {
                    clm.setPrimaryClip(android.content.ClipData.newPlainText("Boooo", crashTxt));
                    Toast.makeText(this, getString(R.string.c_cr_copied),
                            Toast.LENGTH_SHORT).show();
                }
            });
            Neon.press(crCopy);
            crRow.addView(crCopy);
            TextView crClear = new TextView(this);
            crClear.setText(getString(R.string.c_cr_clear));
            crClear.setTextColor(Neon.DIM);
            crClear.setTextSize(13);
            crClear.setPadding(dp(14), dp(8), dp(14), dp(8));
            crClear.setOnClickListener(v -> {
                App.clearCrash(this);
                cCr.setVisibility(View.GONE);
                Toast.makeText(this, getString(R.string.c_cr_cleared),
                        Toast.LENGTH_SHORT).show();
            });
            Neon.press(crClear);
            crRow.addView(crClear);
            cCr.addView(crRow);
            root.addView(cCr);
        }

        // ================= 01 — الهوية والمظهر =================
        Group gLook = section("01", getString(R.string.c_set_sec1_look));
        LinearLayout cTheme = new LinearLayout(this);
        cTheme.setOrientation(LinearLayout.VERTICAL);
        cTheme.setPadding(dp(4), dp(4), dp(4), dp(10));
        cTheme.addView(title(getString(R.string.c_set_theme_title), 15, true));
        cTheme.addView(note(getString(R.string.c_set_theme_note)));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, dp(10), 0, dp(4));
        for (int i = 0; i < THEME_COLORS.length; i++) {
            final int idx = i;
            View sw = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(36), dp(36));
            if (i > 0) lp.leftMargin = dp(9);
            sw.setLayoutParams(lp);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(THEME_COLORS[i]);
            if (i == getSp().getInt("theme", 0)) {
                g.setStroke(dp(3), Color.WHITE);
            }
            sw.setBackground(g);
            sw.setOnClickListener(v -> {
                getSp().edit().putInt("theme", idx).apply();
                Toast.makeText(this, getString(R.string.c_set_theme_applied, themeNames()[idx]), Toast.LENGTH_SHORT).show();
                recreate();
            });
            row.addView(sw);
        }
        cTheme.addView(row);
        gLook.content.addView(cTheme);
        // v6.2: the old dark switch became the automatic day/night clock —
        // auto follows the device time (7am–7pm day), night/day pin a fixed mode
        chipsRow(gLook, getString(R.string.c_set_mode_label), getString(R.string.c_set_mode_hint),
                new String[]{getString(R.string.c_set_mode_auto), getString(R.string.c_set_mode_night),
                        getString(R.string.c_set_mode_day)},
                "thememode", new int[]{0, 1, 2}, () -> {
                    Toast.makeText(this, getString(R.string.c_set_applied), Toast.LENGTH_SHORT).show();
                    // v6.4 fix: the mode was saved but never re-applied — flip NOW
                    recreate();
                });
        // v5.0: in-app language — Arabic values are the default, English in values-en
        LinearLayout cLang = card(cardColor(), 14);
        cLang.addView(title(getString(R.string.c_set_lang_title), 14, true));
        cLang.addView(note(getString(R.string.c_set_lang_note)));
        LinearLayout lrow = new LinearLayout(this);
        lrow.setOrientation(LinearLayout.HORIZONTAL);
        String[] langKeys = {"sys", "ar", "en"};
        String[] langLabels = {getString(R.string.c_set_lang_sys), getString(R.string.c_set_lang_ar),
                getString(R.string.c_set_lang_en)};
        String curLang = getSp().getString("lang", "sys");
        for (int i = 0; i < langKeys.length; i++) {
            final String k = langKeys[i];
            TextView langChip = new TextView(this);
            langChip.setText(langLabels[i]);
            langChip.setTextSize(12.5f);
            langChip.setPadding(dp(12), dp(7), dp(12), dp(7));
            GradientDrawable lg = new GradientDrawable();
            lg.setCornerRadius(dp(999));
            boolean sel = curLang.equals(k);
            lg.setColor(sel ? 0x552563EB : 0x22071022);
            lg.setStroke(dp(1), sel ? 0xFF2563EB : 0x2F96B4FF);
            langChip.setTextColor(sel ? 0xFFBFD3FF : 0xFF8FA3BF);
            langChip.setBackground(lg);
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) llp.leftMargin = dp(8);
            langChip.setLayoutParams(llp);
            langChip.setOnClickListener(v -> {
                if (getSp().getString("lang", "sys").equals(k)) return;
                getSp().edit().putString("lang", k).apply();
                Toast.makeText(this, getString(R.string.c_set_lang_changed), Toast.LENGTH_SHORT).show();
                recreate();
            });
            lrow.addView(langChip);
        }
        cLang.addView(lrow);
        gLook.content.addView(cLang);
        gLook.hay += " لغة التطبيق عربي english language";
        root.addView(gLook.wrap);

        // ================= 02 — المحرك المضاد للحجب =================
        Group gEngine = section("02", getString(R.string.c_set_sec2_engine));
        chipsRow(gEngine, getString(R.string.c_set_pace_label), getString(R.string.c_set_pace_hint),
                new String[]{getString(R.string.c_set_pace_fast), getString(R.string.c_set_pace_balanced),
                        getString(R.string.c_set_pace_safe)}, "pace", new int[]{0, 1, 2}, () -> {
                    applyPace();
                    Toast.makeText(this, getString(R.string.c_set_pace_applied), Toast.LENGTH_SHORT).show();
                });
        switchRow(gEngine, getString(R.string.c_set_relays_label), getString(R.string.c_set_relays_hint),
                "use_relays", null);
        switchRow(gEngine, getString(R.string.c_set_nowm_label), getString(R.string.c_set_nowm_hint),
                "tiktok_nowm", null);
        chipsRow(gEngine, getString(R.string.c_set_qdef_label), getString(R.string.c_set_qdef_hint),
                new String[]{getString(R.string.c_set_qdef_highest), getString(R.string.c_set_qdef_ask)},
                "qdef", new int[]{0, 1}, null);
        switchRow(gEngine, getString(R.string.c_set_eco_label), getString(R.string.c_set_eco_hint), "eco", null);
        // v6.2: MP3 bitrate for audio-only downloads (128/192/320)
        chipsRow(gEngine, getString(R.string.c_set_abr_label), getString(R.string.c_set_abr_hint),
                new String[]{getString(R.string.c_set_abr_128), getString(R.string.c_set_abr_192),
                        getString(R.string.c_set_abr_320)},
                "audio_bitrate", new int[]{0, 1, 2}, null);
        // engine health line (was a standalone card)
        LinearLayout cHp = card(cardColor(), 14);
        cHp.addView(title(getString(R.string.c_set_engine_health_title), 14, true));
        java.text.SimpleDateFormat hhmm = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault());
        long until = Extractors.quietUntil("instagram");
        String st = until > System.currentTimeMillis()
                ? getString(R.string.c_set_quiet_until, hhmm.format(new java.util.Date(until)))
                : getString(R.string.c_set_all_ok);
        cHp.addView(note(getString(R.string.c_set_cooling_line,
                String.valueOf(HttpUtil.coolingRelays()), String.valueOf(HttpUtil.uaPoolSize()), st)));
        gEngine.content.addView(cHp);
        gEngine.hay += " حالة نظام صحة تبريد هويات";

        // v6.5 #1: OTA rules engine — live platform knobs from the cloud.
        // v6.6 HARDENING: the whole block is fail-open — any future bug in a
        // card must NEVER take Settings down again (a broken Settings page
        // also hides the updater button, which strands the user).
        try {
        LinearLayout cRules = card(cardColor(), 14);
        cRules.addView(title(getString(R.string.c_set_rules_title), 14, true));
        cRules.addView(note(getString(R.string.c_set_rules_hint)));
        TextView tvRules = new TextView(this);
        tvRules.setTextSize(12);
        tvRules.setTextColor(0xFF8FE8C2);
        tvRules.setPadding(dp(4), dp(6), dp(4), dp(2));
        String ruleStat = getString(R.string.c_set_rules_status,
                String.valueOf(RuleBook.version()), RuleBook.date(),
                RuleBook.lastResult() + (RuleBook.isLive() ? " · سحابية" : " · مدمجة"));
        tvRules.setText(ruleStat);
        cRules.addView(tvRules);
        String statsLine = Extractors.statsLine();
        if (statsLine != null) {
            TextView tvStats = new TextView(this);
            tvStats.setTextSize(12);
            tvStats.setTextColor(0xFF8FA3BF);
            tvStats.setPadding(dp(4), dp(2), dp(4), dp(2));
            tvStats.setText(getString(R.string.c_set_rules_stats, statsLine));
            cRules.addView(tvStats);
        }
        TextView btnRules = new TextView(this);
        btnRules.setText(getString(R.string.c_set_rules_btn));
        btnRules.setTextColor(Neon.CYAN);
        btnRules.setTextSize(13.5f);
        btnRules.setTypeface(Typeface.DEFAULT_BOLD);
        btnRules.setPadding(dp(4), dp(10), dp(4), dp(4));
        btnRules.setOnClickListener(v -> {
            btnRules.setText("…");
            RuleBook.refresh(this, (ok, msg) -> runOnUiThread(() -> {
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                tvRules.setText(getString(R.string.c_set_rules_status,
                        String.valueOf(RuleBook.version()), RuleBook.date(),
                        msg + (RuleBook.isLive() ? " · سحابية" : " · مدمجة")));
                btnRules.setText(getString(R.string.c_set_rules_btn));
            }));
        });
        Neon.press(btnRules);
        cRules.addView(btnRules);
        gEngine.content.addView(cRules);
        gEngine.hay += " محرك قواعد ota تحديث rules cloud سحابة";

        // v6.5 #5: visual duplicate guard policy
        chipsRow(gEngine, getString(R.string.c_set_dedup_label), getString(R.string.c_set_dedup_hint),
                new String[]{getString(R.string.c_set_dedup_warn), getString(R.string.c_set_dedup_skip),
                        getString(R.string.c_set_dedup_off)},
                "vis_dedup", new int[]{1, 2, 0}, null);
        // v6.5 #4: fresh downloads jump the queue
        chipsRow(gEngine, getString(R.string.c_set_prio_label), getString(R.string.c_set_prio_hint),
                new String[]{getString(R.string.c_set_prio_on), getString(R.string.c_set_prio_off)},
                "prio_new", new int[]{1, 0}, null);
        } catch (Exception e) { /* fail-open: settings must never die */ }
        root.addView(gEngine.wrap);

        // ================= 03 — الملفات والحفظ =================
        Group gFiles = section("03", getString(R.string.c_set_sec3_files));
        switchRow(gFiles, getString(R.string.c_set_fn_user_label), getString(R.string.c_set_fn_user_hint), "fn_user", null);
        switchRow(gFiles, getString(R.string.c_set_fn_date_label), getString(R.string.c_set_fn_date_hint), "fn_date", null);
        // filename prefix (input)
        LinearLayout cPfx = new LinearLayout(this);
        cPfx.setOrientation(LinearLayout.VERTICAL);
        cPfx.setPadding(dp(4), dp(8), dp(4), dp(10));
        cPfx.addView(title(getString(R.string.c_set_prefix_title), 15, true));
        cPfx.addView(note(getString(R.string.c_set_prefix_note)));
        android.widget.EditText et = new android.widget.EditText(this);
        et.setHint(getString(R.string.c_set_prefix_hint));
        et.setTextColor(Color.WHITE);
        et.setHintTextColor(0xFF5A6B85);
        et.setTextSize(13);
        GradientDrawable eg = new GradientDrawable();
        eg.setColor(0xB9070E1C);
        eg.setCornerRadius(dp(14));
        eg.setStroke(dp(1), 0x3F96B4FF);
        et.setBackground(eg);
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        cPfx.addView(et);
        TextView save = new TextView(this);
        save.setText(getString(R.string.c_set_prefix_save));
        save.setTextColor(0xFF9FC2FF);
        save.setPadding(0, dp(8), 0, 0);
        save.setOnClickListener(v -> {
            getSp().edit().putString("fn_prefix",
                    et.getText().toString().replaceAll("[\\\\/:*?\"<>|]", "").trim()).apply();
            Toast.makeText(this, getString(R.string.c_set_prefix_saved), Toast.LENGTH_SHORT).show();
        });
        cPfx.addView(save);
        gFiles.content.addView(cPfx);
        gFiles.hay += " بادئة أسماء الملفات حفظ";
        chipsRow(gFiles, getString(R.string.c_set_hist_label), getString(R.string.c_set_hist_hint),
                new String[]{"10", "25", "50"}, "hist_max", new int[]{0, 1, 2}, null);
        // v5.0 (ب4): parallel download slots
        chipsRow(gFiles, getString(R.string.c_set_par_label), getString(R.string.c_set_par_hint),
                new String[]{getString(R.string.c_set_par_one), getString(R.string.c_set_par_two),
                        getString(R.string.c_set_par_three)}, "parallel_dl", new int[]{0, 1, 2}, null);
        gFiles.hay += " تنزيلات متوازية طابور";
        // save folder card (SAF)
        LinearLayout cSaf = card(cardColor(), 14);
        cSaf.addView(title(getString(R.string.c_set_saf_title), 14, true));
        safNote = note(getSp().getString("saf_tree", "").length() == 0
                ? getString(R.string.c_set_saf_default)
                : getString(R.string.c_set_saf_custom));
        cSaf.addView(safNote);
        cSaf.setOnClickListener(v -> showSaveFolderDialog());
        gFiles.content.addView(cSaf);
        gFiles.hay += " مجلد حفظ معرض SAF";
        root.addView(gFiles.wrap);

        // ================= 04 — الزر العائم والتنبيهات =================
        Group gBub = section("04", getString(R.string.c_set_sec4_bubble));
        chipsRow(gBub, getString(R.string.c_set_size_label), getString(R.string.c_set_size_hint),
                new String[]{getString(R.string.c_set_size_s), getString(R.string.c_set_size_m),
                        getString(R.string.c_set_size_l)}, "bubble_size", new int[]{0, 1, 2}, () -> {
                    sendApply();
                    Toast.makeText(this, getString(R.string.c_set_size_changed), Toast.LENGTH_SHORT).show();
                });
        // v5.0: panel appearance mode (overlay glass follows theme by default)
        chipsRow(gBub, getString(R.string.c_set_pmode_label), getString(R.string.c_set_pmode_hint),
                new String[]{getString(R.string.c_set_pmode_theme), getString(R.string.c_set_pmode_light),
                        getString(R.string.c_set_pmode_dark)}, "panel_mode", new int[]{0, 1, 2}, () -> {
                    sendApply();
                    Toast.makeText(this, getString(R.string.c_set_pmode_changed), Toast.LENGTH_SHORT).show();
                });
        gBub.hay += " مظهر لوحة زجاج داكن فاتح";
        switchRow(gBub, getString(R.string.c_set_boot_label),
                getString(R.string.c_set_boot_hint), "boot_start", null);
        switchRow(gBub, getString(R.string.c_set_haptic_label), getString(R.string.c_set_haptic_hint), "haptic", null);
        switchRow(gBub, getString(R.string.c_set_snd_label), getString(R.string.c_set_snd_hint), "snd_done", null);
        switchRow(gBub, getString(R.string.c_set_autoopen_label), getString(R.string.c_set_autoopen_hint), "auto_open", null);
        root.addView(gBub.wrap);

        // ================= 05 — الشبكة والتشخيص =================
        Group gNet = section("05", getString(R.string.c_set_sec5_net));
        switchRow(gNet, getString(R.string.c_set_wifi_label),
                getString(R.string.c_set_wifi_hint), "wifi_only", null);
        // network doctor card
        LinearLayout cDoc = card(cardColor(), 14);
        cDoc.addView(title(getString(R.string.c_set_doc_title), 14, true));
        cDoc.addView(note(getString(R.string.c_set_doc_note)));
        TextView docBtn = new TextView(this);
        docBtn.setText(getString(R.string.c_set_doc_scan));
        docBtn.setTextColor(Color.WHITE);
        docBtn.setTextSize(14);
        docBtn.setTypeface(Typeface.DEFAULT_BOLD);
        docBtn.setGravity(Gravity.CENTER);
        docBtn.setPadding(dp(14), dp(10), dp(14), dp(10));
        GradientDrawable dbg = new GradientDrawable();
        dbg.setCornerRadius(dp(16));
        dbg.setColor(THEME_COLORS[getSp().getInt("theme", 0)]);
        docBtn.setBackground(dbg);
        cDoc.addView(docBtn);
        TextView docStatus = new TextView(this);
        docStatus.setText("");
        docStatus.setTextSize(13);
        docStatus.setTextColor(0xFFD8E2FF);
        docStatus.setPadding(0, dp(8), 0, 0);
        docStatus.setLineSpacing(dp(4), 1f);
        cDoc.addView(docStatus);
        final boolean[] probing = {false};
        docBtn.setOnClickListener(v -> {
            if (probing[0]) return;
            probing[0] = true;
            docStatus.setText(getString(R.string.c_set_doc_probing));
            new Thread(() -> {
                String[] lines;
                try {
                    lines = Extractors.networkProbe();
                } catch (Exception e) {
                    lines = new String[]{getString(R.string.c_set_doc_fail,
                            e.getMessage() == null ? "?" : e.getMessage())};
                }
                StringBuilder sb = new StringBuilder();
                for (String l : lines) sb.append(l).append('\n');
                final String res = sb.toString().trim();
                runOnUiThread(() -> {
                    probing[0] = false;
                    docStatus.setText(res);
                });
            }, "net-doctor").start();
        });
        TextView docCopy = new TextView(this);
        docCopy.setText(getString(R.string.c_set_doc_copy));
        docCopy.setTextColor(Color.WHITE);
        docCopy.setTextSize(13);
        docCopy.setTypeface(Typeface.DEFAULT_BOLD);
        docCopy.setGravity(Gravity.CENTER);
        docCopy.setPadding(dp(14), dp(10), dp(14), dp(10));
        GradientDrawable cbg = new GradientDrawable();
        cbg.setCornerRadius(dp(16));
        cbg.setColor(0xFF2A3A5C);
        docCopy.setBackground(cbg);
        cDoc.addView(docCopy);
        docCopy.setOnClickListener(v -> {
            new Thread(() -> {
                StringBuilder sb = new StringBuilder();
                sb.append(getString(R.string.c_set_diag_title, UpdateChecker.installedVersionName(this)));
                sb.append(getString(R.string.c_set_diag_device, android.os.Build.VERSION.RELEASE,
                        android.os.Build.MODEL));
                sb.append(getString(R.string.c_set_diag_ua, String.valueOf(HttpUtil.uaPoolSize())));
                try {
                    for (String l : Extractors.networkProbe()) sb.append(l).append('\n');
                } catch (Exception e) {
                    sb.append(getString(R.string.c_set_doc_fail, e.getMessage())).append('\n');
                }
                // v3.8: the locally stored crash (if any) rides along — the
                // support chat then shows exactly what broke on this device
                String crash = App.lastCrash(this);
                if (crash != null) {
                    sb.append(getString(R.string.c_set_diag_crash))
                            .append(crash).append('\n');
                    App.clearCrash(this);
                }
                String report = sb.toString();
                android.content.ClipboardManager clm =
                        (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (clm != null) {
                    clm.setPrimaryClip(android.content.ClipData.newPlainText("Boooo", report));
                }
                runOnUiThread(() -> Toast.makeText(this,
                        getString(R.string.c_set_diag_copied), Toast.LENGTH_SHORT).show());
            }, "diag-copy").start();
        });
        gNet.content.addView(cDoc);
        gNet.hay += " طبيب شبكة فحص تقرير تشخيص عطل wifi";
        root.addView(gNet.wrap);

        // ================= 06 — مراقبة الحسابات (v5.0 ج1) =================
        Group gWatch = section("06", getString(R.string.c_set_sec6_watch));
        LinearLayout cWatch = card(cardColor(), 14);
        cWatch.addView(title(getString(R.string.c_set_watch_title), 14, true));
        cWatch.addView(note(getString(R.string.c_set_watch_note)));
        chipsRow(gWatch, getString(R.string.c_set_wint_label), getString(R.string.c_set_wint_hint),
                new String[]{getString(R.string.c_set_wint_15), getString(R.string.c_set_wint_30),
                        getString(R.string.c_set_wint_60)}, "watch_interval", new int[]{0, 1, 2},
                () -> WatchService.scheduleNext(this));
        switchRow(gWatch, getString(R.string.c_set_watchon_label), getString(R.string.c_set_watchon_hint), "watch_on", v -> {
            WatchService.scheduleNext(this);
            Toast.makeText(this, getSp().getInt("watch_on", 0) == 1
                    ? getString(R.string.c_set_watch_on_toast) : getString(R.string.c_set_watch_off_toast), Toast.LENGTH_SHORT).show();
        });
        gWatch.hay += " مراقبة حسابات تنزيل تلقائي متابعة";
        // add-account card
        LinearLayout cAdd = card(cardColor(), 14);
        cAdd.addView(title(getString(R.string.c_set_add_title), 14, true));
        final String[] PLATS = {"INSTAGRAM", "TIKTOK", "REDDIT", "PINTEREST", "TUMBLR"};
        final int[] platIdx = {0};
        TextView bPlat = new TextView(this);
        GradientDrawable pg = new GradientDrawable();
        pg.setCornerRadius(dp(14));
        pg.setColor(0xB9070E1C);
        pg.setStroke(dp(1), 0x3F96B4FF);
        bPlat.setBackground(pg);
        bPlat.setText(getString(R.string.c_set_plat_pick, platNames()[0]));
        bPlat.setTextColor(Color.WHITE);
        bPlat.setTextSize(14);
        bPlat.setPadding(dp(14), dp(10), dp(14), dp(10));
        bPlat.setOnClickListener(v -> {
            platIdx[0] = (platIdx[0] + 1) % PLATS.length;
            bPlat.setText(getString(R.string.c_set_plat_pick, platNames()[platIdx[0]]));
        });
        cAdd.addView(bPlat);
        TextView hintP = note(getString(R.string.c_set_add_hint));
        cAdd.addView(hintP);
        android.widget.EditText etAcct = new android.widget.EditText(this);
        etAcct.setHint(getString(R.string.c_set_acct_hint));
        etAcct.setTextColor(Color.WHITE);
        etAcct.setHintTextColor(0xFF5A6B85);
        etAcct.setTextSize(13);
        etAcct.setSingleLine(true);
        GradientDrawable ag = new GradientDrawable();
        ag.setColor(0xB9070E1C);
        ag.setCornerRadius(dp(14));
        ag.setStroke(dp(1), 0x3F96B4FF);
        etAcct.setBackground(ag);
        etAcct.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = dp(8);
        etAcct.setLayoutParams(alp);
        cAdd.addView(etAcct);
        TextView bAdd = new TextView(this);
        bAdd.setText(getString(R.string.c_set_add_btn));
        bAdd.setTextColor(Color.WHITE);
        bAdd.setTextSize(14);
        bAdd.setTypeface(Typeface.DEFAULT_BOLD);
        bAdd.setGravity(Gravity.CENTER);
        bAdd.setPadding(dp(14), dp(11), dp(14), dp(11));
        GradientDrawable addg = new GradientDrawable();
        addg.setCornerRadius(dp(14));
        addg.setColor(THEME_COLORS[getSp().getInt("theme", 0)]);
        bAdd.setBackground(addg);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(10);
        bAdd.setLayoutParams(blp);
        bAdd.setOnClickListener(v -> {
            String h = etAcct.getText().toString().trim();
            if (h.length() == 0) {
                Toast.makeText(this, getString(R.string.c_set_add_empty), Toast.LENGTH_SHORT).show();
                return;
            }
            if (WatchStore.add(this, PLATS[platIdx[0]], h)) {
                etAcct.setText("");
                Toast.makeText(this, getString(R.string.c_set_add_ok,
                        WatchStore.normalize(PLATS[platIdx[0]], h)), Toast.LENGTH_LONG).show();
                renderWatchList();
            } else {
                Toast.makeText(this, getString(R.string.c_set_add_dup), Toast.LENGTH_SHORT).show();
            }
        });
        cAdd.addView(bAdd);
        gWatch.content.addView(cWatch);
        gWatch.hay += " ضيف حساب معرف username منصة";
        // accounts list + manual check card
        LinearLayout cList = card(cardColor(), 14);
        cList.addView(title(getString(R.string.c_set_list_title), 14, true));
        llAccts = new LinearLayout(this);
        llAccts.setOrientation(LinearLayout.VERTICAL);
        cList.addView(llAccts);
        renderWatchList();
        TextView checkBtn = new TextView(this);
        checkBtn.setText(getString(R.string.c_set_check_now));
        checkBtn.setTextColor(Color.WHITE);
        checkBtn.setTextSize(14);
        checkBtn.setTypeface(Typeface.DEFAULT_BOLD);
        checkBtn.setGravity(Gravity.CENTER);
        checkBtn.setPadding(dp(14), dp(11), dp(14), dp(11));
        GradientDrawable cg = new GradientDrawable();
        cg.setCornerRadius(dp(14));
        cg.setColor(THEME_COLORS[getSp().getInt("theme", 0)]);
        checkBtn.setBackground(cg);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(12);
        checkBtn.setLayoutParams(clp);
        checkBtn.setOnClickListener(v -> {
            WatchService.checkNow(this);
            Toast.makeText(this, getString(R.string.c_set_check_started), Toast.LENGTH_SHORT).show();
        });
        cList.addView(checkBtn);
        tvWatchStatus = new TextView(this);
        tvWatchStatus.setTextSize(12.5f);
        tvWatchStatus.setTextColor(0xFF9FC2FF);
        tvWatchStatus.setPadding(0, dp(8), 0, 0);
        updateWatchStatus();
        cList.addView(tvWatchStatus);
        gWatch.content.addView(cList);
        gWatch.hay += " افحص الآن حسابات متابعة قائمة";
        root.addView(gWatch.wrap);

        // ================= 07 — حالة المنصات (v6.2) =================
        // Live reachability check per platform, measured from THIS device —
        // green = up (fast), yellow = slow, red = no answer. Cached with a
        // timestamp so the section opens instantly and refreshes on demand.
        Group gHealth = section("07", getString(R.string.c_set_health_title));
        LinearLayout cHealth = card(cardColor(), 14);
        cHealth.addView(title(getString(R.string.c_set_health_title), 14, true));
        cHealth.addView(note(getString(R.string.c_set_health_hint)));
        TextView healthStamp = note("");
        LinearLayout healthRows = new LinearLayout(this);
        healthRows.setOrientation(LinearLayout.VERTICAL);
        final java.util.Map<String, TextView> healthDots = new java.util.HashMap<>();
        final java.util.Map<String, TextView> healthInfo = new java.util.HashMap<>();
        final String[][] HEALTH = {
                {"TIKTOK", "https://www.tikwm.com/"},
                {"TWITTER", "https://api.fxtwitter.com/"},
                {"INSTAGRAM", "https://dwnld.nichind.dev/"},
                {"YOUTUBE", "https://api.piped.private.coffee/"},
                {"FACEBOOK", "https://www.facebook.com/"},
                {"VIMEO", "https://vimeo.com/"},
                {"PINTEREST", "https://www.pinterest.com/"},
                {"REDDIT", "https://www.reddit.com/"},
                {"LIKEE", "https://likee.video/"}};
        for (String[] hRow : HEALTH) {
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(dp(4), dp(8), dp(4), dp(8));
            TextView dot = new TextView(this);
            dot.setText("●");
            dot.setTextSize(14);
            dot.setTextColor(0xFF5A6B85);
            r.addView(dot);
            TextView name = new TextView(this);
            name.setText(LinkDetector.platformName(
                    LinkDetector.Platform.valueOf(hRow[0])));
            name.setTextColor(Color.WHITE);
            name.setTextSize(13.5f);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            nlp.leftMargin = dp(10);
            name.setLayoutParams(nlp);
            r.addView(name);
            TextView info = new TextView(this);
            info.setTextColor(Neon.DIM);
            info.setTextSize(12);
            info.setText("…");
            r.addView(info);
            healthDots.put(hRow[0], dot);
            healthInfo.put(hRow[0], info);
            healthRows.addView(r);
        }
        cHealth.addView(healthRows);
        TextView hCheckBtn = new TextView(this);
        checkBtn.setText(getString(R.string.c_set_health_check));
        checkBtn.setTextColor(Color.WHITE);
        checkBtn.setTextSize(14);
        checkBtn.setTypeface(Typeface.DEFAULT_BOLD);
        checkBtn.setGravity(Gravity.CENTER);
        checkBtn.setPadding(dp(16), dp(11), dp(16), dp(11));
        GradientDrawable hbg = new GradientDrawable();
        hbg.setCornerRadius(dp(14));
        hbg.setColor(THEME_COLORS[getSp().getInt("theme", 0)]);
        hCheckBtn.setBackground(hbg);
        LinearLayout.LayoutParams cblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cblp.topMargin = dp(10);
        hCheckBtn.setLayoutParams(cblp);
        cHealth.addView(hCheckBtn);
        healthStamp.setTextColor(Neon.DIM);
        cHealth.addView(healthStamp);
        Runnable[] healthRun = new Runnable[1];
        healthRun[0] = () -> {
            hCheckBtn.setEnabled(false);
            java.util.concurrent.ExecutorService pool =
                    java.util.concurrent.Executors.newFixedThreadPool(4);
            for (String[] hRow : HEALTH) {
                pool.execute(() -> {
                    long ms = -1;
                    try {
                        long t0 = System.currentTimeMillis();
                        java.net.HttpURLConnection hc = (java.net.HttpURLConnection)
                                new java.net.URL(hRow[1]).openConnection();
                        hc.setRequestMethod("GET");
                        hc.setConnectTimeout(6000);
                        hc.setReadTimeout(6000);
                        hc.setRequestProperty("User-Agent", HttpUtil.UA_BOT);
                        int code = hc.getResponseCode();
                        hc.disconnect();
                        if (code > 0) ms = System.currentTimeMillis() - t0;
                    } catch (Exception ignored) {}
                    final long fms = ms;
                    runOnUiThread(() -> {
                        TextView d = healthDots.get(hRow[0]);
                        TextView i = healthInfo.get(hRow[0]);
                        if (d == null) return;
                        if (fms < 0) {
                            d.setTextColor(0xFFFF3B5C);
                            i.setText(getString(R.string.c_set_health_down));
                            i.setTextColor(0xFFFF6B81);
                        } else if (fms > 2500) {
                            d.setTextColor(0xFFFFC53D);
                            i.setText(getString(R.string.c_set_health_slow,
                                    String.valueOf(fms)));
                            i.setTextColor(0xFFFFC53D);
                        } else {
                            d.setTextColor(Neon.LIME);
                            i.setText(getString(R.string.c_set_health_ok,
                                    String.valueOf(fms)));
                            i.setTextColor(Neon.LIME);
                        }
                    });
                });
            }
            pool.shutdown();
            long now = System.currentTimeMillis();
            getSp().edit().putLong("health_last", now).apply();
            String when = new java.text.SimpleDateFormat("dd/MM HH:mm",
                    java.util.Locale.getDefault()).format(new java.util.Date(now));
            runOnUiThread(() -> {
                healthStamp.setText(getString(R.string.c_set_health_last, when));
                hCheckBtn.setEnabled(true);
            });
        };
        hCheckBtn.setOnClickListener(v -> healthRun[0].run());
        long lastH = getSp().getLong("health_last", 0);
        if (lastH > 0) {
            healthStamp.setText(getString(R.string.c_set_health_last,
                    new java.text.SimpleDateFormat("dd/MM HH:mm",
                            java.util.Locale.getDefault()).format(new java.util.Date(lastH))));
            // instant colors from the last cached run are not stored per row —
            // the dots stay neutral until the next check (cheap + honest)
        }
        gHealth.content.addView(cHealth);
        gHealth.hay += " حالة المنصات فحص سيرفرات صحة health";
        root.addView(gHealth.wrap);

        // ================= 07 — حول Boooo =================
        // v5.0.1: the self-update card lives in a FIXED slot above the
        // accordion now (user reported it "disappeared" inside the collapsed,
        // renumbered section) — this section keeps changelog + reset only
        Group gAbout = section("08", getString(R.string.c_set_sec7_about));
        // changelog + reset (was "عن التطبيق" card)
        LinearLayout cMisc = new LinearLayout(this);
        cMisc.setOrientation(LinearLayout.VERTICAL);
        cMisc.setPadding(dp(4), dp(8), dp(4), dp(4));
        TextView cl = new TextView(this);
        cl.setText(getString(R.string.c_set_changelog_btn));
        cl.setTextColor(0xFF9FC2FF);
        cl.setTextSize(14);
        cl.setPadding(0, dp(4), 0, 0);
        cl.setOnClickListener(v -> showChangelog());
        cMisc.addView(cl);
        TextView rs = new TextView(this);
        rs.setText(getString(R.string.c_set_reset_btn));
        rs.setTextColor(0xFFF87171);
        rs.setTextSize(14);
        rs.setPadding(0, dp(12), 0, 0);
        rs.setOnClickListener(v -> {
            // v3.8: reset restores SETTINGS only — history, stats, the bubble
            // position and the chosen save folder are user data and survive
            java.util.Set<String> keep = new java.util.HashSet<>(java.util.Arrays.asList(
                    "history", "total_dl", "total_bytes", "pos_x", "pos_y", "saf_tree"));
            android.content.SharedPreferences.Editor ed = getSp().edit().clear();
            for (java.util.Map.Entry<String, ?> e : getSp().getAll().entrySet()) {
                if (!keep.contains(e.getKey())) continue;
                Object val = e.getValue();
                if (val instanceof Boolean) ed.putBoolean(e.getKey(), (Boolean) val);
                else if (val instanceof Integer) ed.putInt(e.getKey(), (Integer) val);
                else if (val instanceof Long) ed.putLong(e.getKey(), (Long) val);
                else if (val instanceof Float) ed.putFloat(e.getKey(), (Float) val);
                else ed.putString(e.getKey(), String.valueOf(val));
            }
            ed.apply();
            Toast.makeText(this, getString(R.string.c_set_reset_done), Toast.LENGTH_SHORT).show();
            Extractors.applyPrefs(this);
            sendApply();
            recreate();
        });
        cMisc.addView(rs);
        gAbout.content.addView(cMisc);
        gAbout.hay += " سجل تغييرات إعادة ضبط نسخ تقرير";
        root.addView(gAbout.wrap);

        // v5.1: pinned dock — settings joins the tab network
        android.widget.FrameLayout page = new android.widget.FrameLayout(this);
        // v6.0.1 crash fix: sc was already the content view (setContentView at
        // the top) — re-parenting without detaching threw IllegalStateException
        if (sc.getParent() instanceof ViewGroup) {
            ((ViewGroup) sc.getParent()).removeView(sc);
        }
        sc.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        page.addView(sc);
        root.setPadding(0, dp(10), 0, dp(100));
        View dock = android.view.LayoutInflater.from(this).inflate(R.layout.dock_bar, page, false);
        android.widget.FrameLayout.LayoutParams dlp = new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.BOTTOM);
        int dm = dp(14);
        dlp.setMargins(dm, 0, dm, dp(10));
        dock.setLayoutParams(dlp);
        page.addView(dock);
        setContentView(page);
        Neon.applySecure(this);
        Night.apply(this); // v6.2 auto day/night background
        // v6.0.1: dock indices grew with the Status tab — settings is index 4
        Neon.dock(this, 4, () -> {
            Intent i = new Intent(this, MainActivity.class)
                    .putExtra("ny_go", "1")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        });

        // default state: first section expanded, rest collapsed
        filterGroups("");
        applyPace();
        Neon.stagger(root);
    }

    // ================= accordion helpers =================

    /** v6.0: one SAF grant row for the Status Studio card. */
    private TextView stBtn(String label, final int code, final String initial) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setTextColor(Neon.CYAN);
        b.setTextSize(13.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(14));
        g.setStroke(dp(1), 0x5500E5FF);
        g.setColor(0x1100E5FF);
        b.setBackground(g);
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> {
            try {
                Intent gi = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                if (initial != null) {
                    gi.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                            android.net.Uri.parse(
                                    "content://com.android.externalstorage.documents/document/"
                                            + initial));
                }
                gi.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                        | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                        | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivityForResult(gi, code);
            } catch (Exception ignored) {}
        });
        Neon.press(b);
        return b;
    }

    /** v5.0: rebuilds the watched-accounts rows (toggle + remove per row). */
    private void renderWatchList() {
        if (llAccts == null) return;
        llAccts.removeAllViews();
        java.util.List<org.json.JSONObject> accts = WatchStore.list(this);
        if (accts.isEmpty()) {
            TextView empty = note(getString(R.string.c_set_list_empty));
            llAccts.addView(empty);
            return;
        }
        for (int i = 0; i < accts.size(); i++) {
            final org.json.JSONObject a = accts.get(i);
            final String plat = a.optString("plat", "");
            final String handle = a.optString("handle", "");
            boolean on = a.optInt("on", 1) == 1;
            android.widget.LinearLayout row = new android.widget.LinearLayout(this);
            row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable rg = new GradientDrawable();
            rg.setCornerRadius(dp(12));
            rg.setColor(0xB9070E1C);
            rg.setStroke(dp(1), 0x3396B4FF);
            row.setBackground(rg);
            row.setPadding(dp(12), dp(9), dp(8), dp(9));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) rlp.topMargin = dp(8);
            row.setLayoutParams(rlp);
            TextView main = new TextView(this);
            main.setText((on ? "● " : "○ ")
                    + getString(R.string.c_set_watch_row, handle, LinkDetector.platformName(plat)));
            main.setTextColor(on ? 0xFFDCE7F5 : 0xFF6B7C99);
            main.setTextSize(13);
            main.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(main);
            // v5.1: live status dot — pulsing lime when armed, dead gray when not
            View dot = Neon.pulseDot(this, on ? Neon.LIME : 0xFF3A4A6E, 7);
            LinearLayout.LayoutParams dotlp = new LinearLayout.LayoutParams(dp(7), dp(7));
            dotlp.leftMargin = dp(8);
            dot.setLayoutParams(dotlp);
            row.addView(dot);
            TextView tog = new TextView(this);
            tog.setText(on ? "⏸" : "▶");
            tog.setTextSize(15);
            tog.setTextColor(0xFF9FC2FF);
            tog.setPadding(dp(8), dp(4), dp(8), dp(4));
            tog.setOnClickListener(v -> {
                boolean now = !on;
                WatchStore.setOn(this, plat, handle, now);
                renderWatchList();
            });
            row.addView(tog);
            TextView del = new TextView(this);
            del.setText("✕");
            del.setTextSize(13);
            del.setTextColor(0xFFF87171);
            del.setPadding(dp(8), dp(4), dp(4), dp(4));
            del.setOnClickListener(v -> {
                WatchStore.remove(this, plat, handle);
                renderWatchList();
                Toast.makeText(this, getString(R.string.c_set_removed), Toast.LENGTH_SHORT).show();
            });
            row.addView(del);
            llAccts.addView(row);
        }
    }

    /** Last watcher run line — refreshed on section build only. */
    private void updateWatchStatus() {
        if (tvWatchStatus == null) return;
        long ts = getSp().getLong("watch_last_ts", 0);
        String msg = getSp().getString("watch_last_msg", "");
        if (ts == 0 || msg.length() == 0) {
            tvWatchStatus.setText(getString(R.string.c_set_no_check_yet));
            return;
        }
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat(
                "dd/MM HH:mm", java.util.Locale.getDefault());
        tvWatchStatus.setText(getString(R.string.c_set_last_run, f.format(new java.util.Date(ts)), msg));
    }

    /** Creates a numbered accordion section (header + collapsible content). */
    private Group section(String num, String name) {
        Group g = new Group();
        g.hay = name;
        g.wrap = new LinearLayout(this);
        g.wrap.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.setMargins(dp(14), dp(8), dp(14), 0);
        g.wrap.setLayoutParams(wlp);

        g.header = new LinearLayout(this);
        g.header.setOrientation(LinearLayout.HORIZONTAL);
        g.header.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable hgd = new GradientDrawable();
        hgd.setColor(0xCC10192E);
        hgd.setCornerRadius(dp(18));
        hgd.setStroke(dp(1), 0x3396B4FF);
        g.header.setBackground(hgd);
        g.header.setPadding(dp(14), dp(12), dp(14), dp(12));
        TextView n = new TextView(this);
        n.setText(num);
        n.setTextSize(15);
        n.setTypeface(Typeface.DEFAULT_BOLD);
        n.setTextColor(0xFFA6B8FF);
        g.header.addView(n);
        TextView t = new TextView(this);
        t.setText(name);
        t.setTextSize(15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Color.WHITE);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = dp(10);
        t.setLayoutParams(tlp);
        g.header.addView(t);
        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        g.header.addView(spacer);
        g.chevron = new TextView(this);
        g.chevron.setText("▾");
        g.chevron.setTextSize(14);
        g.chevron.setTextColor(0xFF7E93C4);
        g.header.addView(g.chevron);

        g.content = new LinearLayout(this);
        g.content.setOrientation(LinearLayout.VERTICAL);
        g.content.setPadding(dp(4), dp(6), dp(4), dp(2));
        g.content.setVisibility(View.GONE);

        g.wrap.addView(g.header);
        g.wrap.addView(g.content);
        g.header.setOnClickListener(v -> setExpanded(g, !isExpanded(g)));
        Neon.press(g.header);
        groups.add(g);
        return g;
    }

    private boolean isExpanded(Group g) {
        return g.content.getVisibility() == View.VISIBLE;
    }

    private void setExpanded(Group g, boolean open) {
        setExpanded(g, open, true);
    }

    /** v5.1: the accordion breathes — animated height + chevron spin. */
    private void setExpanded(Group g, boolean open, boolean animate) {
        Neon.expand(g.content, open, animate);
        g.chevron.animate().rotation(open ? 180f : 0f).setDuration(200).start();
    }

    /** Search: empty query = first section open; otherwise matching sections
     * show expanded, the rest hide. Matches against section + item titles. */
    private void filterGroups(String q) {
        for (int i = 0; i < groups.size(); i++) {
            Group g = groups.get(i);
            if (q.length() == 0) {
                g.wrap.setVisibility(View.VISIBLE);
                setExpanded(g, i == 0, false);
            } else if (g.hay.contains(q)) {
                g.wrap.setVisibility(View.VISIBLE);
                setExpanded(g, true, false);
            } else {
                g.wrap.setVisibility(View.GONE);
            }
        }
    }

    /** Flat setting row inside a section (no card boxes — hairline separated). */
    private void switchRow(Group g, String label, String hint, String prefKey, View.OnClickListener extra) {
        if (g.content.getChildCount() > 0) g.content.addView(hairline());
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(4), dp(10), dp(4), dp(10));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView t = title(label, 14, true);
        col.addView(t);
        TextView nt = note(hint);
        col.addView(nt);
        r.addView(col);
        Switch sw = new Switch(this);
        // keys that start OFF (everything else ships enabled)
        boolean off = prefKey.equals("auto_open") || prefKey.equals("snd_done") || prefKey.equals("eco");
        sw.setChecked(getSp().getInt(prefKey, off ? 0 : 1) == 1);
        sw.setText(sw.isChecked() ? getString(R.string.c_set_on) : getString(R.string.c_set_off));
        sw.setTextColor(0xFF9FC2FF);
        sw.setOnCheckedChangeListener((b, checked) -> {
            getSp().edit().putInt(prefKey, checked ? 1 : 0).apply();
            sw.setText(checked ? getString(R.string.c_set_on) : getString(R.string.c_set_off));
            if (extra != null) extra.onClick(sw);
            sendApply();
        });
        r.addView(sw);
        g.content.addView(r);
        g.hay += " " + label + " " + hint;
    }

    /** Chip selection row inside a section. */
    private void chipsRow(Group g, String label, String hint, String[] names, String key,
                          int[] values, Runnable after) {
        if (g.content.getChildCount() > 0) g.content.addView(hairline());
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(4), dp(10), dp(4), dp(10));
        box.addView(title(label, 14, true));
        box.addView(note(hint));
        box.addView(chips(names, key, values, after));
        g.content.addView(box);
        g.hay += " " + label + " " + hint;
    }

    private View hairline() {
        View v = new View(this);
        v.setBackgroundColor(0x1A96B4FF);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        lp.setMargins(dp(4), 0, dp(4), 0);
        v.setLayoutParams(lp);
        return v;
    }

    // ================= unchanged behavior (update / SAF / changelog) =================

    private void showChangelog() {
        StringBuilder sb = new StringBuilder();
        sb.append("v7.1.2 — رجوع التابات بيرجعك للرئيسية بدل الخروج، والتحميل من المتصفح بقى في الخلفية وأنت مكتمل تصفح. ")
                .append("\\n\\n");
        sb.append("v7.1.1 — إصلاح سبب انهيار «ملفاتي» جذريًا (ScrollView بطفلين)، بعد تحليل تقرير العطل اللي وصلنا. ")
                .append("\\n\\n");
        sb.append("v7.1 — ملفاتي ما عادش يخرج من التطبيق (شبكة أمان بشاشة إصلاح)، ")
                .append("خط Cairo على كل الشاشات، صفحة المصمم بإعادة تصميم كاملة ")
                .append("مُوسّطة بتتبع الوضع النهاري، وإصلاح الكلمات البيضاء ")
                .append("اللي كانت بتختفي في النهاري مع إعادة تلوين تلقائية. ")
                .append("\\n\\n");
        sb.append("v7.0 — Aurora Ultra: محرك HyperDownload 3.0 بنقل متوازي ")
                .append("وتقسيم chunks واستكمال ذكي بعد أي انقطاع (ETag/Last-")
                .append("Modified)، مركز تنزيلات حي يعرض السرعة والوقت المتبقي ")
                .append("وحالة كل مهمة مع إيقاف/استكمال/إعادة/أولوية، قاعدة مهام ")
                .append("SQLite، دعم قوائم HLS وDASH، سياسة إعادة محاولة تحترم ")
                .append("Retry-After وتتوقف صدقًا عند الرابط المنتهي، سحابة ")
                .append("اختيارية بحماية SSRF، و32 اختبار آلي — بدون أي تضحية ")
                .append("بالخصوصية. ")
                .append("\n\n");
        sb.append("v6.7 — الموجة العالمية: حماية برمز PIN ومنع تصوير الشاشة ")
                .append("داخل التطبيق، التقاط تلقائي لروابط الكليپبورد مع عرض ")
                .append("للتأكيد، استقبال الروابط من زر المشاركة في كل التطبيقات ")
                .append("حتى عند التشغيل البارد، مفضلة ★ وفرز بالأحدث والأقدم ")
                .append("والاسم والحجم في المكتبة، حراسة مساحة التخزين قبل ")
                .append("التنزيل، لغة التطبيق عربي/إنجليزي/لغة الجهاز، ترحيب أول ")
                .append("تشغيل ونافذة «ما الجديد» بعد كل تحديث، فحص صحة الأذونات، ")
                .append("ومشاركة تقرير العطل بضغطة واحدة — كل ده على جهازك ")
                .append("بأقصى احترام لخصوصيتك. ")
                .append("\n\n");
        sb.append("v6.6 — إصلاح عاجل لكراش فتح الإعدادات في v6.5 (خطأ تنسيق في ")
                .append("سطر حالة القواعد كان يفقع الشاشة لحظة الفتح)، مع تحصين ")
                .append("شامل: بطاقات الإعدادات الجديدة بقت fail-open — أي عيب ")
                .append("مستقبلي في بطاقة واحدة مش هيسقط الشاشة ولا هيعطّل زر ")
                .append("التحديث. والأهم: طريق نجاة للتحديث من الشاشة الرئيسية — ")
                .append("شارة النسخة بتفحص السحابة كل ٦ ساعات، ولو فيه نسخة أحدث ")
                .append("بتتحول لزر «تحديث متاح» بينزّل ويتحقق بالبصمة ويثبت ")
                .append("من غير فتح الإعدادات أبدًا، فأي عطل مستقبلي في الإعدادات ")
                .append("مش هيحبس حد عن التحديث تاني. ")
                .append("\n\n");
                sb.append("v6.5 — المحرك بيتحكم في نفسه: محرك قواعد OTA يجعل قواعد ")
                .append("المنصات (المرايا والتوكينز والمضيفين) ملفًا حيًا بينزل ")
                .append("من السحابة كل ٦ ساعات ويتطبق فورًا — لو منصة اتكسرت ")
                .append("تصلح بدون تحديث التطبيق. كل منصة بقت وحدة مستقلة بواجهة ")
                .append("موحدة، وسلاسل المرايا بتقيس معدل نجاحها في بطاقة المحرك. ")
                .append("الطابور بقى فيه أولوية: اللزق الجديد من الفقاعة أو القلب ")
                .append("يقفز فوق المهام الخلفية. منع التكرار البصري يفحص بصمة ")
                .append("الإطار الأول لكل تنزيل مقابل مكتبتك — نفس المقطع يتكشف ")
                .append("مهما اختلفت الجودة (تحذير أو تجاهل تلقائي). وفي الملفات: ")
                .append("بحث عربي فوري يتجاهل التشكيل ويوحّد الألف والهاء، وتصنيف ")
                .append("تلقائي لفئات (طبخ، رياضة، أغاني، تعليم، كوميدي، تقنية، دين). ")
                .append("\n\n");
                sb.append("v6.4 — الوضع النهاري اشتغل بالشكل الصحيح: التبديل بين الليلي ")
                .append("والنهاري بقى تحول حقيقي في كل الشاشات — خلفيات فاتحة، نصوص ")
                .append("بالحبر الغامق، شريط سفلي نهاري، وأيقونات بلون داكن، مع إبقاء ")
                .append("مشغل الفيديو سينمائي غامق. البحث الموحّد وصل للمتصفح: مربح ")
                .append("واحد واختيار المنصة ونتيجة البحث بتفتح داخل التطبيق وزر التحميل ")
                .append("بيولّع تلقائيًا. تصلات خفية: كروت الإعدادات كانت مفصولة عن ")
                .append("مبدّل الوضع، وملفاتي والحالات كانوا بره نظام الوضع نهائيًا، ")
                .append("وتبديل الوضع كان بيحفظ بس من غير ما يتطبق فورًا. \n\n");
                sb.append("v6.3 — تجربة القائمة والهوية: صفحة المصمم بقى بروفايل كامل ")
                .append("بحسابات تيكتوك @drbirlen وانستجرام @drbe_rlin بتفتح تطبيقهم ")
                .append("على طول مع الاتصال والواتساب، زر الرجوع من المتصفح وملفاتي ")
                .append("والحالات بقى بيرجع للرئيسية بدل ما يخرج من التطبيق، والقائمة ")
                .append("السفلية اتحسّنت: الزر المدور بيبان كامل مع هالة نيون، أيقونات ")
                .append("أكبر وأوضح، وشريط زجاجي أنعم. \n\n");
                sb.append("v6.2 — الحزمة الكبيرة (12 ميزة من اقتراحاتك): (1) مشغل داخلي جديد — ")
                .append("أي فيديو أو صوت بيتفتح جوه التطبيق بأزرار تشغيل وسحب للتقديم وأخفاء ")
                .append("تلقائي للأدوات. (2) ملفياتي بقت ليها عرض شبكة بمصغرات + تحديد متعدد ")
                .append("للمشاركة والحذف بضغطة. (3) مظهر تلقائي نهار/ليل حسب ساعة جهازك، مع ")
                .append("تثبيت وضعك المفضل. (4) يوتيوب بقى مدعوم عبر شبكة مثيلات Piped وInvidious ")
                .append("بتفشل أوتوماتيك لمثيل سليم. (5) صور كاروسيل انستجرام بتنزل كلها مش ")
                .append("الفيتو بس. (6) جودة صوت MP3 بتختارها (128/192/320). (7) آخر جودة فيديو ")
                .append("اخترتها بقت هي الافتراضي. (8) حفظ تلقائي للحالات الجديدة فور ظهورها ")
                .append("(اختياري). (9) إشعار المراقبة بقى بالصورة المصغرة الحقيقية. (10) زر ")
                .append("واتساب مباشر في معاينة الحالات. (11) فلتر جديد/مشوهدة في الحالات + عدّاد ")
                .append("أحمر على التاب. (12) قسم «حالة المنصات» في الإعدادات بيفحص سيرفرات كل ")
                .append("منصة حيًا من جهازك\n\n");
                sb.append("v6.1 — اللمسة الاحترافية: شعار Boooo الجديد في أعلى الرئيسية (سهم تحميل ")
                .append("بحلقة مدارية على تدرج Aurora) بدل الصورة الشخصية — صورتك فضلنا ")
                .append("في صفحة المصمم بس. العنوان الرئيسي بقى أوضح «حمّل أي فيديو من أي ")
                .append("منصة»، وقسم آخر التنزيلات بقى معاينة مضغوطة من 3 صفوف مع زر «عرض ")
                .append("الكل» يفتح السجل كامل مكانه — الشاشة الرئيسية فضلت قصيرة ونظيفة ")
                .append("مهما كبر سجلك، وصفوف السجل نفسها بقت أنحف بسطر واحد، وفتح وإقفال ")
                .append("السجل بقى بانسيابية أكورديون بدل الظهور المفاجئ\n\n");
        sb.append("v5.1 — NEON://NIGHT-CITY: طابع سايبر بانك كامل على كل الشاشات — شعار Glitch ")
                .append("وخطوط سكانلاين وحدود نيون متحركة على الكروت المهمة، شريط تحميل احترافي ")
                .append("بمؤشر متوهج وشرائط متحركة (المتصفح + البانل العائم + الرئيسية)، البار السفلي ")
                .append("بقى دوك ثابت في كل الشاشات مع تمييز التاب النشط بنبض، الزر العائم بقى نواة ")
                .append("بحلقتين بتدوروا حواليه وقائمته بقت شرائح نيون بتظهر ورا بعض، حركة دخول ")
                .append("متدرجة لكل القائمة، رجّة خفيفة عند اللمس، شاشة إقلاع HUD، ورادار متحرك ")
                .append("في الشاشات الفاضية — الوظائف كلها زي ما هي\n\n");
        sb.append("v5.0.1 — إصلاح سريع: زر «فحص وتحديث الآن» رجع أوضح من الأول — بقى كارت ثابت أعلى ")
                .append("شاشة الإعدادات فوق الأقسام مباشرة، بدل ما كان جوه قسم مطوي بيتبدل ترتيبه، ")
                .append("فمش هيتخفي تاني تحت أي ظرف. مفيش أي تغيير تاني في الوظائف\n\n");
        sb.append("v5.0 — التحديث الشامل: اكملنا كل الخريطة في إصدار واحد. التنزيلات المتوازية: ")
                .append("2-3 ملفات بينزلوا في نفس الوقت فعلًا، إشعار مستقل لكل ملف وزر إلغاء فردي ")
                .append("(الإعداد في قسم «الملفات والحفظ»). مراقبة الحسابات — قسم 06 الجديد: ضيف ")
                .append("حساب انستجرام أو تيك توك أو ريدت أو بينترست أو تمبلر وBoooo يفحصه كل 15/30/60 ")
                .append("دقيقة وينزل أي منشور جديد لوحده في الطابور — الحساب الخاص يحتاج تسجيل دخول ")
                .append("من متصفح Boooo الأول. التطبيق بقى ثنائي اللغة كامل: عربي وEnglish من قسم ")
                .append("«الهوية والمظهر» أو تلقائيًا مع لغة الجهاز. لوحة الزر العائم ليها مظهر مختار: ")
                .append("متابعة الثيم أو زجاج فاتح أو زجاج داكن. السجل بقى فيه فلتر تاريخ (الكل/اليوم/ ")
                .append("أسبوع/شهر) وزر تصدير يطلع ملف نصي بكل الروابط في Download/VideoSaver. كل ")
                .append("الوظائف القديمة زي ما هي\n\n");
        sb.append("v4.0 — Aurora Orbit: إعادة تصميم كاملة للواجهة من الصفر. الرئيسية بقت ")
                .append("«حلقة أوامر»: زر لصق مركزي كبير محاط بحلقتين وشارات المنصات، وتحته ")
                .append("pill لصق ذكي وزر Aurora كبير، وشريط Dock عائم سفلي فيه ملفاتي ومتصفح ")
                .append("ولصق فوري وإعدادات وصفحة المصمم. ريل نشاط حي بيعرض إحصائياتك (عدد ")
                .append("التحميلات + البيانات المحفوظة) وآخر ملف ونسخ سريع. الإعدادات اتفصلت ")
                .append("لستة أقسام أكورديون مرقّمة مع بحث فوري بدل قايمة الكروت الطويلة. ")
                .append("لوحة الزر العائم بقت Sheet زجاجي فيه مصغرة حية وجودات وزر إغلاق ")
                .append("دائري. ألوان هوية جديدة (Deep Midnight Navy + Aurora) وشارة الإصدار ")
                .append("بقت بتقرأ النسخة الحقيقية بدل نص قديم ثابت. المحرك والتحميلات والزر ")
                .append("العائم شغالين زي ما هم — التغيير شكلي بالكامل\n\n");
        sb.append("v3.8 — جلسة متصفحك بتنفع: سجّل دخولك لأي منصة جوه متصفح Boooo وجلسة الدخول ")
                .append("بتتستخدم تلقائيًا في التحميلات — المنشورات الخاصة تشتغل من غير أي خطوة ")
                .append("يدوية. مكتبة «ملفاتي» بتعرض كل اللي نزلته حتى لو السجل اتمسح (فلاترة ")
                .append("بالنوع، مشاركة، مسح). الطابور بيتحفظ لو النظام قفل الخدمة، إصلاح تسريب ")
                .append("نافذة الزر العائم، إعادة الضبط بقت بتسيب سجلك وملفاتك، وأي عطل بيتبنا ")
                .append("محليًا ويطلع في تقرير التشخيص\n\n");
        sb.append("v3.7.1 — مراجعة شاملة للتطبيق كله أصلحت: شريط تقدم حقيقي أثناء ")
                .append("التحويل، التقاط كل كوكيز الجلسات (كان الأول بس بيتبنا)، وتقرير ")
                .append("التشخيص يعرض رقم النسخة الصحيح\n\n");
        sb.append("v3.7 — التحويل الحقيقي والمزيد: فيديو H.265 بيتحول فعلًا لـH.264 (واتساب ")
                .append("بيشغله من غير تحذير)، مجلد حفظ تختاره بنفسك، محرك سيرفرات وسيط صحي ")
                .append("يرتب المضيفين الأصحاء أولًا\n\n");
        sb.append("v3.6 — دفعة الإصلاحات الحقيقية: إنستجرام بيقطع الفيديو الحقيقي مش الصورة ")
                .append("حتى في الكاروسيل، ملفات H.265 بتتحفظ بتحذير بدل الفشل، الملفات المجزأة ")
                .append("بتتفك وتتعاد حزمتها بصيغة MP4 نضيفة، وجلسات كوكيز حقيقية لكل منصة ضد الحجب\n\n");
        sb.append("v3.5 — دفعة الصوت والاستكمال: ستريمابل وتمبلر انضموا (10 منصات)، أي رابط ")
                .append("صوتي مباشر ينزل كصوت، منشورات صوت تمبلر، حجم الملف قبل التحميل، قفل ")
                .append("النوم أثناء التحميل، إعادة تنزيل (↻) وبحث (🔎) في السجل\n\n");
        sb.append("v3.4 — دفعة الطابور والتشخيص: ريدت ولايك انضموا (8 منصات)، تحميل عدة روابط ")
                .append("مرة واحدة في طابور 5، زر فتح في إشعار النجاح، Wi-Fi فقط، 3 ثيمات جديدة، ")
                .append("نسخ تقرير التشخيص، وسجل قابل للحذف والمشاركة\n\n");
        sb.append("v3.3 — دفعة المنصات والصوت: فيسبوك وفيميو وبينترست، استخراج الصوت MP3، ")
                .append("متصفح مدمج بزر تحميل ذكي، طبيب الشبكة، تدوير هويات المتصفح\n\n");
        sb.append("v3.2 — سيرفر التحديث على GitHub: رابط دائم ومستقر لزر التحديث\n\n");
        sb.append("v3.1 — زر البحث عن تحديثات: فحص وتنزيل وتثبيت النسخة الجديدة من جوه التطبيق، ")
                .append("مع تحقق SHA-256 من سلامة الملف قبل التثبيت\n\n");
        sb.append("v3.0 — Aurora Bento: تصميم جديد كامل، طبقة بروكسيات ضد الحجب، ")
                .append("إحصائيات، صفحة المصمم، 16 إعداد، تأثيرات، إقلاع تلقائي\n\n");
        sb.append("v2.0 — تدوير المصادر، تبريد 403/429، طابور تحميل، إصلاح فيديو→صورة، 10 إعدادات\n\n");
        sb.append("v1.9 — إصلاح تحقق MP4، سجل تفاعلي، مشاركة مباشرة، سرعة MB/s\n\n");
        sb.append("v1.5 — زر عائم + لوحة معاينة + جودات متعددة");
        new android.app.AlertDialog.Builder(this)
                .setTitle(getString(R.string.c_set_cl_title))
                .setMessage(sb.toString())
                .setPositiveButton(getString(R.string.c_set_ok), null)
                .show();
    }

    // ================= self-update flow =================

    private void checkForUpdate() {
        if (checking) return;
        checking = true;
        updBtn.setEnabled(false);
        updBtn.setAlpha(0.6f);
        updStatus.setText(getString(R.string.c_set_checking));
        updBar.setIndeterminate(true);
        updBar.setVisibility(View.VISIBLE);
        new Thread(() -> {
            UpdateChecker.ManifestInfo m = null;
            String err = null;
            try {
                m = UpdateChecker.check(this);
            } catch (Exception e) {
                err = e.getMessage() == null ? getString(R.string.c_set_unknown_err) : e.getMessage();
            }
            final UpdateChecker.ManifestInfo fm = m;
            final String ferr = err;
            runOnUiThread(() -> {
                checking = false;
                updBtn.setEnabled(true);
                updBtn.setAlpha(1f);
                updBar.setVisibility(View.GONE);
                getSp().edit().putLong("upd_last_check", System.currentTimeMillis()).apply();
                if (ferr != null) {
                    updStatus.setText(getString(R.string.c_set_check_fail, ferr));
                    Toast.makeText(this, ferr, Toast.LENGTH_LONG).show();
                    return;
                }
                int installed = 0;
                try {
                    installed = UpdateChecker.installedVersionCode(this);
                } catch (Exception ignored) {}
                if (fm.versionCode <= installed) {
                    updStatus.setText(getString(R.string.c_set_up_to_date_line, fm.versionName.isEmpty()
                            ? String.valueOf(installed) : fm.versionName));
                    new android.app.AlertDialog.Builder(this)
                            .setTitle(getString(R.string.c_set_upd_dlg_title))
                            .setMessage(getString(R.string.c_set_up_to_date_msg, fm.versionName.isEmpty()
                                    ? String.valueOf(installed) : fm.versionName))
                            .setPositiveButton(getString(R.string.c_set_ok), null)
                            .show();
                    return;
                }
                StringBuilder msg = new StringBuilder();
                msg.append(getString(R.string.c_set_new_ver, fm.versionName, String.valueOf(fm.versionCode)));
                if (!fm.changelog.isEmpty()) msg.append(getString(R.string.c_set_whats_new)).append(fm.changelog).append("\n\n");
                if (fm.size > 0) msg.append(getString(R.string.c_set_size_line, fmtMb(fm.size)));
                msg.append(getString(R.string.c_set_upd_body));
                new android.app.AlertDialog.Builder(this)
                        .setTitle(getString(R.string.c_set_new_upd_title))
                        .setMessage(msg.toString())
                        .setNegativeButton(getString(R.string.c_set_later), null)
                        .setPositiveButton(getString(R.string.c_set_dl_install), (d, w) -> startDownload(fm))
                        .show();
            });
        }, "upd-check").start();
    }

    // ================= save folder (SAF) =================

    private void showSaveFolderDialog() {
        String cur = getSp().getString("saf_tree", "");
        if (cur.length() == 0) {
            pickSaveFolder();
            return;
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle(getString(R.string.c_set_saf_dlg_title))
                .setMessage(getString(R.string.c_set_saf_dlg_msg))
                .setPositiveButton(getString(R.string.c_set_saf_change), (d, w) -> pickSaveFolder())
                .setNegativeButton(getString(R.string.c_set_saf_back), (d, w) -> {
                    getSp().edit().remove("saf_tree").apply();
                    if (safNote != null) {
                        safNote.setText(getString(R.string.c_set_saf_default));
                    }
                    android.widget.Toast.makeText(this, getString(R.string.c_set_saf_restored),
                            android.widget.Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private void pickSaveFolder() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            i.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    | Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            startActivityForResult(i, 9100);
        } catch (Exception e) {
            android.widget.Toast.makeText(this, getString(R.string.c_set_saf_unsupported),
                    android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == 9100 && res == RESULT_OK && data != null && data.getData() != null) {
            try {
                android.net.Uri u = data.getData();
                getContentResolver().takePersistableUriPermission(u,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                getSp().edit().putString("saf_tree", u.toString()).apply();
                String nm = android.provider.DocumentsContract.getTreeDocumentId(u);
                if (safNote != null) {
                    safNote.setText(getString(R.string.c_set_saf_in, nm));
                }
                android.widget.Toast.makeText(this,
                        getString(R.string.c_set_saf_saved),
                        android.widget.Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                android.widget.Toast.makeText(this, getString(R.string.c_set_saf_perm_fail),
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        }
        // v6.0 Aurora Status Studio: 41 WA tree, 42 W4B tree, 43 save destination
        if (res == RESULT_OK && data != null && data.getData() != null
                && (req == 41 || req == 42 || req == 43)) {
            try {
                android.net.Uri tree = data.getData();
                // v7.1.4: persist BOTH halves — the studio's save destination
                // (req 43) is written through this tree after process death
                getContentResolver().takePersistableUriPermission(tree,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                if (req == 41) {
                    StatusStore.setTreeUri(this, "st_tree_wa", tree);
                    android.widget.Toast.makeText(this,
                            getString(R.string.c_st_granted), android.widget.Toast.LENGTH_SHORT).show();
                } else if (req == 42) {
                    StatusStore.setTreeUri(this, "st_tree_w4b", tree);
                    android.widget.Toast.makeText(this,
                            getString(R.string.c_st_granted), android.widget.Toast.LENGTH_SHORT).show();
                } else {
                    StatusStore.setTreeUri(this, "st_dest", tree);
                    android.widget.Toast.makeText(this,
                            getString(R.string.c_st_dest_set), android.widget.Toast.LENGTH_SHORT).show();
                    recreate();
                }
            } catch (Exception ignored) {}
        }
    }

    private void startDownload(UpdateChecker.ManifestInfo m) {
        updStatus.setText(getString(R.string.c_set_dl_status));
        updBtn.setEnabled(false);
        updBtn.setAlpha(0.6f);
        final File dst = new File(UpdateChecker.updateDir(this), "boooo-update-" + m.versionCode + ".apk");
        new Thread(() -> {
            try {
                UpdateChecker.download(this, dst, m.apkUrl, (done, total) -> {
                    final String s;
                    if (total > 0) {
                        s = getString(R.string.c_set_dl_prog_pct, String.valueOf((int) (done * 100 / total)),
                                fmtMb(done), fmtMb(total));
                    } else {
                        s = getString(R.string.c_set_dl_prog, fmtMb(done));
                    }
                    runOnUiThread(() -> updStatus.setText(s));
                });
                final boolean ok;
                boolean okRes;
                try {
                    okRes = UpdateChecker.shaMatches(dst, m.sha256);
                } catch (Exception e) {
                    okRes = false;
                }
                ok = okRes;
                runOnUiThread(() -> {
                    updBtn.setEnabled(true);
                    updBtn.setAlpha(1f);
                    if (!ok) {
                        dst.delete();
                        updStatus.setText(getString(R.string.c_set_sha_fail));
                        new android.app.AlertDialog.Builder(this)
                                .setTitle(getString(R.string.c_set_corrupt_title))
                                .setMessage(getString(R.string.c_set_corrupt_msg))
                                .setPositiveButton(getString(R.string.c_set_ok), null)
                                .show();
                        return;
                    }
                    updStatus.setText(getString(R.string.c_set_sha_ok));
                    installFile(dst);
                });
            } catch (Exception e) {
                String msg = e.getMessage() == null ? getString(R.string.c_set_unknown_err) : e.getMessage();
                final String fmsg = msg;
                runOnUiThread(() -> {
                    updBtn.setEnabled(true);
                    updBtn.setAlpha(1f);
                    updStatus.setText(getString(R.string.c_set_dl_fail, fmsg));
                    Toast.makeText(this, fmsg, Toast.LENGTH_LONG).show();
                });
            }
        }, "upd-download").start();
    }

    private void installFile(File apk) {
        if (UpdateChecker.canInstall(this)) {
            UpdateChecker.install(this, apk);
        } else {
            pendingInstall = apk;
            Toast.makeText(this, getString(R.string.c_set_allow_install), Toast.LENGTH_LONG).show();
            UpdateChecker.openInstallPermissionSettings(this);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pendingInstall != null) {
            File apk = pendingInstall;
            pendingInstall = null;
            if (apk.exists() && UpdateChecker.canInstall(this)) {
                UpdateChecker.install(this, apk);
            }
        }
    }

    private String fmtMb(long bytes) {
        double mb = bytes / 1048576.0;
        return mb >= 1
                ? String.format(java.util.Locale.US, "%.1f MB", mb)
                : String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0);
    }

    private int neutral() {
        boolean dark = getSp().getInt("dark", 0) == 1;
        return dark ? 0xFF1A1E29 : 0xFF111827;
    }

    private int cardColor() {
        // v6.4 fix: read the real day/night mode — the legacy "dark" key was
        // disconnected from the mode switch, so cards never followed it
        return Night.cardBg(this);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ================= v6.7: privacy & comfort helpers =================

    /** Compact full-width action button used by the privacy card. */
    private TextView miniBtn(String label) {
        TextView b = new TextView(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(14);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(14), dp(10), dp(14), dp(10));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(16));
        g.setColor(THEME_COLORS[getSp().getInt("theme", 0)]);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(8), dp(10), dp(8), 0);
        b.setLayoutParams(lp);
        Neon.press(b);
        return b;
    }

    /** ✅/⬜ preference row (autoRow idiom) for the comfort toggles. */
    private void toggleRow(LinearLayout c, String label, String hint, String key, int def) {
        TextView row = new TextView(this);
        Runnable[] paint = new Runnable[1];
        paint[0] = () -> {
            boolean on = getSp().getInt(key, def) == 1;
            row.setText((on ? "✅ " : "⬜ ") + label);
            row.setTextColor(on ? Neon.LIME : 0xFFDCE7F5);
        };
        row.setTextSize(14);
        row.setPadding(dp(4), dp(10), dp(4), dp(4));
        row.setOnClickListener(v -> {
            getSp().edit().putInt(key, getSp().getInt(key, def) == 1 ? 0 : 1).apply();
            paint[0].run();
        });
        paint[0].run();
        c.addView(row);
        TextView h = note(hint);
        h.setTextSize(12);
        h.setTextColor(0xFF8FA3BF);
        c.addView(h);
    }

    /** v6.7: set or change the PIN (current code required when one exists). */
    private void pinDialog() {
        boolean has = getSp().getString("pin_hash", "").length() > 0;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(12), dp(24), 0);
        final android.widget.EditText[] fields = new android.widget.EditText[has ? 3 : 2];
        String[] hints = has
                ? new String[]{getString(R.string.c_set_pin_cur),
                        getString(R.string.c_set_pin_new),
                        getString(R.string.c_set_pin_again)}
                : new String[]{getString(R.string.c_set_pin_new),
                        getString(R.string.c_set_pin_again)};
        for (int i = 0; i < fields.length; i++) {
            fields[i] = new android.widget.EditText(this);
            fields[i].setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                    | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
            fields[i].setHint(hints[i]);
            fields[i].setMaxLines(1);
            box.addView(fields[i], new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle(getString(R.string.c_set_pin_dlg_title))
                .setView(box)
                .setNegativeButton(getString(R.string.c_set_saf_back), null)
                .setPositiveButton(getString(R.string.c_set_ok), (d, w) -> {
                    int off = has ? 1 : 0;
                    String nw = fields[off].getText().toString().trim();
                    String ag = fields[off + 1].getText().toString().trim();
                    if (has && !Neon.sha256Hex(fields[0].getText().toString().trim())
                            .equals(getSp().getString("pin_hash", ""))) {
                        Toast.makeText(this, getString(R.string.c_set_pin_cur_wrong),
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (nw.length() < 4) {
                        Toast.makeText(this, getString(R.string.c_set_pin_short),
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (!nw.equals(ag)) {
                        Toast.makeText(this, getString(R.string.c_set_pin_mismatch),
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    getSp().edit().putString("pin_hash", Neon.sha256Hex(nw)).apply();
                    Toast.makeText(this, getString(R.string.c_set_pin_saved),
                            Toast.LENGTH_SHORT).show();
                }).show();
    }

    /** v6.7: remove the PIN after verifying the current code. */
    private void pinRemoveDialog() {
        final android.widget.EditText in = new android.widget.EditText(this);
        in.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        in.setHint(getString(R.string.c_set_pin_cur));
        in.setMaxLines(1);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(dp(24), dp(12), dp(24), 0);
        box.addView(in, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new android.app.AlertDialog.Builder(this)
                .setTitle(getString(R.string.c_set_pin_dlg_title))
                .setView(box)
                .setNegativeButton(getString(R.string.c_set_saf_back), null)
                .setPositiveButton(getString(R.string.c_set_pin_remove), (d, w) -> {
                    if (Neon.sha256Hex(in.getText().toString().trim())
                            .equals(getSp().getString("pin_hash", ""))) {
                        getSp().edit().remove("pin_hash").apply();
                        Toast.makeText(this, getString(R.string.c_set_pin_removed),
                                Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, getString(R.string.c_set_pin_cur_wrong),
                                Toast.LENGTH_SHORT).show();
                    }
                }).show();
    }

    /** v6.7: share the last crash log for faster, evidence-based support. */
    private void shareCrashReport() {
        try {
            java.io.File f = new java.io.File(getFilesDir(), "last_crash.txt");
            if (!f.exists() || f.length() == 0) {
                Toast.makeText(this, getString(R.string.c_set_crash_none),
                        Toast.LENGTH_SHORT).show();
                return;
            }
            java.io.FileInputStream fi = new java.io.FileInputStream(f);
            long skip = Math.max(0, f.length() - 4000);
            fi.skip(skip);
            byte[] b = new byte[4000];
            int n = fi.read(b);
            fi.close();
            String txt = new String(b, 0, Math.max(0, n), "UTF-8");
            android.content.Intent s = new android.content.Intent(
                    android.content.Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(android.content.Intent.EXTRA_SUBJECT,
                            "Boooo crash report v" + UpdateChecker.installedVersionName(this))
                    .putExtra(android.content.Intent.EXTRA_TEXT, txt);
            startActivity(android.content.Intent.createChooser(s,
                    getString(R.string.c_set_crash_btn)));
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.c_set_crash_none),
                    Toast.LENGTH_SHORT).show();
        }
    }

    // ================= v7.0: Aurora Cloud Resolver helpers (§8) =================

    /** Configure the optional resolver endpoint (URL + token, stored locally). */
    private void cloudConfigDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(12), dp(24), 0);
        final android.widget.EditText url = new android.widget.EditText(this);
        url.setHint(getString(R.string.c_cloud_url_hint));
        url.setText(getSp().getString("cloud_url", ""));
        url.setMaxLines(1);
        final android.widget.EditText tok = new android.widget.EditText(this);
        tok.setHint(getString(R.string.c_cloud_token_hint));
        tok.setText(getSp().getString("cloud_token", ""));
        tok.setMaxLines(1);
        box.addView(url, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(tok, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new android.app.AlertDialog.Builder(this)
                .setTitle(getString(R.string.c_cloud_title))
                .setView(box)
                .setNegativeButton(getString(R.string.c_set_saf_back), null)
                .setPositiveButton(getString(R.string.c_set_ok), (d, w) -> {
                    String u = url.getText().toString().trim();
                    if (u.endsWith("/")) u = u.substring(0, u.length() - 1);
                    getSp().edit()
                            .putString("cloud_url", u)
                            .putString("cloud_token", tok.getText().toString().trim())
                            .apply();
                }).show();
    }

    /** Live /health probe — real answer, no fabricated connectivity. */
    private void cloudTest() {
        final String u = getSp().getString("cloud_url", "");
        if (u.length() == 0) {
            Toast.makeText(this, getString(R.string.c_cloud_need_url),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        Toast.makeText(this, getString(R.string.c_cloud_testing), Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String res;
            try {
                java.net.HttpURLConnection c = (java.net.HttpURLConnection)
                        new java.net.URL(u + "/health").openConnection();
                c.setConnectTimeout(6000);
                c.setReadTimeout(8000);
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                try (java.io.InputStream in = c.getInputStream()) {
                    byte[] b = new byte[4096];
                    int r;
                    while ((r = in.read(b)) >= 0) bo.write(b, 0, r);
                }
                c.disconnect();
                res = bo.toString("UTF-8");
            } catch (Exception e) {
                res = null;
            }
            final boolean ok = res != null && res.contains("\"ok\":true");
            runOnUiThread(() -> Toast.makeText(this, getString(ok
                    ? R.string.c_cloud_ok : R.string.c_cloud_fail),
                    Toast.LENGTH_LONG).show());
        }, "aurora-cloud-test").start();
    }

    private android.content.SharedPreferences getSp() {
        return getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE);
    }

    private LinearLayout card(int color, int pad) {
        // v5.1: every card is a NeonCard — glass + neon hairline + press dip;
        // key cards light up further (border sweep + brackets) where it matters
        NeonCard l = new NeonCard(this);
        l.setBodyFill(color);
        l.setPadding(dp(pad), dp(pad), dp(pad), dp(pad));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(2), dp(8), dp(2), dp(4));
        l.setLayoutParams(lp);
        return l;
    }

    private TextView title(String s, int size, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(Color.WHITE);
        return t;
    }

    private TextView note(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(0xFF8FA3BF);
        t.setPadding(0, dp(4), 0, dp(6));
        return t;
    }

    /** A row of selectable chips persisting index into the given key. */
    private LinearLayout chips(String[] names, String key, int[] values, Runnable after) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, dp(8), 0, 0);
        int sel = getSp().getInt(key, key.equals("pace") || key.equals("bubble_size")
                || key.equals("hist_max") || key.equals("qdef") || key.equals("audio_bitrate")
                || key.equals("vis_dedup") || key.equals("prio_new")
                ? 1 : 0);
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            TextView chip = new TextView(this);
            chip.setText(names[i]);
            chip.setTextSize(13);
            chip.setPadding(dp(14), dp(8), dp(14), dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(8);
            chip.setLayoutParams(lp);
            paintChip(chip, i == sel, key.equals("pace") ? THEME_COLORS[getSp().getInt("theme", 0)] : 0xFF4F46E5);
            chip.setOnClickListener(v -> {
                getSp().edit().putInt(key, values[idx]).apply();
                for (int j = 0; j < row.getChildCount(); j++) {
                    paintChip((TextView) row.getChildAt(j), j == idx,
                            key.equals("pace") ? THEME_COLORS[getSp().getInt("theme", 0)] : 0xFF4F46E5);
                }
                if (after != null) after.run();
                sendApply();
            });
            row.addView(chip);
        }
        return row;
    }

    private void paintChip(TextView chip, boolean selected, int color) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(18));
        g.setColor(selected ? color : 0x6618243E);
        if (selected) g.setStroke(dp(1), 0x4DFFFFFF);
        chip.setBackground(g);
        chip.setTextColor(selected ? Color.WHITE : 0xFF8FA3BF);
    }

    private void applyPace() {
        int pace = getSp().getInt("pace", 1);
        Extractors.paceMs = pace == 0 ? 300 : pace == 1 ? 700 : 1500;
    }

    private void sendApply() {
        Extractors.applyPrefs(this);
        if (OverlayService.running) {
            startService(new Intent(this, OverlayService.class).setAction(OverlayService.ACTION_APPLY));
        }
    }
}
