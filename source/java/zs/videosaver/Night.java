package zs.videosaver;

import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/**
 * v6.2 — automatic day/night look. One decision point for the whole app:
 * "thememode" (0 = follow the device clock, 1 = always night, 2 = always day).
 * Day is NOT a bright theme — it is the same aurora glass lifted one step, so
 * every white/neon text keeps its contrast and no screen needs a re-layout.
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

    /** Background of the frame hosting programmatic screens (library, studio). */
    public static int pageBg(Context c) {
        return isDay(c) ? 0xFF0B1120 : Neon.BG0;
    }

    /**
     * Swaps the XML layout root background after setContentView — call once in
     * every activity that ships a fixed bg_deep_v4 root.
     */
    public static void apply(Activity a) {
        try {
            ViewGroup content = a.findViewById(android.R.id.content);
            if (content == null || content.getChildCount() == 0) return;
            View root = content.getChildAt(0);
            if (root != null) {
                root.setBackgroundResource(isDay(a)
                        ? R.drawable.bg_deep_day : R.drawable.bg_deep_v4);
            }
        } catch (Exception ignored) {}
    }
}
