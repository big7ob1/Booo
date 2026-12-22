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

/**
 * Settings screen (v2.0): theme color, dark mode, filename parts, TikTok
 * watermark preference, request pacing, default quality, haptics, auto-open
 * and bubble size — every change applies instantly and reaches the floating
 * panel through the ACTION_APPLY broadcast.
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

    // self-update state (card 17)
    private TextView updBtn;
    private TextView updStatus;
    private File pendingInstall;
    private boolean checking;

    // v3.7: save folder (SAF) card state
    private TextView safNote;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScrollView sc = new ScrollView(this);
        sc.setFillViewport(true);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setLayoutParams(new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        sc.addView(root);
        setContentView(sc);

        int theme = getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE).getInt("theme", 0);
        int base = theme >= 0 && theme < THEME_COLORS.length ? THEME_COLORS[theme] : THEME_COLORS[0];

        // header
        LinearLayout header = card(base, 24);
        TextView t1 = title("الإعدادات", 22, true);
        t1.setTextColor(Color.WHITE);
        header.addView(t1);
        TextView t2 = note("كل تغيير بيتطبق فورًا على الشاشة الرئيسية والزر العائم");
        t2.setTextColor(0xD8E2FF);
        header.addView(t2);
        root.addView(header);

        // 1) theme color
        LinearLayout cTheme = card(neutral(), 16);
        cTheme.addView(title("1. لون التطبيق والزر العائم", 16, true));
        cTheme.addView(note("بيغير الهيدر والأزرار الرئيسية واللوحة العائمة"));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, dp(10), 0, dp(4));
        for (int i = 0; i < THEME_COLORS.length; i++) {
            final int idx = i;
            View sw = new View(this);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(40), dp(40));
            if (i > 0) lp.leftMargin = dp(10);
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
        root.addView(cTheme);

        // 2) dark mode
        root.addView(switchCard(2, "2. الوضع الليلي", "خلفية داكنة للوحة العائمة والشاشة", "dark", v -> {
            Toast.makeText(this, "تم التطبيق", Toast.LENGTH_SHORT).show();
        }));

        // 3) username in filename
        root.addView(switchCard(3, "3. اسم الحساب في اسم الملف", "مثال: username_20260101_120000.mp4", "fn_user", null));

        // 4) date in filename
        root.addView(switchCard(4, "4. التاريخ في اسم الملف", "يسهّل ترتيب الملفات في المعرض", "fn_date", null));

        // 5) tiktok no-watermark
        root.addView(switchCard(5, "5. تيك توك بدون علامة مائية", "أولوية للنسخة النظيفة قبل النسخة المعلمة", "tiktok_nowm", null));

        // 6) request pace
        LinearLayout cPace = card(neutral(), 16);
        cPace.addView(title("6. سرعة الطلبات (منع الحجب)", 16, true));
        cPace.addView(note("الفاصل بين كل طلب تحليل — الآمن مناسب لو بتنزل كتير متواليًا"));
        cPace.addView(chips(new String[]{"سريع", "متوازن", "آمن"}, "pace", new int[]{0, 1, 2}, () -> {
            applyPace();
            Toast.makeText(this, "اتطبقت سرعة الطلبات", Toast.LENGTH_SHORT).show();
        }));
        root.addView(cPace);

        // 7) default quality
        LinearLayout cQ = card(neutral(), 16);
        cQ.addView(title("7. الجودة الافتراضية", 16, true));
        cQ.addView(note("الأعلى دايمًا = تنزيل مباشر بأفضل جودة؛ اسألني = اللوحة تعرض الجودات"));
        cQ.addView(chips(new String[]{"الأعلى دايمًا", "اسألني كل مرة"}, "qdef", new int[]{0, 1}, null));
        root.addView(cQ);

        // 8) haptic on done
        root.addView(switchCard(8, "8. اهتزاز عند اكتمال التحميل", "إشعار لمسي سريع عند النجاح", "haptic", null));

        // 9) auto open
        root.addView(switchCard(9, "9. فتح الملف تلقائيًا بعد التحميل", "بيطلع إشعار بملء الشاشة بزر فتح", "auto_open", null));

        // 10) bubble size
        LinearLayout cB = card(neutral(), 16);
        cB.addView(title("10. حجم الزر العائم", 16, true));
        cB.addView(note("بيتطبق على الزر فوق الشاشة فورًا"));
        cB.addView(chips(new String[]{"صغير", "متوسط", "كبير"}, "bubble_size", new int[]{0, 1, 2}, () -> {
            sendApply();
            Toast.makeText(this, "تم تغيير حجم الزر", Toast.LENGTH_SHORT).show();
        }));
        root.addView(cB);

        // 11) relays kill-switch (anti-block engine)
        root.addView(switchCard(11, "11. طبقة البروكسيات (مضاد الحجب)",
                "عند الحجب: نفس الطلب يعاد عبر بروكسيات عامة — يبدل الـIP تلقائيًا", "use_relays", null));

        // 12) sound on done
        root.addView(switchCard(12, "12. صوت عند اكتمال التحميل", "نغمة نجاح قصيرة مع الإشعار", "snd_done", null));

        // 13) eco mode
        root.addView(switchCard(13, "13. الوضع الاقتصادي", "أخف جودة افتراضيًا لتوفير الباقة", "eco", null));

        // 14) boot start
        root.addView(switchCard(14, "14. الزر العائم بعد إقلاع الجهاز",
                "يرجع الزر تلقائيًا بعد إعادة تشغيل الموبايل", "boot_start", null));

        // v3.4) Wi-Fi only — protect the mobile quota
        root.addView(switchCard(15, "15. تحميل على Wi-Fi فقط",
                "أي تحميل على بيانات الموبايل بيترفض بلطف — مفيد لالباقات الصغيرة", "wifi_only", null));

        // 15) filename prefix
        LinearLayout cPfx = card(cardColor(), 16);
        cPfx.addView(title("16. بادئة أسماء الملفات", 16, true));
        cPfx.addView(note("مثال: boooo_ تظهر أول أسماء كل ملف محفوظ (اختياري)"));
        android.widget.EditText et = new android.widget.EditText(this);
        et.setHint("اكتب البادئة…");
        et.setTextColor(Color.WHITE);
        et.setHintTextColor(0xFF5A6B85);
        et.setTextSize(13);
        et.setText(getSp().getString("fn_prefix", ""));
        GradientDrawable eg = new GradientDrawable();
        eg.setColor(0xFF0D1729);
        eg.setCornerRadius(dp(12));
        eg.setStroke(dp(1), 0xFF2A3A5C);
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
        root.addView(cPfx);

        // 16) history size
        LinearLayout cH = card(cardColor(), 16);
        cH.addView(title("17. عدد عناصر السجل", 16, true));
        cH.addView(note("آخر التحميلات اللي بتظهر في الشاشة الرئيسية"));
        cH.addView(chips(new String[]{"10", "25", "50"}, "hist_max", new int[]{0, 1, 2}, null));
        root.addView(cH);

        // 17) self-update (check / download / install from inside the app)
        LinearLayout cUpd = card(cardColor(), 16);
        cUpd.addView(title("18. البحث عن تحديثات", 16, true));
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
        cUpd.addView(updBtn);
        root.addView(cUpd);

        // anti-block health card
        LinearLayout cHp = card(cardColor(), 16);
        cHp.addView(title("🛡 حالة نظام مضاد الحجب", 16, true));
        java.text.SimpleDateFormat hhmm = new java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault());
        long until = Extractors.quietUntil("instagram");
        String st = until > System.currentTimeMillis()
                ? "وضع هادئ لـانستجرام حتى " + hhmm.format(new java.util.Date(until))
                : "كل الأنظمة طبيعية ✓";
        cHp.addView(note("بروكسيات في فترة تبريد: " + HttpUtil.coolingRelays() + " من 5"
                + " • هويات متصفح متدورة: " + HttpUtil.uaPoolSize() + " — " + st));
        root.addView(cHp);

        // v3.7: save folder card
        LinearLayout cSaf = card(cardColor(), 16);
        cSaf.addView(title("📂 مجلد الحفظ", 16, true));
        safNote = note(getSp().getString("saf_tree", "").length() == 0
                ? "افتراضي: المعرض (Pictures/Movies/VideoSaver) — اضغط لاختيار مجلد خاص"
                : "بيتحفظ في مجلد مختار — اضغط للتغيير أو الرجوع للمعرض");
        cSaf.addView(safNote);
        cSaf.setOnClickListener(v -> showSaveFolderDialog());
        root.addView(cSaf);

        // v3.3: network doctor — per-platform reachability probe
        LinearLayout cDoc = card(cardColor(), 16);
        cDoc.addView(title("🩺 طبيب الشبكة", 16, true));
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
        root.addView(cDoc);

        // v3.4: copy the probe report to the clipboard — for support chats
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

        // changelog + reset
        LinearLayout cMisc = card(cardColor(), 16);
        cMisc.addView(title("عن التطبيق", 16, true));
        TextView cl = new TextView(this);
        cl.setText("📜 سجل التغييرات");
        cl.setTextColor(0xFF9FC2FF);
        cl.setTextSize(14);
        cl.setPadding(0, dp(8), 0, 0);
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
        root.addView(cMisc);

        applyPace();
    }

    private void showChangelog() {
        StringBuilder sb = new StringBuilder();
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

    // ================= v3.7: save folder (SAF) =================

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
        g.setCornerRadius(dp(14));
        l.setBackground(g);
        l.setPadding(dp(pad), dp(pad), dp(pad), dp(pad));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(14), dp(10), dp(14), 0);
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

    private LinearLayout switchCard(int num, String label, String hint, String prefKey, View.OnClickListener extra) {
        LinearLayout c = card(cardColor(), 16);
        c.addView(title(num + ". " + label, 16, true));
        c.addView(note(hint));
        // keys that start OFF (everything else ships enabled)
        boolean off = prefKey.equals("auto_open") || prefKey.equals("snd_done") || prefKey.equals("eco");
        Switch sw = new Switch(this);
        sw.setChecked(getSp().getInt(prefKey, off ? 0 : 1) == 1);
        sw.setText(sw.isChecked() ? "مفعل" : "متوقف");
        sw.setTextColor(0xFF9FC2FF);
        sw.setOnCheckedChangeListener((b, checked) -> {
            getSp().edit().putInt(prefKey, checked ? 1 : 0).apply();
            sw.setText(checked ? "مفعل" : "متوقف");
            if (extra != null) extra.onClick(sw);
            sendApply();
        });
        c.addView(sw);
        return c;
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
            paintChip(chip, i == sel, key.equals("pace") ? THEME_COLORS[getSp().getInt("theme", 0)] : 0xFF2563EB);
            chip.setOnClickListener(v -> {
                getSp().edit().putInt(key, values[idx]).apply();
                for (int j = 0; j < row.getChildCount(); j++) {
                    paintChip((TextView) row.getChildAt(j), j == idx,
                            key.equals("pace") ? THEME_COLORS[getSp().getInt("theme", 0)] : 0xFF2563EB);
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
        g.setColor(selected ? color : 0xFF2A3247);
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
