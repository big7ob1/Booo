package zs.videosaver;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * v3.8: catches every uncaught crash to a local file. No third-party SDK and
 * nothing ever leaves the device — the diagnostic report in settings attaches
 * the stored report, so a crash on any user's phone shows up in the support
 * chat they already send. Native (JNI) crashes are outside this hook by
 * design; everything Java-side lands here.
 */
public class App extends android.app.Application {

    private static final String CRASH_FILE = "last_crash.txt";

    @Override
    public void onCreate() {
        super.onCreate();
        // v6.5: load bundled platform rules + any cached live copy, and check
        // GitHub for a newer rules.json at most every 6 hours — platform
        // breakage is repaired by rules, not APK updates
        try {
            RuleBook.init(this);
            RuleBook.autoCheck(this);
        } catch (Throwable ignored) {}
        final Thread.UncaughtExceptionHandler prev =
                Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                String txt = "وقت العطل: " + new SimpleDateFormat(
                        "yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date())
                        + "\nالنسخة: " + UpdateChecker.installedVersionName(this)
                        + " (" + UpdateChecker.installedVersionCode(this) + ")"
                        + "\nأندرويد: " + android.os.Build.VERSION.SDK_INT
                        + " — " + android.os.Build.MODEL
                        + "\nالخيط: " + t.getName()
                        + "\n\n" + sw;
                FileOutputStream fo = openFileOutput(CRASH_FILE, MODE_PRIVATE);
                fo.write(txt.getBytes("UTF-8"));
                fo.close();
            } catch (Throwable ignored) {}
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    /** v7.1: record a CAUGHT crash (screens that recover instead of dying). */
    public static void noteCrash(android.content.Context c, Throwable e) {
        try {
            java.io.StringWriter sw = new java.io.StringWriter();
            e.printStackTrace(new java.io.PrintWriter(sw));
            String txt = "وقت العطل: " + new SimpleDateFormat(
                    "yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date())
                    + " (مُعالَج داخل الشاشة)\nالنسخة: "
                    + UpdateChecker.installedVersionName(c)
                    + " (" + UpdateChecker.installedVersionCode(c) + ")"
                    + "\nأندرويد: " + android.os.Build.VERSION.SDK_INT
                    + " — " + android.os.Build.MODEL
                    + "\n\n" + sw;
            FileOutputStream fo = c.openFileOutput(CRASH_FILE, MODE_PRIVATE);
            fo.write(txt.getBytes("UTF-8"));
            fo.close();
        } catch (Throwable ignored) {}
    }

    /** The stored crash report — null when no crash was caught yet. */
    public static String lastCrash(android.content.Context c) {
        try {
            File f = new File(c.getFilesDir(), CRASH_FILE);
            if (!f.exists() || f.length() == 0) return null;
            byte[] b = new byte[(int) Math.min(f.length(), 20000)];
            FileInputStream in = new FileInputStream(f);
            int n = in.read(b);
            in.close();
            return n > 0 ? new String(b, 0, n, "UTF-8") : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Drops the stored report — used after it was copied into a diagnostic. */
    public static void clearCrash(android.content.Context c) {
        try { new File(c.getFilesDir(), CRASH_FILE).delete(); } catch (Throwable ignored) {}
    }
}
