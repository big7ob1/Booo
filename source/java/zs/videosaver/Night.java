package zs.videosaver;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.util.SparseIntArray;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * v6.4 — day/night that ACTUALLY transforms the app. v6.2 only swapped the
 * window root background (and the "day" variant was nearly identical to the
 * night one, so flipping the switch looked like nothing happened). Now:
 *
 * 1. real light aurora drawables (bg_deep_day / bg_dock_day),
 * 2. a curated dark→light recolor pass over the whole view tree — every
 *    TextView hint/text color, ColorDrawable and (API 29+) GradientDrawable
 *    background goes through DAY_MAP,
 * 3. vectors re-inked to a dark slate — but only on light surfaces: anything
 *    sitting on a colorful card (hero gradients, the dock core, social tiles)
 *    keeps its light styling,
 * 4. light status bar (dark icons) in day mode,
 * 5. PlayerActivity is intentionally skipped — video surfaces stay dark.
 *
 * Screens that paint themselves must route their colors here: pageBg() for
 * full-screen programmatic canvases, and the tree pass covers the rest.
 */
public final class Night {

    private Night() {}

    private static int mode(Context c) {
        android.content.SharedPreferences sp =
                c.getSharedPreferences(OverlayService.PREFS, Context.MODE_PRIVATE);
        int m = sp.getInt("thememode", -1);
        if (m >= 0) return m;
        // migration: the old dark switch carries over (on → night, off → auto)
        return sp.getInt("dark", 0) == 1 ? 1 : 0;
    }

    /** 7am–7pm = day when on automatic. */
    public static boolean isDay(Context c) {
        int m = mode(c);
        if (m == 1) return false;
        if (m == 2) return true;
        int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        return h >= 7 && h < 19;
    }

    /** Floating-panel compatibility — the old "dark" switch consumer. */
    public static boolean dark(Context c) {
        return !isDay(c);
    }

    /** Background of the frame hosting programmatic screens (library, studio, designer). */
    public static int pageBg(Context c) {
        return isDay(c) ? 0xFFF2F5FB : Neon.BG0;
    }

    /** Card body for programmatic builders (settings cards, studio rows). */
    public static int cardBg(Context c) {
        return isDay(c) ? 0xFFFFFFFF : 0xFF1B2233;
    }

    /**
     * Swaps the XML layout root background and — in day mode — runs the
     * recolor pass over the whole tree. Call once AFTER the final
     * setContentView in every activity.
     */
    public static void apply(Activity a) {
        try {
            // the player stays cinematic dark by design
            if (a instanceof PlayerActivity) return;
            ViewGroup content = a.findViewById(android.R.id.content);
            if (content == null || content.getChildCount() == 0) return;
            View root = content.getChildAt(0);
            if (root != null) {
                boolean day = isDay(a);
                root.setBackgroundResource(day
                        ? R.drawable.bg_deep_day : R.drawable.bg_deep_v4);
                if (day) restyle(root, a);
                Neon.applyCairo(root); // v7.1: Cairo on every view built by now
            }
            lightStatusBar(a, isDay(a));
        } catch (Exception ignored) {}
    }

    /** v7.1: re-ink views built AFTER the boot pass (dynamic rows, live lists). */
    public static void reink(Activity a) {
        try {
            if (!isDay(a)) return;
            ViewGroup content = a.findViewById(android.R.id.content);
            if (content == null || content.getChildCount() == 0) return;
            View root = content.getChildAt(0);
            if (root != null) {
                restyle(root, a);
                Neon.applyCairo(root);
            }
        } catch (Exception ignored) {}
    }

