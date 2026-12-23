package zs.videosaver;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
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
    static final String[] THEME_NAMES = {"أزرق", "أخضر", "بنفسجي", "برتقالي", "أحمر",
            "تركواز", "وردي", "ذهبي"};

    private LinearLayout root;
    private int themeIdx;

    // self-update state
    private TextView updBtn;
    private TextView updStatus;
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

    @Override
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
        TextView t1 = title("ضبط", 24, true);
        t1.setTextColor(Color.WHITE);
        header.addView(t1);
        TextView t2 = note("كل شيء تحت سيطرتك — كل تغيير بيتطبق فورًا على الرئيسية والزر العائم");
        t2.setTextColor(0xE6EAF2FF);
        header.addView(t2);
        root.addView(header);

        // search pill
        android.widget.EditText search = new android.widget.EditText(this);
        search.setHint("ابحث في الإعدادات… «بروكسيات» «جودة» «مجلد»");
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

        // ================= 01 — الهوية والمظهر =================
        Group gLook = section("01", "الهوية والمظهر");
        LinearLayout cTheme = new LinearLayout(this);
        cTheme.setOrientation(LinearLayout.VERTICAL);
        cTheme.setPadding(dp(4), dp(4), dp(4), dp(10));
        cTheme.addView(title("لون التطبيق والزر العائم", 15, true));
        cTheme.addView(note("بيغير الزر العائم وزر التشغيل — الأزرار Aurora ثابتة"));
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
                Toast.makeText(this, "الثيم: " + THEME_NAMES[idx], Toast.LENGTH_SHORT).show();
                recreate();
            });
            row.addView(sw);
        }
        cTheme.addView(row);
        gLook.content.addView(cTheme);
        switchRow(gLook, "الوضع الليلي", "خلفية داكنة للوحة العائمة والشاشة", "dark", v -> {
            Toast.makeText(this, "تم التطبيق", Toast.LENGTH_SHORT).show();
        });
        root.addView(gLook.wrap);

        // ================= 02 — المحرك المضاد للحجب =================
        Group gEngine = section("02", "المحرك المضاد للحجب");
        chipsRow(gEngine, "سرعة الطلبات", "الفاصل بين كل طلب تحليل — الآمن مناسب لو بتنزل كتير متواليًا",
                new String[]{"سريع", "متوازن", "آمن"}, "pace", new int[]{0, 1, 2}, () -> {
                    applyPace();
                    Toast.makeText(this, "اتطبقت سرعة الطلبات", Toast.LENGTH_SHORT).show();
                });
        switchRow(gEngine, "طبقة البروكسيات", "عند الحجب: نفس الطلب يعاد عبر بروكسيات عامة — يبدل الـIP تلقائيًا",
                "use_relays", null);
        switchRow(gEngine, "تيك توك بدون علامة مائية", "أولوية للنسخة النظيفة قبل النسخة المعلمة",
                "tiktok_nowm", null);
        chipsRow(gEngine, "الجودة الافتراضية", "الأعلى دايمًا = تنزيل مباشر بأفضل جودة؛ اسألني = اللوحة تعرض الجودات",
                new String[]{"الأعلى دايمًا", "اسألني كل مرة"}, "qdef", new int[]{0, 1}, null);
        switchRow(gEngine, "الوضع الاقتصادي", "أخف جودة افتراضيًا لتوفير الباقة", "eco", null);
        // engine health line (was a standalone card)
        LinearLayout cHp = card(cardColor(), 14);
        cHp.addView(title("🛡 حالة نظام مضاد الحجب", 14, true));
        java.text.SimpleDateFormat hhmm = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault());
        long until = Extractors.quietUntil("instagram");
        String st = until > System.currentTimeMillis()
                ? "وضع هادئ لـانستجرام حتى " + hhmm.format(new java.util.Date(until))
                : "كل الأنظمة طبيعية ✓";
        cHp.addView(note("بروكسيات في فترة تبريد: " + HttpUtil.coolingRelays() + " من 5"
                + " • هويات متصفح متدورة: " + HttpUtil.uaPoolSize() + " — " + st));
        gEngine.content.addView(cHp);
        gEngine.hay += " حالة نظام صحة تبريد هويات";
        root.addView(gEngine.wrap);

        // ================= 03 — الملفات والحفظ =================
        Group gFiles = section("03", "الملفات والحفظ");
        switchRow(gFiles, "اسم الحساب في اسم الملف", "مثال: username_20260101_120000.mp4", "fn_user", null);
        switchRow(gFiles, "التاريخ في اسم الملف", "يسهّل ترتيب الملفات في المعرض", "fn_date", null);
        // filename prefix (input)
        LinearLayout cPfx = new LinearLayout(this);
        cPfx.setOrientation(LinearLayout.VERTICAL);
        cPfx.setPadding(dp(4), dp(8), dp(4), dp(10));
        cPfx.addView(title("بادئة أسماء الملفات", 15, true));
        cPfx.addView(note("مثال: boooo_ تظهر أول أسماء كل ملف محفوظ (اختياري)"));
        android.widget.EditText et = new android.widget.EditText(this);
        et.setHint("اكتب البادئة…");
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
        save.setText("حفظ البادئة ✓");
        save.setTextColor(0xFF9FC2FF);
        save.setPadding(0, dp(8), 0, 0);
        save.setOnClickListener(v -> {
            getSp().edit().putString("fn_prefix",
                    et.getText().toString().replaceAll("[\\\\/:*?\"<>|]", "").trim()).apply();
            Toast.makeText(this, "اتحفظت — هتظهر في أسماء الملفات الجديدة", Toast.LENGTH_SHORT).show();
        });
        cPfx.addView(save);
        gFiles.content.addView(cPfx);
        gFiles.hay += " بادئة أسماء الملفات حفظ";
        chipsRow(gFiles, "عدد عناصر السجل", "آخر التحميلات اللي بتظهر في الشاشة الرئيسية",
                new String[]{"10", "25", "50"}, "hist_max", new int[]{0, 1, 2}, null);
        // save folder card (SAF)
        LinearLayout cSaf = card(cardColor(), 14);
        cSaf.addView(title("📂 مجلد الحفظ", 14, true));
        safNote = note(getSp().getString("saf_tree", "").length() == 0
                ? "افتراضي: المعرض (Pictures/Movies/VideoSaver) — اضغط لاختيار مجلد خاص"
                : "بيتحفظ في مجلد مختار — اضغط للتغيير أو الرجوع للمعرض");
        cSaf.addView(safNote);
        cSaf.setOnClickListener(v -> showSaveFolderDialog());
        gFiles.content.addView(cSaf);
        gFiles.hay += " مجلد حفظ معرض SAF";
        root.addView(gFiles.wrap);

        // ================= 04 — الزر العائم والتنبيهات =================
        Group gBub = section("04", "الزر العائم والتنبيهات");
        chipsRow(gBub, "حجم الزر العائم", "بيتطبق على الزر فوق الشاشة فورًا",
                new String[]{"صغير", "متوسط", "كبير"}, "bubble_size", new int[]{0, 1, 2}, () -> {
                    sendApply();
                    Toast.makeText(this, "تم تغيير حجم الزر", Toast.LENGTH_SHORT).show();
                });
        switchRow(gBub, "الزر العائم بعد إقلاع الجهاز",
                "يرجع الزر تلقائيًا بعد إعادة تشغيل الموبايل", "boot_start", null);
        switchRow(gBub, "اهتزاز عند اكتمال التحميل", "إشعار لمسي سريع عند النجاح", "haptic", null);
        switchRow(gBub, "صوت عند اكتمال التحميل", "نغمة نجاح قصيرة مع الإشعار", "snd_done", null);
        switchRow(gBub, "فتح الملف تلقائيًا بعد التحميل", "بيطلع إشعار بملء الشاشة بزر فتح", "auto_open", null);
        root.addView(gBub.wrap);

        // ================= 05 — الشبكة والتشخيص =================
        Group gNet = section("05", "الشبكة والتشخيص");
        switchRow(gNet, "تحميل على Wi-Fi فقط",
                "أي تحميل على بيانات الموبايل بيترفض بلطف — مفيد لالباقات الصغيرة", "wifi_only", null);
        // network doctor card
        LinearLayout cDoc = card(cardColor(), 14);
        cDoc.addView(title("🩺 طبيب الشبكة", 14, true));
        cDoc.addView(note("فحص سريع لكل منصة: يعرض إيه اللي شغال وإيه اللي محجوب من شبكتك"));
        TextView docBtn = new TextView(this);
        docBtn.setText("⚡ فحص المنصات الآن");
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
            docStatus.setText("جاري الفحص… (لحظات)");
            new Thread(() -> {
                String[] lines;
                try {
                    lines = Extractors.networkProbe();
                } catch (Exception e) {
                    lines = new String[]{"فشل الفحص: " + (e.getMessage() == null ? "?" : e.getMessage())};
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
        docCopy.setText("📋 نسخ تقرير الفحص");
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
                sb.append("Boooo v").append(UpdateChecker.installedVersionName(this))
                        .append(" — تقرير التشخيص\n");
                sb.append("أندرويد: ").append(android.os.Build.VERSION.RELEASE)
                        .append(" • الجهاز: ").append(android.os.Build.MODEL).append('\n');
                sb.append("الهويات المتدورة: ").append(HttpUtil.uaPoolSize()).append('\n');
                try {
                    for (String l : Extractors.networkProbe()) sb.append(l).append('\n');
                } catch (Exception e) {
                    sb.append("فشل الفحص: ").append(e.getMessage()).append('\n');
                }
                // v3.8: the locally stored crash (if any) rides along — the
                // support chat then shows exactly what broke on this device
                String crash = App.lastCrash(this);
                if (crash != null) {
                    sb.append("\n---- آخر عطل مسجل (بيتمسح لما يتنسخ تقرير جديد) ----\n")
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
                        "التقرير اتنسخ — ابعتّه لو حصل مشكلة", Toast.LENGTH_SHORT).show());
            }, "diag-copy").start();
        });
        gNet.content.addView(cDoc);
        gNet.hay += " طبيب شبكة فحص تقرير تشخيص عطل wifi";
        root.addView(gNet.wrap);

        // ================= 06 — حول Boooo =================
        Group gAbout = section("06", "حول Boooo");
        // self-update card
        LinearLayout cUpd = card(cardColor(), 14);
        cUpd.addView(title("البحث عن تحديثات", 14, true));
        cUpd.addView(note("زر واحد يشيك على أحدث نسخة من سيرفر التحديث، ينزلها ويثبتها من جوه التطبيق — من غير أي ملف خارجي"));
        String verLine = "النسخة الحالية: v" + UpdateChecker.installedVersionName(this);
        int verCode = 0;
        try {
            verCode = UpdateChecker.installedVersionCode(this);
        } catch (Exception ignored) {}
        verLine += " (" + verCode + ")";
        long lastCheck = getSp().getLong("upd_last_check", 0);
        if (lastCheck > 0) {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.getDefault());
            verLine += " • آخر فحص: " + f.format(new java.util.Date(lastCheck));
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
        updBtn = new TextView(this);
        updBtn.setText("🔍 فحص وتحديث الآن");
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
        gAbout.content.addView(cUpd);
        gAbout.hay += " تحديث إصدار نسخة فحص";
        // changelog + reset (was "عن التطبيق" card)
        LinearLayout cMisc = new LinearLayout(this);
        cMisc.setOrientation(LinearLayout.VERTICAL);
        cMisc.setPadding(dp(4), dp(8), dp(4), dp(4));
        TextView cl = new TextView(this);
        cl.setText("📜 سجل التغييرات");
        cl.setTextColor(0xFF9FC2FF);
        cl.setTextSize(14);
        cl.setPadding(0, dp(4), 0, 0);
        cl.setOnClickListener(v -> showChangelog());
        cMisc.addView(cl);
        TextView rs = new TextView(this);
        rs.setText("♻ إعادة ضبط كل الإعدادات");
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
            Toast.makeText(this, "الإعدادات اترجعت للوضع الافتراضي — سجلك وإحصائياتك وملفاتك زي ما هي", Toast.LENGTH_SHORT).show();
            Extractors.applyPrefs(this);
            sendApply();
            recreate();
        });
        cMisc.addView(rs);
        gAbout.content.addView(cMisc);
        gAbout.hay += " سجل تغييرات إعادة ضبط نسخ تقرير";
        root.addView(gAbout.wrap);

        // default state: first section expanded, rest collapsed
        filterGroups("");
        applyPace();
    }

    // ================= accordion helpers =================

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
        groups.add(g);
        return g;
    }

    private boolean isExpanded(Group g) {
        return g.content.getVisibility() == View.VISIBLE;
    }

    private void setExpanded(Group g, boolean open) {
        g.content.setVisibility(open ? View.VISIBLE : View.GONE);
        g.chevron.setRotation(open ? 180f : 0f);
    }

    /** Search: empty query = first section open; otherwise matching sections
     * show expanded, the rest hide. Matches against section + item titles. */
    private void filterGroups(String q) {
        for (int i = 0; i < groups.size(); i++) {
            Group g = groups.get(i);
            if (q.length() == 0) {
                g.wrap.setVisibility(View.VISIBLE);
                setExpanded(g, i == 0);
            } else if (g.hay.contains(q)) {
                g.wrap.setVisibility(View.VISIBLE);
                setExpanded(g, true);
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
        sw.setText(sw.isChecked() ? "مفعل" : "متوقف");
        sw.setTextColor(0xFF9FC2FF);
        sw.setOnCheckedChangeListener((b, checked) -> {
            getSp().edit().putInt(prefKey, checked ? 1 : 0).apply();
            sw.setText(checked ? "مفعل" : "متوقف");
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
                .setTitle("سجل تغييرات Boooo")
                .setMessage(sb.toString())
                .setPositiveButton("تمام", null)
                .show();
    }

    // ================= self-update flow =================

    private void checkForUpdate() {
        if (checking) return;
        checking = true;
        updBtn.setEnabled(false);
        updBtn.setAlpha(0.6f);
        updStatus.setText("جاري الفحص…");
        new Thread(() -> {
            UpdateChecker.ManifestInfo m = null;
            String err = null;
            try {
                m = UpdateChecker.check();
            } catch (Exception e) {
                err = e.getMessage() == null ? "خطأ غير معروف" : e.getMessage();
            }
            final UpdateChecker.ManifestInfo fm = m;
            final String ferr = err;
            runOnUiThread(() -> {
                checking = false;
                updBtn.setEnabled(true);
                updBtn.setAlpha(1f);
                getSp().edit().putLong("upd_last_check", System.currentTimeMillis()).apply();
                if (ferr != null) {
                    updStatus.setText("تعذر الفحص: " + ferr);
                    Toast.makeText(this, ferr, Toast.LENGTH_LONG).show();
                    return;
                }
                int installed = 0;
                try {
                    installed = UpdateChecker.installedVersionCode(this);
                } catch (Exception ignored) {}
                if (fm.versionCode <= installed) {
                    updStatus.setText("أنت على أحدث نسخة ✓ v" + (fm.versionName.isEmpty()
                            ? String.valueOf(installed) : fm.versionName));
                    new android.app.AlertDialog.Builder(this)
                            .setTitle("التحديثات")
                            .setMessage("أنت على أحدث نسخة بالفعل (v" + (fm.versionName.isEmpty()
                                    ? String.valueOf(installed) : fm.versionName) + ")")
                            .setPositiveButton("تمام", null)
                            .show();
                    return;
                }
                StringBuilder msg = new StringBuilder();
                msg.append("نسخة جديدة متاحة: v").append(fm.versionName)
                        .append(" (").append(fm.versionCode).append(")\n\n");
                if (!fm.changelog.isEmpty()) msg.append("الجديد في النسخة:\n").append(fm.changelog).append("\n\n");
                if (fm.size > 0) msg.append("الحجم: ").append(fmtMb(fm.size)).append("\n\n");
                msg.append("هتنزل من سيرفر التحديث وتتأكد سلامتها (SHA-256) وبعدين يتفتح مثبت الحزم.");
                new android.app.AlertDialog.Builder(this)
                        .setTitle("تحديث جديد متاح")
                        .setMessage(msg.toString())
                        .setNegativeButton("لاحقًا", null)
                        .setPositiveButton("تحميل وتثبيت", (d, w) -> startDownload(fm))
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
                .setTitle("مجلد الحفظ")
                .setMessage("بيتحفظ حاليًا في مجلد مختار. تحب تغيّره ولا ترجع للمعرض؟")
                .setPositiveButton("تغيير المجلد", (d, w) -> pickSaveFolder())
                .setNegativeButton("رجوع للمعرض", (d, w) -> {
                    getSp().edit().remove("saf_tree").apply();
                    if (safNote != null) {
                        safNote.setText("افتراضي: المعرض (Pictures/Movies/VideoSaver) — اضغط لاختيار مجلد خاص");
                    }
                    android.widget.Toast.makeText(this, "رجعنا للحفظ في المعرض ✓",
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
            android.widget.Toast.makeText(this, "الجهاز مش داعم اختيار مجلدات",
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
                    safNote.setText("بيتحفظ في: " + nm + " — اضغط للتغيير أو الرجوع للمعرض");
                }
                android.widget.Toast.makeText(this,
                        "هيتحفظ في المجلد المختار من دلوقتي ✓",
                        android.widget.Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                android.widget.Toast.makeText(this, "تعذر تثبيت صلاحية المجلد",
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void startDownload(UpdateChecker.ManifestInfo m) {
        updStatus.setText("جاري التنزيل…");
        updBtn.setEnabled(false);
        updBtn.setAlpha(0.6f);
        final File dst = new File(UpdateChecker.updateDir(this), "boooo-update-" + m.versionCode + ".apk");
        new Thread(() -> {
            try {
                UpdateChecker.download(dst, m.apkUrl, (done, total) -> {
                    final String s;
                    if (total > 0) {
                        s = "جاري التنزيل: " + (int) (done * 100 / total) + "% ("
                                + fmtMb(done) + " / " + fmtMb(total) + ")";
                    } else {
                        s = "جاري التنزيل: " + fmtMb(done);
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
                        updStatus.setText("فشل التحقق من سلامة الملف");
                        new android.app.AlertDialog.Builder(this)
                                .setTitle("ملف تالف")
                                .setMessage("بصمة الملف مش مطابقة للي على السيرفر — اتأكد من النت وجرب الفحص تاني.")
                                .setPositiveButton("تمام", null)
                                .show();
                        return;
                    }
                    updStatus.setText("تم التحقق من السلامة ✓ — جاري فتح المثبت");
                    installFile(dst);
                });
            } catch (Exception e) {
                String msg = e.getMessage() == null ? "خطأ غير معروف" : e.getMessage();
                final String fmsg = msg;
                runOnUiThread(() -> {
                    updBtn.setEnabled(true);
                    updBtn.setAlpha(1f);
                    updStatus.setText("فشل التنزيل: " + fmsg);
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
            Toast.makeText(this, "اسمح بالتثبيت من المصدر ده، والتحديث هيكمل لوحده أول ما ترجع", Toast.LENGTH_LONG).show();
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
        boolean dark = getSp().getInt("dark", 0) == 1;
        return dark ? 0xFF232936 : 0xFF1B2233;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private android.content.SharedPreferences getSp() {
        return getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE);
    }

    private LinearLayout card(int color, int pad) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(16));
        g.setStroke(dp(1), 0x2696B4FF);
        l.setBackground(g);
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
                || key.equals("hist_max") ? 1 : 0);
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
