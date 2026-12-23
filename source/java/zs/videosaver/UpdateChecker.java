package zs.videosaver;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.security.MessageDigest;

/**
 * Self-update engine (v3.1): the settings screen asks the update server for a
 * manifest, compares versions, downloads the new APK into the app's private
 * update folder, verifies its SHA-256 against the manifest and then hands the
 * file to the system installer through ApkProvider. The user updates with one
 * tap from inside the app — no file is sent to them manually.
 */
public final class UpdateChecker {

    /**
     * Update server: the public GitHub repo hosts update.json + the latest APK
     * (raw.githubusercontent.com — permanent, owned by the user, no manual
     * file hand-offs). Every future release is pushed here by the maintainer.
     */
    public static final String UPDATE_URL =
            "https://raw.githubusercontent.com/big7ob1/Booo/main/update.json";

    public static final String PROVIDER_AUTH = "zs.videosaver.apk";
    private static final String UA = "Boooo-Updater/" + Build.VERSION.RELEASE;

    private UpdateChecker() {}

    // ================= manifest =================

    /** Fields of update.json served by the update server. */
    public static class ManifestInfo {
        public int versionCode;
        public String versionName = "";
        public String apkUrl = "";
        public String sha256 = "";
        public String changelog = "";
        public long size = -1;

        static ManifestInfo parse(Context c, String json) throws Exception {
            org.json.JSONObject j = new org.json.JSONObject(json);
            ManifestInfo m = new ManifestInfo();
            m.versionCode = j.getInt("versionCode");
            m.versionName = j.optString("versionName", "");
            m.apkUrl = j.optString("apkUrl", "");
            m.sha256 = j.optString("sha256", "");
            m.changelog = j.optString("changelog", "");
            m.size = j.optLong("size", -1);
            if (m.versionCode <= 0 || m.apkUrl.isEmpty()) {
                throw new Exception(c.getString(R.string.c_upd_incomplete));
            }
            return m;
        }
    }

    /** Fetches and parses update.json from the update server. */
    public static ManifestInfo check(Context c) throws Exception {
        String body = HttpUtil.getString(UPDATE_URL, UA);
        return ManifestInfo.parse(c, body);
    }

    /** versionCode of the app currently installed on this device. */
    public static int installedVersionCode(Context c) throws Exception {
        return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
    }

    public static String installedVersionName(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    // ================= download =================

    public interface ProgressCb { void onProgress(long done, long total); }

    /** App-private folder holding downloaded update APKs (no permission needed). */
    public static File updateDir(Context c) {
        File base = c.getExternalFilesDir(null);
        if (base == null) base = c.getCacheDir();
        File d = new File(base, "update");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /**
     * Downloads the APK to dst following redirects manually, streaming to a
     * .part file first and reporting progress; atomic rename at the end.
     */
    public static void download(Context c, File dst, String urlStr, ProgressCb cb) throws Exception {
        String current = urlStr;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection conn = HttpUtil.open(current, UA, 20000);
            int code;
            try {
                code = conn.getResponseCode();
            } catch (Exception e) {
                try { conn.disconnect(); } catch (Exception ignored) {}
                throw new Exception(c.getString(R.string.c_upd_no_conn));
            }
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null) throw new Exception(c.getString(R.string.c_upd_no_loc));
                current = new java.net.URL(new java.net.URL(current), loc).toString();
                continue;
            }
            if (code != 200) {
                conn.disconnect();
                throw new Exception(c.getString(R.string.c_upd_http_code, code));
            }
            long total = conn.getContentLength();
            File tmp = new File(dst.getAbsolutePath() + ".part");
            InputStream in = conn.getInputStream();
            FileOutputStream out = new FileOutputStream(tmp);
            byte[] buf = new byte[16384];
            long done = 0;
            int n;
            try {
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    done += n;
                    if (cb != null) cb.onProgress(done, total);
                }
                out.flush();
                out.getFD().sync();
            } finally {
                try { out.close(); } catch (Exception ignored) {}
                try { in.close(); } catch (Exception ignored) {}
                conn.disconnect();
            }
            if (total > 0 && done < total) {
                tmp.delete();
                throw new Exception(c.getString(R.string.c_upd_interrupted));
            }
            dst.delete();
            if (!tmp.renameTo(dst)) {
                throw new Exception(c.getString(R.string.c_upd_save_failed));
            }
            return;
        }
        throw new Exception(c.getString(R.string.c_upd_many_redirects));
    }

    // ================= integrity =================

    /** SHA-256 of a file as lowercase hex. */
    public static String sha256Hex(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        FileInputStream in = new FileInputStream(f);
        byte[] buf = new byte[16384];
        int n;
        try {
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        } finally {
            in.close();
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    public static boolean shaMatches(File f, String expected) throws Exception {
        if (expected == null || expected.length() != 64) return false;
        return sha256Hex(f).equalsIgnoreCase(expected.trim());
    }

    // ================= install =================

    /** True when the system will let this app install packages (Android 8+ gate). */
    public static boolean canInstall(Context c) {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                return c.getPackageManager().canRequestPackageInstalls();
            } catch (Exception e) {
                return false;
            }
        }
        return true; // pre-8: the legacy installer handles unknown sources itself
    }

    /** Opens the system page that grants "install unknown apps" for Boooo. */
    public static void openInstallPermissionSettings(Activity a) {
        try {
            a.startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + a.getPackageName())));
        } catch (Exception e) {
            try {
                a.startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + a.getPackageName())));
            } catch (Exception ignored) {}
        }
    }

    /** Hands a downloaded APK to the system installer via ApkProvider. */
    public static void install(Activity a, File apk) {
        Uri uri = Uri.parse("content://" + PROVIDER_AUTH + "/" + apk.getName());
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri, "application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            a.startActivity(i);
        } catch (Exception e) {
            Toast.makeText(a, a.getString(R.string.c_upd_install_fail), Toast.LENGTH_LONG).show();
        }
    }
}