    /** Text/hint colors: unmapped LIGHT inks on paper are the white-on-white
     *  bug — any bright unmapped color now folds into the slate ink. */
    private static int mapText(int color) {
        int m = DAY_MAP.get(color, Integer.MIN_VALUE);
        if (m != Integer.MIN_VALUE) return m;
        float lum = luminance(color | 0xFF000000);
        if (lum > 0.72f) {
            // mix the bright ink 78% toward slate so it reads on paper
            int r = Math.round(Color.red(color) * 0.22f + 0x16 * 0.78f);
            int g = Math.round(Color.green(color) * 0.22f + 0x21 * 0.78f);
            int b = Math.round(Color.blue(color) * 0.22f + 0x3B * 0.78f);
            return 0xFF000000 | (r << 16) | (g << 8) | b;
        }
        return color;
    }

    private static void lightStatusBar(Activity a, boolean day) {
        try {
            Window w = a.getWindow();
            View d = w.getDecorView();
            int f = d.getSystemUiVisibility();
            if (day) f |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            else f &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            d.setSystemUiVisibility(f);
        } catch (Exception ignored) {}
    }

    // ============================ the recolor pass ============================

    /** dark theme value → day equivalent (ink, accents darkened for contrast,
     *  cards to white/paper, hairlines to slate). */
    private static final SparseIntArray DAY_MAP = new SparseIntArray();
    static {
        // ink — bright text becomes deep slate ink
        DAY_MAP.put(0xFFFFFFFF, 0xFF16213B);
        DAY_MAP.put(0xFFE6F1FF, 0xFF1A2340); // Neon.TXT
        DAY_MAP.put(0xFFE8F0FF, 0xFF1D2A47);
        DAY_MAP.put(0xFFEEF2FF, 0xFF223052);
        DAY_MAP.put(0xFFF5F8FF, 0xFF223052);
        DAY_MAP.put(0xFFDCE7F5, 0xFF24314E);
        DAY_MAP.put(0xFFBFD3FF, 0xFF2E4270);
        DAY_MAP.put(0xFFA6B8FF, 0xFF33527A);
        DAY_MAP.put(0xFF9FC2FF, 0xFF3A5680);
        DAY_MAP.put(0xFF93B4FF, 0xFF3A5680);
        DAY_MAP.put(0xFF8FA3BF, 0xFF5D6E8A);
        DAY_MAP.put(0xFF8FA3C8, 0xFF5D6E8A); // Neon.DIM
        DAY_MAP.put(0xFF6B7FA3, 0xFF6E7E9B);
        DAY_MAP.put(0xFF5A6B85, 0xFF8794AB);
        DAY_MAP.put(0xFF4A5B78, 0xFF93A0B5);
        // accents — same hue, darkened enough to read on paper
        DAY_MAP.put(0xFF00E5FF, 0xFF0077B6); // Neon.CYAN
        DAY_MAP.put(0xFF69C9D0, 0xFF0E7C8C); // tiktok brand
        DAY_MAP.put(0xFFE1306C, 0xFFC2185B); // instagram brand
        DAY_MAP.put(0xFFFF2E97, 0xFFC2185B); // Neon.MAG
        DAY_MAP.put(0xFF8B5CF6, 0xFF6D28D9); // Neon.VIO
        DAY_MAP.put(0xFF7C3AED, 0xFF6528D9);
        DAY_MAP.put(0xFF4F46E5, 0xFF4338CA);
        DAY_MAP.put(0xFF2563EB, 0xFF1D4ED8);
        DAY_MAP.put(0xFFB4FF39, 0xFF548C1E); // Neon.LIME
        DAY_MAP.put(0xFF8FE8C2, 0xFF1E8E5A);
        DAY_MAP.put(0xFF00E1A0, 0xFF0F8F63);
        DAY_MAP.put(0xFF2EE6A8, 0xFF0F8F63);
        DAY_MAP.put(0xFFFFD166, 0xFFB07A00);
        DAY_MAP.put(0xFFFF3B5C, 0xFFC62828); // Neon.RED
        DAY_MAP.put(0xFFFF6B6B, 0xFFB3382E);
        DAY_MAP.put(0xFFFFA726, 0xFFB26A00);
        // hairlines / strokes
        DAY_MAP.put(0xFF2A3A5C, 0xFFC9D4E6);
        DAY_MAP.put(0xFF223258, 0xFFCFD9E7);
        DAY_MAP.put(0xFF1E2A46, 0xFFD5DEEC);
        DAY_MAP.put(0x1A96B4FF, 0x3344689A);
        DAY_MAP.put(0x2696B4FF, 0x3344689A);
        DAY_MAP.put(0x3396B4FF, 0x4444689A);
        DAY_MAP.put(0x4D96B4FF, 0x5544689A);
        // solid dark surfaces → paper
        DAY_MAP.put(0xFF04060E, 0xFFF4F6FB); // Neon.BG0
        DAY_MAP.put(0xFF0A1226, 0xFFFFFFFF); // Neon.PANEL
        DAY_MAP.put(0xFF0B1120, 0xFFF2F5FB);
        DAY_MAP.put(0xFF071022, 0xFFF3F6FB);
        DAY_MAP.put(0xFF0C1322, 0xFFF5F7FB);
        DAY_MAP.put(0xFF0F1830, 0xFFF7F9FD);
        DAY_MAP.put(0xFF101A2E, 0xFFF5F7FC);
        DAY_MAP.put(0xFF111B31, 0xFFF4F7FC);
        DAY_MAP.put(0xFF121C33, 0xFFF4F7FC);
        DAY_MAP.put(0xFF141E38, 0xFFF1F4FA);
        DAY_MAP.put(0xFF16223B, 0xFFF2F5FA);
        DAY_MAP.put(0xFF1B2233, 0xFFFFFFFF);
        DAY_MAP.put(0xFF232936, 0xFFF6F8FC);
        DAY_MAP.put(0xF0141E38, 0xF2FFFFFF); // designer action cards
        DAY_MAP.put(0xE6121C33, 0xF2FFFFFF); // designer facts card
        DAY_MAP.put(0xF604060E, 0xE6FFFFFF); // toast/box overlays
        // translucent dark scrims → translucent paper
        DAY_MAP.put(0x3304060E, 0x33FFFFFF);
        DAY_MAP.put(0x5504060E, 0x55FFFFFF);
        DAY_MAP.put(0x6604060E, 0x66FFFFFF);
        DAY_MAP.put(0x8804060E, 0x88FFFFFF);
        DAY_MAP.put(0x9904060E, 0x99FFFFFF);
        DAY_MAP.put(0xAA04060E, 0xAAFFFFFF);
        DAY_MAP.put(0x22071022, 0x1F44689A); // unselected chip body
    }

