package zs.videosaver;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * v5.1 "NEON://NIGHT-CITY" — the shared cyberpunk UI kit: palette, motion
 * helpers, the pinned bottom dock, the animated accordion, haptics, the
 * one-shot HUD boot overlay and pulsing status dots. Pure framework API only;
 * every looping animation cancels on detach so nothing leaks or drains.
 */
public final class Neon {

    // ---- palette: night-city neon ----
    public static final int BG0   = 0xFF04060E;   // deepest backdrop
    public static final int PANEL = 0xFF0A1226;   // card body
    public static final int CYAN  = 0xFF00E5FF;   // primary neon
    public static final int MAG   = 0xFFFF2E97;   // secondary neon
    public static final int VIO   = 0xFF8B5CF6;   // tertiary
    public static final int LIME  = 0xFFB4FF39;   // success
    public static final int RED   = 0xFFFF3B5C;   // danger
    public static final int TXT   = 0xFFE6F1FF;
    public static final int DIM   = 0xFF8FA3C8;
    public static final int LINE  = 0xFF223258;   // hairline

    private static boolean sBooted = false;

    private Neon() {}

    public static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    /** Fractional dp for hairline strokes and small offsets. */
    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    /** Glass-panel background with a neon hairline — the standard skin. */
    public static GradientDrawable panel(Context c, int fill, int stroke, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(c, radiusDp));
        g.setStroke(Math.max(1, Math.round(c.getResources().getDisplayMetrics().density)), stroke);
        return g;
    }

    /** Press micro-motion + haptic tick — one call on every tappable. */
    public static void press(View v) {
        if (v == null) return;
        v.setOnTouchListener((vv, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    haptic(vv);
                    vv.animate().scaleX(0.96f).scaleY(0.96f).setDuration(70).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    vv.animate().scaleX(1f).scaleY(1f).setDuration(110)
                            .setInterpolator(new DecelerateInterpolator()).start();
                    break;
            }
            return false; // let the click handler run
        });
    }

    /** Short HUD tick (API 26+, silently skipped below). */
    public static void haptic(View v) {
        try {
            if (v.getContext().getSharedPreferences(OverlayService.PREFS,
                    android.content.Context.MODE_PRIVATE).getInt("haptic", 1) != 1) return;
            if (Build.VERSION.SDK_INT >= 26) {
                Vibrator vm = (Vibrator) v.getContext().getSystemService(Context.VIBRATOR_SERVICE);
                if (vm != null) vm.vibrate(VibrationEffect.createOneShot(10, 26));
            }
        } catch (Exception ignored) {}
    }

    /** v6.7: privacy shield — block screenshots & recents preview while on. */
    public static void applySecure(Activity a) {
        try {
            boolean on = a.getSharedPreferences(OverlayService.PREFS,
                    a.MODE_PRIVATE).getInt("secure_on", 0) == 1;
            if (on) a.getWindow().addFlags(
                    android.view.WindowManager.LayoutParams.FLAG_SECURE);
            else a.getWindow().clearFlags(
                    android.view.WindowManager.LayoutParams.FLAG_SECURE);
        } catch (Exception ignored) {}
    }

    /** v6.7: shared SHA-256 (PIN hashing) — one source of truth. */
    public static String sha256Hex(String s) {
        try {
            java.security.MessageDigest md =
                    java.security.MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) { return ""; }
    }

    /** Forward navigation with the neon slide/fade pair. */
    public static void go(Activity a, Intent i) {
        a.startActivity(i);
        a.overridePendingTransition(R.anim.ny_in, R.anim.ny_out);
    }

    /** Tab-style jump: opens the target and closes the current screen. */
    public static void switchTab(Activity a, Intent i) {
        a.startActivity(i);
        a.finish();
        a.overridePendingTransition(R.anim.ny_in, R.anim.ny_out);
    }

    /**
     * Back navigation with the neon transition.
     * v6.3 fix: switchTab() closes the screen it came from, so a bare finish()
     * on a tab screen (browser / library / studio) meant "quit the app".
     * Tab screens now return home instead; Main and the player keep plain
     * finish (player sits above the library which is still alive below it).
     */
    public static void back(Activity a) {
        if (!(a instanceof MainActivity) && !(a instanceof PlayerActivity)) {
            Intent i = new Intent(a, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            a.startActivity(i);
            a.finish();
            a.overridePendingTransition(R.anim.ny_in, R.anim.ny_out);
            return;
        }
        a.finish();
        a.overridePendingTransition(R.anim.ny_in, R.anim.ny_out);
    }

    /** Staggered entrance for a freshly rendered list/section. Long lists
     * (40+) just appear — animating hundreds of rows wastes frames. */
    // ============ v7.1: Cairo — the app-wide typeface ============
    private static android.graphics.Typeface cairoR, cairoB;

    /** Cairo Regular/Bold from assets (static instanced weights), cached. */
    public static android.graphics.Typeface cairo(Context c, boolean bold) {
        if (cairoR == null) {
            try {
                cairoR = android.graphics.Typeface.createFromAsset(
                        c.getAssets(), "fonts/Cairo-Regular.ttf");
            } catch (Exception e) {
                cairoR = android.graphics.Typeface.create("sans-serif",
                        android.graphics.Typeface.NORMAL);
            }
        }
        if (cairoB == null) {
            try {
                cairoB = android.graphics.Typeface.createFromAsset(
                        c.getAssets(), "fonts/Cairo-Bold.ttf");
            } catch (Exception e) {
                cairoB = android.graphics.Typeface.create("sans-serif",
                        android.graphics.Typeface.BOLD);
            }
        }
        return bold ? cairoB : cairoR;
    }

    /** Routes every text view in the tree to Cairo, keeping bold/italic. */
    public static void applyCairo(View v) {
        if (v instanceof android.widget.TextView) {
            android.widget.TextView t = (android.widget.TextView) v;
            android.graphics.Typeface tf = t.getTypeface();
            int style = tf == null ? 0 : tf.getStyle();
            try {
                t.setTypeface(cairo(t.getContext(),
                        (style & android.graphics.Typeface.BOLD) != 0), style);
            } catch (Exception ignored) {}
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) applyCairo(g.getChildAt(i));
        }
    }

    public static void stagger(ViewGroup g) {
        if (g == null || g.getChildCount() > 40) return;
        applyCairo(g);
        long d = 0;
        for (int i = 0; i < g.getChildCount(); i++) {
            View c = g.getChildAt(i);
            c.setAlpha(0f);
            c.setTranslationY(dp(g.getContext(), 16));
            c.animate().alpha(1f).translationY(0f).setDuration(260).setStartDelay(d)
                    .setInterpolator(new DecelerateInterpolator(1.6f)).start();
            d += 36;
        }
    }

    /**
     * Animated accordion open/close. With animate=false (search filtering,
     * initial state) it falls back to the instant VISIBLE/GONE switch.
     * The running animator is parked in the view tag so re-taps cancel clean.
     */
    public static void expand(final View content, boolean open, boolean animate) {
        Object prev = content.getTag();
        if (prev instanceof ValueAnimator) ((ValueAnimator) prev).cancel();
        if (!animate || content.getParent() == null) {
            content.setVisibility(open ? View.VISIBLE : View.GONE);
            return;
        }
        final ViewGroup.LayoutParams lp = content.getLayoutParams();
        if (open) {
            content.setVisibility(View.VISIBLE);
            content.measure(
                    View.MeasureSpec.makeMeasureSpec(((View) content.getParent()).getWidth(),
                            View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            final int target = Math.max(content.getMeasuredHeight(), 1);
            lp.height = 0;
            content.requestLayout();
            ValueAnimator va = ValueAnimator.ofInt(0, target);
            va.setDuration(230);
            va.setInterpolator(new DecelerateInterpolator(1.4f));
            va.addUpdateListener(an -> {
                lp.height = (int) an.getAnimatedValue();
                content.requestLayout();
            });
            va.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator a) {
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    content.requestLayout();
                    content.setTag(null);
                }
            });
            content.setTag(va);
            va.start();
        } else {
            final int from = Math.max(content.getHeight(), 0);
            ValueAnimator va = ValueAnimator.ofInt(from, 0);
            va.setDuration(200);
            va.addUpdateListener(an -> {
                lp.height = (int) an.getAnimatedValue();
                content.requestLayout();
            });
            va.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator a) {
                    content.setVisibility(View.GONE);
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                    content.setTag(null);
                }
            });
            content.setTag(va);
            va.start();
        }
    }

    /** One-shot HUD boot overlay: scanlines, glitch logotype, loader bar. */
    public static void boot(final Activity a) {
        if (sBooted) return;
        sBooted = true;
        try {
            final FrameLayout ov = new FrameLayout(a);
            ov.setBackgroundColor(0xF604060E);
            ov.setClickable(true);
            Scanlines sc = new Scanlines(a);
            sc.setSweep(true);
            ov.addView(sc, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            LinearLayout col = new LinearLayout(a);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER);
            GlitchText logo = new GlitchText(a);
            logo.setText("BOOOO");
            logo.setTextColor(Color.WHITE);
            logo.setTextSize(42);
            logo.setTypeface(Typeface.DEFAULT_BOLD);
            logo.setLetterSpacing(0.22f);
            logo.setGravity(Gravity.CENTER);
            col.addView(logo);
            TextView sub = new TextView(a);
            sub.setText(a.getString(R.string.d_ny_boot_sub));
            sub.setTextColor(CYAN);
            sub.setTextSize(11);
            sub.setTypeface(Typeface.MONOSPACE);
            sub.setLetterSpacing(0.18f);
            sub.setGravity(Gravity.CENTER);
            sub.setPadding(0, dp(a, 8), 0, dp(a, 16));
            col.addView(sub);
            CyberBar bar = new CyberBar(a);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(a, 190), dp(a, 5));
            blp.gravity = Gravity.CENTER_HORIZONTAL;
            bar.setLayoutParams(blp);
            bar.setIndeterminate(true);
            col.addView(bar);
            ov.addView(col, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER));
            col.setAlpha(0f);
            col.animate().alpha(1f).setDuration(260).start();
            final Runnable dismiss = () -> ov.animate().alpha(0f).setDuration(280)
                    .withEndAction(() -> {
                        try {
                            ((ViewGroup) a.getWindow().getDecorView()).removeView(ov);
                        } catch (Exception ignored) {}
                    }).start();
            ov.setOnClickListener(v -> dismiss.run());
            ov.postDelayed(dismiss, 1150);
            ((ViewGroup) a.getWindow().getDecorView()).addView(ov,
                    new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT));
        } catch (Exception ignored) {}
    }

    /** Pulsing status dot (recording-light style). Cancels on detach. */
    public static View pulseDot(Context c, int color, int sizeDp) {
        View d = new View(c) {
            private ObjectAnimator an;
            @Override protected void onAttachedToWindow() {
                super.onAttachedToWindow();
                an = ObjectAnimator.ofFloat(this, View.ALPHA, 1f, 0.25f);
                an.setDuration(700);
                an.setRepeatCount(ValueAnimator.INFINITE);
                an.setRepeatMode(ValueAnimator.REVERSE);
                an.start();
            }
            @Override protected void onDetachedFromWindow() {
                if (an != null) an.cancel();
                super.onDetachedFromWindow();
            }
        };
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        d.setBackground(g);
        d.setLayoutParams(new ViewGroup.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return d;
    }

    /**
     * Wires the pinned bottom dock on any screen that inflated dock_bar (or
     * carries it in XML). active: 0 library, 1 status studio, 2 browser,
     * 4 settings, 5 designer (-1 = home/no highlight). coreAction replaces
     * the center paste core (index 3).
     */
    public static void dock(final Activity a, int active, Runnable coreAction) {
        final ViewGroup root = a.findViewById(R.id.dockRoot);
        if (root == null) return;
        // v6.3: the center core overhangs the dock's top edge (-margin) —
        // without disabling clipping it was drawn cut off on every screen
        root.setClipChildren(false);
        root.setClipToPadding(false);
        if (root.getParent() instanceof ViewGroup) {
            ((ViewGroup) root.getParent()).setClipChildren(false);
            ((ViewGroup) root.getParent()).setClipToPadding(false);
        }
        Neon.applyCairo(root); // v7.1: dock labels ride the Cairo system too
        int[] ids = {R.id.btnLibrary, R.id.btnStatus, R.id.btnBrowser, R.id.btnDockCore,
                R.id.btnSettings, R.id.btnDesigner};
        Class<?>[] targets = {LibraryActivity.class, StatusStudioActivity.class,
                BrowserActivity.class, null, SettingsActivity.class, DesignerActivity.class};
        for (int i = 0; i < ids.length; i++) {
            final View it = a.findViewById(ids[i]);
            if (it == null) continue;
            press(it);
            // v6.0.1 fix: the paste core moved to index 3 when the Status tab
            // joined the dock — index 2 is the browser now
            if (i == 3) {
                if (coreAction != null) it.setOnClickListener(v -> coreAction.run());
            } else {
                final Class<?> t = targets[i];
                it.setOnClickListener(v -> switchTab(a, new Intent(a, t)));
            }
        }
        if (active >= 0 && active != 3) {
            View it = a.findViewById(ids[active]);
            if (it instanceof ViewGroup) {
                ViewGroup vg = (ViewGroup) it;
                for (int j = 0; j < vg.getChildCount(); j++) {
                    View ch = vg.getChildAt(j);
                    if (ch instanceof ImageView) ch.setAlpha(1f);
                    else if (ch instanceof TextView) ((TextView) ch).setTextColor(CYAN);
                }
                View dot = pulseDot(a, CYAN, 4);
                LinearLayout.LayoutParams dlp =
                        new LinearLayout.LayoutParams(dp(a, 4), dp(a, 4));
                dlp.topMargin = dp(a, 2);
                dlp.gravity = Gravity.CENTER_HORIZONTAL;
                dot.setLayoutParams(dlp);
                vg.addView(dot);
            }
        }
        // v6.2: unseen-status counter badge on the Status tab (btnStatus)
        try {
            int unseen = a.getSharedPreferences(OverlayService.PREFS, Activity.MODE_PRIVATE)
                    .getInt("st_unseen_count", 0);
            View statusBtn = a.findViewById(R.id.btnStatus);
            if (unseen > 0 && statusBtn instanceof ViewGroup) {
                TextView badge = new TextView(a);
                badge.setText(unseen > 99 ? "99+" : String.valueOf(unseen));
                badge.setTextSize(10);
                badge.setTypeface(Typeface.DEFAULT_BOLD);
                badge.setTextColor(0xFFFFFFFF);
                badge.setGravity(Gravity.CENTER);
                badge.setMinWidth(dp(a, 18));
                badge.setPadding(dp(a, 4), dp(a, 1), dp(a, 4), dp(a, 1));
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(MAG);
                bg.setCornerRadius(dp(a, 9));
                badge.setBackground(bg);
                FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP | Gravity.END);
                blp.setMargins(0, dp(a, 2), dp(a, 2), 0);
                badge.setLayoutParams(blp);
                ((ViewGroup) statusBtn).addView(badge);
            }
        } catch (Exception ignored) {}
        root.setTranslationY(dp(a, 80));
        root.setAlpha(0f);
        root.animate().translationY(0f).alpha(1f).setDuration(300).setStartDelay(60)
                .setInterpolator(new DecelerateInterpolator(1.5f)).start();
    }
}
