package zs.videosaver.engine;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.util.ArrayList;
import java.util.List;

/**
 * HyperDownload 3.0 — task persistence (v7.0, §10).
 * First SQLite layer in the project: every download is a recoverable row
 * (URL, source, adapter, bytes, state, retries, validators, destination,
 * timestamps). Migrations via PRAGMA user_version — forward-only, additive.
 */
public final class TaskDB {

    public static final String S_QUEUED = "queued";
    public static final String S_RESOLVING = "resolving";
    public static final String S_DOWNLOADING = "downloading";
    public static final String S_PAUSED = "paused";
    public static final String S_DONE = "done";
    public static final String S_FAILED = "failed";
    public static final String S_CANCELLED = "cancelled";

    public static final class Row {
        public long id;
        public String url, srcUrl, plat, method, filename, mime, dest, err;
        public long expected, downloaded;
        public String state;
        public int retries, prio;
        public long created, completed;
        public String toString() {
            return "#" + id + " " + state + " " + downloaded + "/" + expected + " " + plat + "/" + method;
        }
    }

    private static volatile SQLiteDatabase db;

    private static synchronized SQLiteDatabase get(Context c) {
        if (db == null || !db.isOpen()) {
            SQLiteDatabase d = c.getApplicationContext()
                    .openOrCreateDatabase("aurora_tasks.db", Context.MODE_PRIVATE, null);
            d.execSQL("CREATE TABLE IF NOT EXISTS tasks ("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                    + "url TEXT, src_url TEXT, plat TEXT, method TEXT,"
                    + "filename TEXT, mime TEXT, expected INTEGER DEFAULT 0,"
                    + "downloaded INTEGER DEFAULT 0, state TEXT DEFAULT 'queued',"
                    + "retries INTEGER DEFAULT 0, prio INTEGER DEFAULT 0,"
                    + "etag TEXT, lastmod TEXT, dest TEXT, err TEXT,"
                    + "created INTEGER, completed INTEGER)");
            int v = d.getVersion();
            if (v < 1) d.setVersion(1); // future migrations chain here
            db = d;
        }
        return db;
    }

    public static long insert(Context c, String url, String srcUrl, String plat, String method,
                              String filename, String mime, long expected, String dest, int prio) {
        ContentValues v = new ContentValues();
        v.put("url", url);
        v.put("src_url", srcUrl);
        v.put("plat", plat);
        v.put("method", method);
        v.put("filename", filename);
        v.put("mime", mime);
        v.put("expected", expected);
        v.put("dest", dest);
        v.put("prio", prio);
        v.put("state", S_QUEUED);
        v.put("created", System.currentTimeMillis());
        return get(c).insert("tasks", null, v);
    }

    public static void progress(Context c, long id, long downloaded, long expected) {
        ContentValues v = new ContentValues();
        v.put("downloaded", downloaded);
        if (expected > 0) v.put("expected", expected);
        if (id > 0) get(c).update("tasks", v, "id=?", new String[]{String.valueOf(id)});
    }

    public static void state(Context c, long id, String state, String err) {
        if (id <= 0) return;
        ContentValues v = new ContentValues();
        v.put("state", state);
        if (err != null) v.put("err", err);
        if (S_DONE.equals(state)) v.put("completed", System.currentTimeMillis());
        get(c).update("tasks", v, "id=?", new String[]{String.valueOf(id)});
    }

    public static void retries(Context c, long id, int n) {
        if (id <= 0) return;
        ContentValues v = new ContentValues();
        v.put("retries", n);
        get(c).update("tasks", v, "id=?", new String[]{String.valueOf(id)});
    }

    public static void validators(Context c, long id, String etag, String lastMod) {
        if (id <= 0) return;
        ContentValues v = new ContentValues();
        if (etag != null) v.put("etag", etag);
        if (lastMod != null) v.put("lastmod", lastMod);
        get(c).update("tasks", v, "id=?", new String[]{String.valueOf(id)});
    }

    public static List<Row> list(Context c, boolean onlyActive) {
        List<Row> out = new ArrayList<>();
        Cursor q = get(c).rawQuery("SELECT id,url,src_url,plat,method,filename,mime,expected,"
                + "downloaded,state,retries,prio,dest,err,created,completed FROM tasks "
                + (onlyActive ? "WHERE state IN ('queued','resolving','downloading','paused') " : "")
                + "ORDER BY prio DESC, id DESC", null);
        try {
            while (q.moveToNext()) {
                Row r = new Row();
                r.id = q.getLong(0);
                r.url = q.getString(1);
                r.srcUrl = q.getString(2);
                r.plat = q.getString(3);
                r.method = q.getString(4);
                r.filename = q.getString(5);
                r.mime = q.getString(6);
                r.expected = q.getLong(7);
                r.downloaded = q.getLong(8);
                r.state = q.getString(9);
                r.retries = q.getInt(10);
                r.prio = q.getInt(11);
                r.dest = q.getString(12);
                r.err = q.getString(13);
                r.created = q.getLong(14);
                r.completed = q.getLong(15);
                out.add(r);
            }
        } finally { q.close(); }
        return out;
    }

    public static Row get(Context c, long id) {
        for (Row r : list(c, false)) if (r.id == id) return r;
        return null;
    }

    public static void setDest(Context c, long id, String dest) {
        if (id <= 0) return;
        ContentValues v = new ContentValues();
        v.put("dest", dest);
        get(c).update("tasks", v, "id=?", new String[]{String.valueOf(id)});
    }

    public static void setMethod(Context c, long id, String method) {
        if (id <= 0) return;
        ContentValues v = new ContentValues();
        v.put("method", method);
        get(c).update("tasks", v, "id=?", new String[]{String.valueOf(id)});
    }

    public static void setPrio(Context c, long id, int prio) {
        if (id <= 0) return;
        ContentValues v = new ContentValues();
        v.put("prio", prio);
        get(c).update("tasks", v, "id=?", new String[]{String.valueOf(id)});
    }

    public static void setFilename(Context c, long id, String name) {
        if (id <= 0) return;
        ContentValues v = new ContentValues();
        v.put("filename", name);
        get(c).update("tasks", v, "id=?", new String[]{String.valueOf(id)});
    }

    public static void delete(Context c, long id) {
        if (id > 0) get(c).delete("tasks", "id=?", new String[]{String.valueOf(id)});
    }

    public static void clearFinished(Context c) {
        get(c).delete("tasks", "state IN ('done','failed','cancelled')", null);
    }

    /** Storage analysis line for the Download Center header (§11). */
    public static String analysisLine(Context c) {
        int done = 0, failed = 0, active = 0;
        long bytes = 0;
        for (Row r : list(c, false)) {
            if (S_DONE.equals(r.state)) { done++; bytes += r.expected > 0 ? r.expected : r.downloaded; }
            else if (S_FAILED.equals(r.state)) failed++;
            else active++;
        }
        return done + "✓ " + active + "⏳ " + failed + "✗ · " + human(bytes);
    }

    public static String human(long b) {
        if (b >= 1073741824L) return String.format(java.util.Locale.US, "%.1f GB", b / 1073741824.0);
        if (b >= 1048576L) return String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0);
        return (b / 1024) + " KB";
    }

    private TaskDB() {}
}