    private static int map(int color) {
        int m = DAY_MAP.get(color, Integer.MIN_VALUE);
        if (m != Integer.MIN_VALUE) return m;
        float lum = luminance(color | 0xFF000000);
        int alpha = Color.alpha(color);
        if (lum < 0.30f) {
            // unmapped dark: solid → paper, translucent → paper scrim
            return alpha == 0xFF ? 0xFFF4F6FB : (alpha << 24) | 0xFFFFFF;
        }
        return color; // already light or an accent we keep
    }

    private static float luminance(int rgb) {
        float r = Color.red(rgb) / 255f;
        float g = Color.green(rgb) / 255f;
        float b = Color.blue(rgb) / 255f;
        return 0.2126f * r + 0.7152f * g + 0.0722f * b;
    }

    private static boolean bright(int rgb) {
        return luminance(rgb) > 0.5f;
    }

    /** Best-effort solid color of a drawable; MIN_VALUE = can't resolve. */
    private static int resolveColor(Drawable d) {
        if (d instanceof ColorDrawable) return ((ColorDrawable) d).getColor();
        if (Build.VERSION.SDK_INT >= 29 && d instanceof GradientDrawable) {
            try { return ((GradientDrawable) d).getColor().getDefaultColor(); } catch (Exception ignored) {}
        }
        if (d instanceof LayerDrawable) {
            LayerDrawable ld = (LayerDrawable) d;
            for (int i = 0; i < ld.getNumberOfLayers(); i++) {
                int c = resolveColor(ld.getDrawable(i));
                if (c != Integer.MIN_VALUE) return c;
            }
        }
        return Integer.MIN_VALUE;
    }

