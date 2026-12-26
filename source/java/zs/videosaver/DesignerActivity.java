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
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * v6.3 designer & developer page — a proper profile screen, not a credit
 * note: Aurora hero (avatar + name + role + live version badge), a "follow"
 * section with the designer's own social accounts (TikTok / Instagram open
 * the real profiles), direct contact cards (call / WhatsApp) and an app
 * facts footer. Reached from the hero tools row and the floating panel.
 */
public class DesignerActivity extends Activity {

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(Loc.wrap(base));
    }

    /** The designer's own accounts — tap opens the profile in its app. */
    private static final String TIKTOK_URL = "https://www.tiktok.com/@drbirlen";
    private static final String INSTAGRAM_URL = "https://www.instagram.com/drbe_rlin";
    private static final String PHONE = "+201091232230";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView sc = new ScrollView(this);
        sc.setFillViewport(true);
        sc.setBackgroundColor(Night.pageBg(this)); // v6.4: follows day/night
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(dp(18), dp(24), dp(18), dp(96));
        sc.addView(root);
        setContentView(sc);
        // v5.1: pinned dock + staggered entrance for the credit cards
        android.widget.FrameLayout page = new android.widget.FrameLayout(this);
        // v6.0.1 crash fix: detach sc from the window content first
        if (sc.getParent() instanceof ViewGroup) {
            ((ViewGroup) sc.getParent()).removeView(sc);
        }
        sc.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        page.addView(sc);
        View dock = android.view.LayoutInflater.from(this).inflate(R.layout.dock_bar, page, false);
        android.widget.FrameLayout.LayoutParams dlp = new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.BOTTOM);
        int dm = dp(14);
        dlp.setMargins(dm, 0, dm, dp(10));
        dock.setLayoutParams(dlp);
        page.addView(dock);
        setContentView(page);
        Night.apply(this); // v6.2 auto day/night background
        // v6.0.1: dock indices grew with the Status tab — designer is index 5
        Neon.dock(this, 5, () -> {
            Intent i = new Intent(this, MainActivity.class)
                    .putExtra("ny_go", "1")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        });

        // ================= hero — the Aurora identity card =================
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        GradientDrawable g = new GradientDrawable();
        g.setColors(new int[]{0xFF4F46E5, 0xFF7C3AED, 0xFF2563EB});
        g.setOrientation(GradientDrawable.Orientation.TL_BR);
        g.setCornerRadius(dp(26));
        card.setBackground(g);
        card.setPadding(dp(24), dp(28), dp(24), dp(24));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(0, dp(12), 0, 0);
        card.setLayoutParams(clp);
        root.addView(card);

        ImageView photo = new ImageView(this);
        photo.setImageResource(R.drawable.designer);
        GradientDrawable pg = new GradientDrawable();
        pg.setShape(GradientDrawable.OVAL);
        pg.setColor(0xFF1E293B);
        pg.setStroke(dp(3), 0xFF93B4FF);
        photo.setBackground(pg);
        photo.setPadding(dp(3), dp(3), dp(3), dp(3));
        photo.setClipToOutline(true);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(dp(124), dp(124));
        photo.setLayoutParams(plp);
        card.addView(photo);

        card.addView(spacer(14));
        card.addView(title(getString(R.string.b_des_name), 24));
        card.addView(spacer(4));
        card.addView(sub(getString(R.string.b_des_role), 14, 0xFFDCE7F5));
        card.addView(spacer(10));
        // v6.3: the badge carries the LIVE version instead of a frozen one
        String ver = UpdateChecker.installedVersionName(this);
        int verCode = 0;
        try {
            verCode = UpdateChecker.installedVersionCode(this);
        } catch (Exception ignored) {}
        TextView badge = new TextView(this);
        badge.setText(getString(R.string.b_des_badge_live, ver));
        badge.setTextColor(0xFFE8F0FF);
        badge.setTextSize(12);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x33FFFFFF);
        bg.setCornerRadius(dp(10));
        badge.setBackground(bg);
        badge.setPadding(dp(14), dp(6), dp(14), dp(6));
        card.addView(badge);

        root.addView(spacer(22));

        // ================= تابعني — the social section =================
        root.addView(sectionHead(getString(R.string.b_des_social_title)));
        root.addView(socialCard("🎵", getString(R.string.b_des_tiktok_title),
                getString(R.string.b_des_tiktok_handle),
                getString(R.string.b_des_tiktok_hint), 0xFF1E2A3C, 0xFF69C9D0,
                () -> openProfile(TIKTOK_URL, "com.zhiliaoapp.musically")));
        root.addView(socialCard("📸", getString(R.string.b_des_insta_title),
                getString(R.string.b_des_insta_handle),
                getString(R.string.b_des_insta_hint), 0xFF2A1B2E, 0xFFE1306C,
                () -> openProfile(INSTAGRAM_URL, "com.instagram.android")));

        // ================= تواصل مباشر =================
        root.addView(sectionHead(getString(R.string.b_des_contact_title)));
        // phone card
        root.addView(actionCard("📞", PHONE, getString(R.string.b_des_call_hint), () -> {
            try {
                startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + PHONE)));
            } catch (Exception e) {
                Toast.makeText(this, getString(R.string.b_des_call_failed), Toast.LENGTH_SHORT).show();
            }
        }));
        // WhatsApp card
        root.addView(actionCard("💬", getString(R.string.b_des_whatsapp_title),
                getString(R.string.b_des_whatsapp_hint), () -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://wa.me/201091232230")));
            } catch (Exception e) {
                Toast.makeText(this, getString(R.string.b_des_whatsapp_failed), Toast.LENGTH_SHORT).show();
            }
        }));

        // ================= حقائق التطبيق — footer =================
        root.addView(spacer(20));
        LinearLayout facts = new LinearLayout(this);
        facts.setOrientation(LinearLayout.VERTICAL);
        facts.setGravity(Gravity.CENTER_HORIZONTAL);
        GradientDrawable fg = new GradientDrawable();
        fg.setColor(0xE6121C33);
        fg.setCornerRadius(dp(20));
        fg.setStroke(dp(1), 0xFF2A3A5C);
        facts.setBackground(fg);
        facts.setPadding(dp(18), dp(16), dp(18), dp(16));
        facts.addView(sub(getString(R.string.b_des_footer1), 12, 0xFF8FA3BF));
        facts.addView(sub(getString(R.string.b_des_footer2), 12, 0xFF8FA3BF));
        TextView verLine = sub(getString(R.string.c_set_ver_line, ver,
                String.valueOf(verCode)), 11, 0xFF9FC2FF);
        verLine.setPadding(0, dp(6), 0, 0);
        facts.addView(verLine);
        root.addView(facts);
        root.addView(spacer(10));
        sub(getString(R.string.b_des_copyright), 11, 0xFF5A6B85);

        Neon.stagger(root);
    }

    /** Opens a social profile: its own app first, browser as the fallback. */
    private void openProfile(String url, String appPackage) {
        try {
            Intent app = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(appPackage);
            startActivity(app);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception e2) {
                Toast.makeText(this, getString(R.string.b_des_open_failed), Toast.LENGTH_SHORT).show();
            }
        }
    }

    /** v6.3: a colored section header — small capsule + neon text. */
    private LinearLayout sectionHead(String label) {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        View tick = new View(this);
        GradientDrawable tg = new GradientDrawable();
        tg.setCornerRadius(dp(2));
        tg.setColor(Neon.CYAN);
        tick.setBackground(tg);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(dp(4), dp(16));
        tlp.rightMargin = dp(8);
        tick.setLayoutParams(tlp);
        h.addView(tick);
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextColor(0xFFBFD3FF);
        t.setTextSize(14);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        h.addView(t);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(4);
        hlp.bottomMargin = dp(10);
        h.setLayoutParams(hlp);
        return h;
    }

    /** v6.3 social row: brand-tinted glass, icon tile, handle + hint, arrow. */
    private LinearLayout socialCard(String emoji, String title, String handle,
                                    String hint, int tintColor, int brandColor,
                                    Runnable action) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setColor(tintColor);
        g.setCornerRadius(dp(18));
        g.setStroke(dp(1), brandColor);
        c.setBackground(g);
        c.setPadding(dp(14), dp(14), dp(14), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(10));
        c.setLayoutParams(lp);

        TextView tile = new TextView(this);
        tile.setText(emoji);
        tile.setTextSize(20);
        tile.setGravity(Gravity.CENTER);
        GradientDrawable tg = new GradientDrawable();
        tg.setCornerRadius(dp(14));
        tg.setColor(0x24FFFFFF);
        tg.setStroke(dp(1), brandColor);
        tile.setBackground(tg);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(dp(46), dp(46));
        tile.setLayoutParams(tlp);
        c.addView(tile);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = dp(14);
        col.setLayoutParams(clp);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(t);
        TextView hd = new TextView(this);
        hd.setText(handle);
        hd.setTextColor(brandColor);
        hd.setTextSize(13);
        hd.setTypeface(Typeface.DEFAULT_BOLD);
        hd.setPadding(0, dp(2), 0, 0);
        col.addView(hd);
        TextView h = new TextView(this);
        h.setText(hint);
        h.setTextColor(0xFF8FA3BF);
        h.setTextSize(10.5f);
        h.setPadding(0, dp(2), 0, 0);
        col.addView(h);
        c.addView(col);

        TextView arrow = new TextView(this);
        arrow.setText("‹");
        arrow.setTextColor(brandColor);
        arrow.setTextSize(20);
        c.addView(arrow);
        c.setOnClickListener(v -> action.run());
        Neon.press(c);
        return c;
    }

    private LinearLayout actionCard(String emoji, String title, String hint, Runnable action) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xF0141E38);
        g.setCornerRadius(dp(18));
        g.setStroke(dp(1), 0xFF2A3A5C);
        c.setBackground(g);
        c.setPadding(dp(18), dp(16), dp(18), dp(16));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(10));
        c.setLayoutParams(lp);

        TextView e = new TextView(this);
        e.setText(emoji);
        e.setTextSize(24);
        c.addView(e);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.leftMargin = dp(14);
        col.setLayoutParams(clp);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(t);
        TextView h = new TextView(this);
        h.setText(hint);
        h.setTextColor(0xFF8FA3BF);
        h.setTextSize(11);
        col.addView(h);
        c.addView(col);

        TextView arrow = new TextView(this);
        arrow.setText("‹");
        arrow.setTextColor(0xFF9FC2FF);
        arrow.setTextSize(20);
        c.addView(arrow);
        c.setOnClickListener(v -> action.run());
        Neon.press(c);
        return c;
    }

    private TextView title(String s, int size) {
        GlitchText t = new GlitchText(this);
        t.setText(s);
        t.setTextColor(Color.WHITE);
        t.setTextSize(size);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView sub(String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(size);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private TextView spacer(int h) {
        TextView t = new TextView(this);
        t.setText(" ");
        t.setTextSize(1);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(h));
        t.setLayoutParams(lp);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private static class ScrollView extends android.widget.ScrollView {
        ScrollView(Activity a) { super(a); }
    }
}
