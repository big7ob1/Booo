package zs.videosaver;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * v6.0 Aurora Status Studio — the scanner behind the WhatsApp status saver.
 *
 * Reads ONLY the directory tree the user explicitly granted through SAF
 * (persistable URI permission): WhatsApp → Android/media/com.whatsapp/…,
 * WhatsApp Business → Android/media/com.whatsapp.w4b/…, then walks it (max
 * depth 6) to find ".Statuses" media. Never touches WhatsApp databases,
 * private sandboxes, encrypted stores, or network endpoints — expired
 * statuses that the provider no longer exposes simply do not appear.
 */
public final class StatusStore {

    private StatusStore() {}

    /** One visible status medium (photo or video). */
    public static final class Item {
        public final Uri uri;
        public final String name;
        public final String mime;
        public final long size;
        public final long ts;
        public final boolean video;
        Item(Uri uri, String name, String mime, long size, long ts, boolean video) {
            this.uri = uri; this.name = name; this.mime = mime;
            this.size = size; this.ts = ts; this.video = video;
        }
    }

    // ---- granted trees / destination (persisted URI permissions) ----

    public static String treeUri(Context c, String key) {
        return prefs(c).getString(key, "");
    }

    public static void setTreeUri(Context c, String key, Uri tree) {
        prefs(c).edit().putString(key, tree.toString()).apply();
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(OverlayService.PREFS, Context.MODE_PRIVATE);
    }

    // ---- saved-state registry (duplicates + indicators) ----

    public static boolean isSaved(Context c, String name) {
        return prefs(c).getStringSet("st_saved_set", new HashSet<>()).contains(name);
    }

    public static void markSaved(Context c, String name) {
        Set<String> s = new HashSet<>(prefs(c)
                .getStringSet("st_saved_set", new HashSet<>()));
        s.add(name);
        prefs(c).edit().putStringSet("st_saved_set", s).apply();
    }

    // ---- v6.2 seen registry (watched/unwatched filter + the dock badge) ----
    // A saved status counts as seen too — "new" means untouched by the user.

    public static boolean isSeen(Context c, String name) {
        return prefs(c).getStringSet("st_seen_set", new HashSet<>()).contains(name)
                || isSaved(c, name);
    }

    public static void markSeen(Context c, String name) {
        Set<String> s = new HashSet<>(prefs(c)
                .getStringSet("st_seen_set", new HashSet<>()));
        s.add(name);
        prefs(c).edit().putStringSet("st_seen_set", s).apply();
    }

    /** Items the user never opened or saved — drives the badge on the dock. */
    public static int unseenCount(Context c, List<Item> items) {
        int n = 0;
        for (Item it : items) if (!isSeen(c, it.name)) n++;
        return n;
    }

    public static void storeUnseen(Context c, int n) {
        prefs(c).edit().putInt("st_unseen_count", n).apply();
    }

    public static int storedUnseen(Context c) {
        return prefs(c).getInt("st_unseen_count", 0);
    }

    // ---- the scanner ----

    /** Whitelisted media extensions (anything else is ignored). */
    private static final Set<String> IMG = new HashSet<>();
    private static final Set<String> VID = new HashSet<>();
    static {
        for (String e : new String[]{"jpg", "jpeg", "png", "webp"}) IMG.add(e);
        for (String e : new String[]{"mp4", "mkv", "3gp", "webm", "mov"}) VID.add(e);
    }

    private static String ext(String name) {
        int i = name == null ? -1 : name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase();
    }

    /**
     * Scans the granted tree on a worker thread (caller's choice). Finds the
     * ".Statuses" directories wherever the document provider exposes them and
     * returns visible image/video items sorted newest-first. Duplicate
     * display names collapse to the newest copy.
     */
    public static List<Item> scan(Context c, String treeKey) {
        List<Item> out = new ArrayList<>();
        String saved = treeUri(c, treeKey);
        if (saved.length() == 0) return out;
        try {
            Uri tree = Uri.parse(saved);
            String rootId = DocumentsContract.getTreeDocumentId(tree);
            // BFS over directories — ".Statuses" can sit at any level below
            // the grant depending on what the user picked
            List<String> queue = new ArrayList<>();
            queue.add(rootId);
            List<String> statusDirs = new ArrayList<>();
            int depth = 0;
            int visited = 0;
            while (!queue.isEmpty() && depth < 6 && visited < 200) {
                List<String> next = new ArrayList<>();
                for (String dirId : queue) {
                    if (visited++ > 200) break;
                    String name = docName(c, tree, dirId);
                    if (name != null && name.toLowerCase().contains(".statuses")) {
                        statusDirs.add(dirId);
                        continue; // statuses hold plain media, don't descend further
                    }
                    next.addAll(childrenDirs(c, tree, dirId));
                }
                queue = next;
                depth++;
            }
            // if the user granted the .Statuses folder itself
            String rootName = docName(c, tree, rootId);
            if (rootName != null && rootName.toLowerCase().contains(".statuses")
                    && statusDirs.isEmpty()) {
                statusDirs.add(rootId);
            }
            for (String dirId : statusDirs) {
                collectMedia(c, tree, dirId, out);
            }
        } catch (Exception ignored) {}
        // newest first + duplicate collapse (same name → newest copy wins)
        Map<String, Item> uniq = new LinkedHashMap<>();
        for (Item it : out) {
            Item prev = uniq.get(it.name);
            if (prev == null || it.ts > prev.ts) uniq.put(it.name, it);
        }
        List<Item> list = new ArrayList<>(uniq.values());
        java.util.Collections.sort(list, (a, b) -> Long.compare(b.ts, a.ts));
        if (list.size() > 600) list = list.subList(0, 600);
        return list;
    }

    private static String docName(Context c, Uri tree, String docId) {
        try {
            Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, docId);
            Cursor cs = c.getContentResolver().query(doc,
                    new String[]{android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                    null, null, null);
            if (cs == null) return null;
            try {
                return cs.moveToFirst() ? cs.getString(0) : null;
            } finally {
                cs.close();
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static List<String> childrenDirs(Context c, Uri tree, String parentDocId) {
        List<String> dirs = new ArrayList<>();
        try {
            Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentDocId);
            Cursor cs = c.getContentResolver().query(kids,
                    new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_MIME_TYPE},
                    null, null, null);
            if (cs == null) return dirs;
            try {
                while (cs.moveToNext()) {
                    String mime = cs.getString(1);
                    if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                        dirs.add(cs.getString(0));
                    }
                }
            } finally {
                cs.close();
            }
        } catch (Exception ignored) {}
        return dirs;
    }

    private static void collectMedia(Context c, Uri tree, String dirId, List<Item> out) {
        try {
            Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, dirId);
            Cursor cs = c.getContentResolver().query(kids,
                    new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                            DocumentsContract.Document.COLUMN_MIME_TYPE,
                            DocumentsContract.Document.COLUMN_SIZE,
                            DocumentsContract.Document.COLUMN_LAST_MODIFIED},
                    null, null, null);
            if (cs == null) return;
            try {
                while (cs.moveToNext()) {
                    String name = cs.getString(1);
                    if (name == null || name.startsWith(".")) continue;
                    String e = ext(name);
                    boolean img = IMG.contains(e);
                    boolean vid = VID.contains(e);
                    if (!img && !vid) continue; // unsupported files ignored
                    Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, cs.getString(0));
                    out.add(new Item(doc, name,
                            vid ? "video/mp4" : img ? "image/jpeg" : "application/octet-stream",
                            cs.getLong(3), cs.getLong(4), vid));
                }
            } finally {
                cs.close();
            }
        } catch (Exception ignored) {}
    }
}