    /**
     * True when the view sits on a surface that STAYS dark/colorful in day
     * mode (hero gradients, the dock core orb, tinted social tiles) — its
     * light text/icons must not be re-inked.
     */
    private static boolean onColorful(View v) {
        View p = v;
        while (p.getParent() instanceof View) {
            p = (View) p.getParent();
            int c = resolveColor(p.getBackground());
            if (c != Integer.MIN_VALUE && !bright(c)) return true;
        }
        return false;
    }

    private static void recolorDrawable(View v, Context c) {
        Drawable b = v.getBackground();
        if (b == null) return;
        // named swap: the dock glass gets its own light variant
        try {
            if (b.getConstantState() != null && c.getResources().getDrawable(
                    R.drawable.bg_dock).getConstantState().equals(b.getConstantState())) {
                v.setBackgroundResource(R.drawable.bg_dock_day);
                return;
            }
        } catch (Exception ignored) {}
        if (b instanceof ColorDrawable) {
            int old = ((ColorDrawable) b).getColor();
            int nw = map(old);
            if (nw != old) {
                Drawable m = b.mutate();
                if (m instanceof ColorDrawable) {
                    ((ColorDrawable) m).setColor(nw);
                    v.setBackground(m);
                }
            }
            return;
        }
        if (Build.VERSION.SDK_INT >= 29 && b instanceof GradientDrawable) {
            GradientDrawable gd = (GradientDrawable) b;
            try {
                int old = gd.getColor().getDefaultColor();
                int nw = map(old);
                if (nw != old) {
                    ((GradientDrawable) b.mutate()).setColor(nw);
                    v.setBackground(b);
                }
            } catch (Exception ignored) {}
            return;
        }
        if (b instanceof RippleDrawable) {
            RippleDrawable rd = (RippleDrawable) b;
            for (int i = 0; i < rd.getNumberOfLayers(); i++) recolorLayer(rd.getDrawable(i));
        }
    }

    private static void recolorLayer(Drawable d) {
        if (d instanceof ColorDrawable) {
            ColorDrawable cd = (ColorDrawable) d;
            int old = cd.getColor();
            int nw = map(old);
            if (nw != old) cd.setColor(nw);
        } else if (Build.VERSION.SDK_INT >= 29 && d instanceof GradientDrawable) {
            try {
                GradientDrawable gd = (GradientDrawable) d;
                int old = gd.getColor().getDefaultColor();
                int nw = map(old);
                if (nw != old) gd.setColor(nw);
            } catch (Exception ignored) {}
        }
    }

    private static void restyle(View v, Context c) {
        if (v instanceof TextView) {
            TextView t = (TextView) v;
            if (!onColorful(v)) {
                int tc = t.getCurrentTextColor();
                int mc = mapText(tc);
                if (mc != tc) t.setTextColor(mc);
                int hc = t.getCurrentHintTextColor();
                int mh = mapText(hc);
                if (mh != hc) t.setHintTextColor(mh);
            }
        }
        if (v instanceof ImageView) {
            ImageView iv = (ImageView) v;
            if (iv.getDrawable() != null
                    && iv.getDrawable() instanceof android.graphics.drawable.VectorDrawable
                    && !onColorful(v)
                    && v.getId() != R.id.btnDockCore
                    && (v.getParent() == null
                        || ((View) v.getParent()).getId() != R.id.btnDockCore)) {
                iv.setColorFilter(0xFF33527A, android.graphics.PorterDuff.Mode.SRC_IN);
            }
        }
        recolorDrawable(v, c);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) restyle(g.getChildAt(i), c);
        }
    }
}
