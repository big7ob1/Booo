package zs.videosaver;

/**
 * v5.0 i18n: locale override per pref "lang" ("sys"/"ar"/"en", default sys).
 * Every activity and service wraps its base context through wrap() inside
 * attachBaseContext, so all string resources resolve against the chosen
 * locale. The DEFAULT resource values are Arabic (values/), English lives in
 * values-en/ — with "sys" the device locale picks automatically, matching
 * Android conventions (no custom key→map layer needed).
 */
public final class Loc {
    private Loc() {}

    /** Mirrors the pref — read by code without a Context (LinkDetector names). */
    public static volatile String lang = "sys";

    public static String read(android.content.Context c) {
        return c.getSharedPreferences(OverlayService.PREFS,
                android.content.Context.MODE_PRIVATE).getString("lang", "sys");
    }

    public static android.content.Context wrap(android.content.Context base) {
        String l = read(base);
        lang = l;
        if (l.equals("sys")) return base; // follow the device locale
        java.util.Locale target = new java.util.Locale(l);
        java.util.Locale cur = base.getResources().getConfiguration().locale;
        if (cur != null && cur.getLanguage().equals(target.getLanguage())) return base;
        java.util.Locale.setDefault(target);
        android.content.res.Configuration cfg = new android.content.res.Configuration();
        cfg.setLocale(target);
        cfg.setLayoutDirection(target);
        return base.createConfigurationContext(cfg);
    }

    /** English display? — used by context-free UI helpers (platform names). */
    public static boolean isEnglish() {
        if ("en".equals(lang)) return true;
        if ("ar".equals(lang)) return false;
        return java.util.Locale.getDefault().getLanguage().startsWith("en");
    }
}
