package zs.videosaver;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * v3.8: "ملفاتي" — every file Boooo ever saved, read straight from
 * MediaStore (and the chosen SAF folder), so the library stays alive even
 * after the app's history or data is cleared. Rows open on tap, share on
 * long-press, and delete with confirmation.
 */
public class LibraryActivity extends Activity {

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(Loc.wrap(base));
    }

    /** One saved file — from MediaStore, the public folders, or the SAF tree. */
    private static class MediaItem {
        final Uri uri;
        final String name;
        final long size;
        final long ts;
        final String mime;
        final boolean saf;
        MediaItem(Uri uri, String name, long size, long ts, String mime, boolean saf) {
            this.uri = uri; this.name = name; this.size = size;
            this.ts = ts; this.mime = mime; this.saf = saf;
        }
    }

    private final List<MediaItem> items = new ArrayList<>();
    private LinearLayout llList;
    private TextView tvCount;
    private TextView[] chips = new TextView[4];
    private String filter = "all";
    // v6.5 #6: arabic-aware search + category chips (LibraryIndex)
    private android.widget.EditText etSearch;
    private String searchQ = "";
    private String catFilter = "all";
    private TextView[] catChips;
    // v6.2: grid/list view switch + multi-select mode
    private boolean gridView = false;
    private final Set<String> sel = new HashSet<>();
    private LinearLayout selBar;
    private TextView selCount;
    private android.widget.GridLayout grid;
    private java.util.concurrent.ExecutorService thumbPool;
    private android.util.LruCache<String, android.graphics.Bitmap> thumbs;
    // v7.1.3: live refresh — a background download finishing pings the library
    private android.content.BroadcastReceiver libRx;
    // v7.1.4: MediaStore/SAF loading left the UI thread (big libraries no
    // longer jank the screen) — a generation counter drops stale loads
    private java.util.concurrent.ExecutorService loadPool;
    private int loadSeq = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // v7.1 crash net: «ملفاتي» must NEVER exit the app — any unexpected
        // error lands on a graceful repair screen (stack kept in last_crash)
        try {
            buildUI();
        } catch (Throwable e) {
            App.noteCrash(this, e);
            fallback(e);
        }
        // v7.1.3: every successful save (MediaStore, SAF or engine) fires
        // ACTION_LIB_CHANGED — the list updates the second the file lands,
        // even while the download ran in the background
        libRx = new android.content.BroadcastReceiver() {
            @Override public void onReceive(android.content.Context c, android.content.Intent i) {
                if (llList == null) return;
                try {
                    refresh();
                } catch (Throwable e) {
                    App.noteCrash(LibraryActivity.this, e);
                }
            }
        };
        android.content.IntentFilter lf = new android.content.IntentFilter(
                DownloadService.ACTION_LIB_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(libRx, lf, android.content.Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(libRx, lf);
        }
    }

    private void buildUI() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(14), dp(16), dp(96));

        // header: back + title (v5.1: the title glitches like a HUD logotype)
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = new TextView(this);
        back.setText(getString(R.string.b_lib_back));
        back.setTextColor(0xFF9FC2FF);
        back.setTextSize(14);
        back.setPadding(dp(4), dp(6), dp(14), dp(6));
        back.setOnClickListener(v -> Neon.back(this));
        TextView title = new GlitchText(this);
        title.setText(getString(R.string.b_lib_title));
        title.setTextColor(Color.WHITE);
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        title.setLayoutParams(tp);
        head.addView(title);
        // v6.2: list/grid toggle
        TextView viewToggle = new TextView(this);
        viewToggle.setText(getString(R.string.b_lib_grid));
        viewToggle.setTextColor(Neon.CYAN);
        viewToggle.setTextSize(13);
        viewToggle.setPadding(dp(10), dp(6), dp(10), dp(6));
        viewToggle.setOnClickListener(v -> {
            gridView = !gridView;
            viewToggle.setText(gridView
                    ? getString(R.string.b_lib_list) : getString(R.string.b_lib_grid));
            render();
        });
        Neon.press(viewToggle);
        head.addView(viewToggle);
        head.addView(back);
        root.addView(head);

        tvCount = new TextView(this);
        tvCount.setTextColor(0xFF8FA3BF);
        tvCount.setTextSize(12);
        tvCount.setPadding(0, dp(6), 0, dp(10));
        root.addView(tvCount);

        // filter chips — the same glass style as the history header
        LinearLayout chipsRow = new LinearLayout(this);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] labels = {getString(R.string.b_main_chip_all), getString(R.string.b_lib_chip_video),
                getString(R.string.b_lib_chip_images), getString(R.string.b_lib_chip_audio)};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            TextView c = new TextView(this);
            c.setText(labels[i]);
            c.setTextSize(12);
            c.setPadding(dp(12), dp(7), dp(12), dp(7));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) clp.leftMargin = dp(6);
            c.setLayoutParams(clp);
            c.setOnClickListener(v -> {
                filter = idx == 0 ? "all" : idx == 1 ? "video" : idx == 2 ? "image" : "audio";
                restyleChips();
                render();
            });
            chips[i] = c;
            chipsRow.addView(c);
        }
        root.addView(chipsRow);
        restyleChips();

        // v6.5 #6: instant arabic-aware search over the library
        etSearch = new android.widget.EditText(this);
        etSearch.setHint(getString(R.string.b_lib_search_ph));
        etSearch.setTextSize(13.5f);
        etSearch.setTextColor(Neon.TXT);
        etSearch.setHintTextColor(0xFF5A6B85);
        etSearch.setSingleLine(true);
        etSearch.setBackground(Neon.panel(this, Neon.PANEL, 0xFF2A3A5C, 12));
        etSearch.setPadding(dp(14), dp(9), dp(14), dp(9));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(8);
        etSearch.setLayoutParams(slp);
        etSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                String q = LibraryIndex.norm(s.toString());
                if (!q.equals(searchQ)) { searchQ = q; render(); }
            }
        });
        root.addView(etSearch);

        // v6.5 #6: rule-based category chips — the library files itself
        HorizontalScrollView catScroll = new HorizontalScrollView(this);
        catScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout catRow = new LinearLayout(this);
        catRow.setOrientation(LinearLayout.HORIZONTAL);
        catRow.setPadding(0, dp(8), 0, 0);
        String[] tags = {"all", "cooking", "sports", "music", "education",
                "comedy", "tech", "religion", "other", "star"};
        catChips = new TextView[tags.length];
        for (int i = 0; i < tags.length; i++) {
            final String tag = tags[i];
            TextView c = new TextView(this);
            c.setText(tag.equals("star") ? getString(R.string.b_lib_fav_chip)
                    : LibraryIndex.label(tag));
            c.setTextSize(12);
            c.setPadding(dp(12), dp(7), dp(12), dp(7));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) clp.leftMargin = dp(6);
            c.setLayoutParams(clp);
            c.setOnClickListener(v -> { catFilter = tag; restyleCatChips(); render(); });
            catChips[i] = c;
            catRow.addView(c);
        }
        catScroll.addView(catRow);
        root.addView(catScroll);
        restyleCatChips();

        // v6.7: sort chips — newest / oldest / name / size
        LinearLayout sortRow = new LinearLayout(this);
        sortRow.setOrientation(LinearLayout.HORIZONTAL);
        sortRow.setPadding(0, dp(10), 0, 0);
        String[] sortNames = {getString(R.string.b_lib_sort_new),
                getString(R.string.b_lib_sort_old), getString(R.string.b_lib_sort_name),
                getString(R.string.b_lib_sort_size)};
        java.util.List<TextView> sortChips = new java.util.ArrayList<>();
        int curSort = getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)
                .getInt("lib_sort", 0);
        for (int i = 0; i < sortNames.length; i++) {
            final int idx = i;
            TextView sc = new TextView(this);
            sc.setText(sortNames[i]);
            sc.setTextSize(12);
            sc.setPadding(dp(12), dp(7), dp(12), dp(7));
            LinearLayout.LayoutParams srtlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) srtlp.leftMargin = dp(6);
            sc.setLayoutParams(srtlp);
            sc.setOnClickListener(v -> {
                getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)
                        .edit().putInt("lib_sort", idx).apply();
                for (int j = 0; j < sortChips.size(); j++)
                    paintSortChip(sortChips.get(j), j == idx);
                refresh();
            });
            sortChips.add(sc);
            sortRow.addView(sc);
        }
        for (int j = 0; j < sortChips.size(); j++)
            paintSortChip(sortChips.get(j), j == curSort);
        root.addView(sortRow);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        // v7.1.1 crash fix — THE «ملفاتي» killer caught by the v7.1 net:
        // IllegalStateException "ScrollView can host only one direct child".
        // llList and the grid were both added to sv directly; they now live
        // inside a single host container (their mutual show/hide is unchanged).
        LinearLayout listHost = new LinearLayout(this);
        listHost.setOrientation(LinearLayout.VERTICAL);
        llList = new LinearLayout(this);
        llList.setOrientation(LinearLayout.VERTICAL);
        llList.setPadding(0, dp(10), 0, dp(10));
        listHost.addView(llList);
        // v6.2: the 3-column thumbnail grid — filled only in grid mode
        grid = new android.widget.GridLayout(this);
        grid.setColumnCount(3);
        grid.setUseDefaultMargins(false);
        grid.setVisibility(View.GONE);
        listHost.addView(grid);
        sv.addView(listHost);
        LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        svlp.topMargin = dp(4);
        sv.setLayoutParams(svlp);
        root.addView(sv);

        // v6.2: multi-select action bar (hidden until something is selected)
        selBar = new LinearLayout(this);
        selBar.setOrientation(LinearLayout.HORIZONTAL);
        selBar.setGravity(Gravity.CENTER_VERTICAL);
        selBar.setBackground(Neon.panel(this, Neon.PANEL, Neon.CYAN, 14));
        selBar.setPadding(dp(14), dp(10), dp(10), dp(10));
        selCount = new TextView(this);
        selCount.setTextColor(Neon.TXT);
        selCount.setTextSize(13);
        selBar.addView(selCount, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView shareSel = new TextView(this);
        shareSel.setText(getString(R.string.b_lib_sel_share));
        shareSel.setTextColor(Neon.CYAN);
        shareSel.setTextSize(13);
        shareSel.setPadding(dp(10), dp(6), dp(10), dp(6));
        shareSel.setOnClickListener(v -> shareSelected());
        Neon.press(shareSel);
        selBar.addView(shareSel);
        TextView delSel = new TextView(this);
        delSel.setText(getString(R.string.b_lib_sel_del));
        delSel.setTextColor(0xFFFF6B81);
        delSel.setTextSize(13);
        delSel.setPadding(dp(10), dp(6), dp(10), dp(6));
        delSel.setOnClickListener(v -> deleteSelected());
        Neon.press(delSel);
        selBar.addView(delSel);
        // v6.7: star the current selection
        TextView favSel = new TextView(this);
        favSel.setText(getString(R.string.b_lib_sel_fav));
        favSel.setTextColor(0xFFFFD166);
        favSel.setTextSize(13);
        favSel.setPadding(dp(10), dp(6), dp(10), dp(6));
        favSel.setOnClickListener(v -> {
            if (sel.isEmpty()) return;
            toggleFavs(new java.util.HashSet<>(sel), true);
            toast(getString(R.string.b_lib_fav_added, sel.size()));
            sel.clear(); syncSelBar(); render();
        });
        Neon.press(favSel);
        selBar.addView(favSel);
        TextView exitSel = new TextView(this);
        exitSel.setText(getString(R.string.b_lib_sel_exit));
        exitSel.setTextColor(Neon.DIM);
        exitSel.setTextSize(13);
        exitSel.setPadding(dp(10), dp(6), dp(6), dp(6));
        exitSel.setOnClickListener(v -> { sel.clear(); syncSelBar(); render(); });
        Neon.press(exitSel);
        selBar.addView(exitSel);
        root.addView(selBar);
        selBar.setVisibility(View.GONE);

        int cacheKb = Math.max(4 * 1024,
                (int) (Runtime.getRuntime().maxMemory() / 1024 / 8));
        thumbs = new android.util.LruCache<String, android.graphics.Bitmap>(cacheKb) {
            @Override protected int sizeOf(String k, android.graphics.Bitmap b) {
                return b.getByteCount() / 1024;
            }
        };
        thumbPool = java.util.concurrent.Executors.newFixedThreadPool(2);

        // v5.1: the dock lives on this screen too — pinned, active tab lit
        android.widget.FrameLayout page = new android.widget.FrameLayout(this);
        page.setBackgroundColor(Night.pageBg(this)); // v6.2 auto day/night
        root.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        page.addView(root, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        View dock = android.view.LayoutInflater.from(this).inflate(R.layout.dock_bar, page, false);
        android.widget.FrameLayout.LayoutParams dlp = new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.BOTTOM);
        int dm = dp(14);
        dlp.setMargins(dm, 0, dm, dp(10));
        dock.setLayoutParams(dlp);
        page.addView(dock);
        setContentView(page);
        Neon.applySecure(this);
        Night.apply(this); // v6.4: day/night transform now reaches the library
        Neon.dock(this, 0, () -> {
            Intent i = new Intent(this, MainActivity.class)
                    .putExtra("ny_go", "1")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        });
    }

    /** v7.1: graceful repair screen instead of a process kill. */
    private void fallback(Throwable e) {
        try {
            LinearLayout f = new LinearLayout(this);
            f.setOrientation(LinearLayout.VERTICAL);
            f.setGravity(android.view.Gravity.CENTER);
            f.setBackgroundColor(Night.pageBg(this));
            f.setPadding(dp(24), dp(24), dp(24), dp(24));
            TextView t = new TextView(this);
            t.setText(getString(R.string.b_lib_crash_title));
            t.setTextColor(Neon.TXT);
            t.setTextSize(16);
            t.setTypeface(Neon.cairo(this, true));
            t.setGravity(android.view.Gravity.CENTER);
            f.addView(t);
            TextView msg = new TextView(this);
            String s = String.valueOf(e);
            msg.setText(getString(R.string.b_lib_crash_msg,
                    s.length() > 160 ? s.substring(0, 160) : s));
            msg.setTextColor(Neon.DIM);
            msg.setTextSize(12);
            msg.setGravity(android.view.Gravity.CENTER);
            msg.setPadding(0, dp(10), 0, 0);
            f.addView(msg);
            TextView retry = new TextView(this);
            retry.setText(getString(R.string.b_lib_crash_retry));
            retry.setTextColor(Neon.CYAN);
            retry.setTextSize(14);
            retry.setPadding(dp(18), dp(10), dp(18), dp(10));
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(16));
            g.setColor(0x1400E5FF);
            g.setStroke(dp(1), Neon.CYAN);
            retry.setBackground(g);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(18);
            retry.setLayoutParams(rlp);
            retry.setOnClickListener(v -> recreate());
            Neon.press(retry);
            f.addView(retry);
            setContentView(f);
            Night.apply(this);
        } catch (Throwable ignored) {
            // last resort: at least leave a dead-simple screen, never a crash
            try {
                TextView t = new TextView(this);
                t.setText(getString(R.string.b_lib_crash_title));
                setContentView(t);
            } catch (Throwable more) {}
        }
    }

    private void restyleChips() {
        for (int i = 0; i < 4; i++) {
            boolean on = i == 0 ? filter.equals("all")
                    : i == 1 ? filter.equals("video")
                    : i == 2 ? filter.equals("image") : filter.equals("audio");
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(15));
            if (on) {
                g.setColor(0x1400E5FF);
                g.setStroke(dp(1), Neon.CYAN);
                chips[i].setTextColor(Neon.CYAN);
            } else {
                g.setColor(0x0F16213A);
                g.setStroke(dp(1), 0x2A223258);
                chips[i].setTextColor(Neon.DIM);
            }
            chips[i].setBackground(g);
        }
    }

    /** v7.1.2: system back routes home like every dock tab. */
    @Override
    public void onBackPressed() {
        Neon.back(this);
    }

    protected void onResume() {
        super.onResume();
        try {
            refresh();
        } catch (Throwable e) {
            // v7.1: never die here — surface the error inline instead
            App.noteCrash(this, e);
            showCrashInline(e);
        }
    }

    // ================= data gathering =================

    /** v7.1: inline repair message instead of dying — shared by onResume + async load. */
    private void showCrashInline(Throwable e) {
        try {
            if (llList == null) return;
            llList.removeAllViews();
            TextView err = new TextView(this);
            String s = String.valueOf(e);
            err.setText(getString(R.string.b_lib_crash_msg,
                    s.length() > 120 ? s.substring(0, 120) : s));
            err.setTextColor(Neon.DIM);
            err.setTextSize(12);
            err.setPadding(dp(16), dp(24), dp(16), 0);
            err.setGravity(android.view.Gravity.CENTER);
            llList.addView(err);
        } catch (Throwable ignored) {}
    }

    private void refresh() {
        // v7.1.4: cursor work (MediaStore ×3 + SAF tree) runs off-thread; the
        // UI thread only swaps the finished, sorted list into render(). A
        // generation counter discards stale loads when ACTION_LIB_CHANGED
        // bursts overlap, and every failure lands on the v7.1 crash net.
        final int seq = ++loadSeq;
        if (loadPool == null)
            loadPool = java.util.concurrent.Executors.newSingleThreadExecutor();
        loadPool.execute(() -> {
            List<MediaItem> out = new ArrayList<>();
            Throwable err = null;
            try {
                collectMediaStore(out);
                collectSaf(out);
                // v6.7: sort modes — 0 newest, 1 oldest, 2 name, 3 size
                int sm = getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)
                        .getInt("lib_sort", 0);
                if (sm == 1) Collections.sort(out, (a, b) -> Long.compare(a.ts, b.ts));
                else if (sm == 2) Collections.sort(out, (a, b) ->
                        a.name.compareToIgnoreCase(b.name));
                else if (sm == 3) Collections.sort(out, (a, b) -> Long.compare(b.size, a.size));
                else Collections.sort(out, (a, b) -> Long.compare(b.ts, a.ts));
            } catch (Throwable e) {
                err = e;
            }
            final Throwable ferr = err;
            final List<MediaItem> fres = out;
            runOnUiThread(() -> {
                try {
                    if (seq != loadSeq || isFinishing() || isDestroyed()
                            || llList == null) return; // stale or dead
                    if (ferr != null) {
                        App.noteCrash(this, ferr);
                        showCrashInline(ferr);
                        return;
                    }
                    items.clear();
                    items.addAll(fres);
                    render();
                } catch (Throwable e) {
                    App.noteCrash(this, e);
                    showCrashInline(e);
                }
            });
        });
    }

    /** API 29+: one query per collection, filtered by the app's folder. */
    private void collectMediaStore(List<MediaItem> out) {
        if (Build.VERSION.SDK_INT >= 29) {
            String sel = "relative_path LIKE ?";
            String[] args = {"%VideoSaver%"};
            Uri[] collections = {android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI};
            String[] proj = {android.provider.MediaStore.MediaColumns._ID,
                    android.provider.MediaStore.MediaColumns.DISPLAY_NAME,
                    android.provider.MediaStore.MediaColumns.SIZE,
                    android.provider.MediaStore.MediaColumns.DATE_MODIFIED,
                    android.provider.MediaStore.MediaColumns.MIME_TYPE};
            for (Uri col : collections) {
                android.database.Cursor c = null;
                try {
                    c = getContentResolver().query(col, proj, sel, args,
                            android.provider.MediaStore.MediaColumns.DATE_MODIFIED + " DESC");
                    while (c != null && c.moveToNext()) {
                        long id = c.getLong(0);
                        out.add(new MediaItem(
                                android.content.ContentUris.withAppendedId(col, id),
                                c.getString(1) == null ? getString(R.string.b_lib_no_name) : c.getString(1),
                                c.getLong(2), c.getLong(3) * 1000L, c.getString(4), false));
                    }
                } catch (Exception ignored) {
                } finally {
                    if (c != null) c.close();
                }
            }
        } else {
            // pre-29: the app's own public folders, scanned directly
            String[][] dirs = {{Environment.DIRECTORY_MOVIES, null},
                    {Environment.DIRECTORY_PICTURES, null},
                    {Environment.DIRECTORY_MUSIC, null}};
            for (String[] d : dirs) {
                File dir = new File(Environment.getExternalStoragePublicDirectory(d[0]), "VideoSaver");
                File[] fs = dir.listFiles();
                if (fs == null) continue;
                for (File f : fs) {
                    if (!f.isFile()) continue;
                    out.add(new MediaItem(Uri.fromFile(f), f.getName(), f.length(),
                            f.lastModified(), guessMime(f.getName()), false));
                }
            }
        }
    }

    /** v3.7 save-folder: its children appear too, wherever the folder lives. */
    private void collectSaf(List<MediaItem> out) {
        String tree = getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)
                .getString("saf_tree", "");
        if (tree.length() == 0) return;
        try {
            Uri treeUri = Uri.parse(tree);
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId);
            String[] proj = {DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_SIZE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                    DocumentsContract.Document.COLUMN_MIME_TYPE};
            android.database.Cursor c = null;
            try {
                c = getContentResolver().query(kids, proj, null, null, null);
                while (c != null && c.moveToNext()) {
                    String mime = c.getString(4);
                    if (mime == null || mime.equals(DocumentsContract.Document.MIME_TYPE_DIR)) continue;
                    long ts = c.getLong(3);
                    if (ts > 0 && ts < 1_000_000_000_000L) ts *= 1000L;
                    Uri doc = DocumentsContract.buildDocumentUriUsingTree(treeUri, c.getString(1));
                    out.add(new MediaItem(doc,
                            c.getString(0) == null ? getString(R.string.b_lib_no_name) : c.getString(0),
                            c.getLong(2), ts, mime, true));
                }
            } finally {
                if (c != null) c.close();
            }
        } catch (Exception ignored) {}
    }

    // ================= rendering =================

    private void render() {
        llList.removeAllViews();
        List<MediaItem> shown = new ArrayList<>();
        long total = 0;
        for (MediaItem it : items) {
            if (matches(it)) { shown.add(it); total += it.size; }
        }
        java.text.SimpleDateFormat df = new java.text.SimpleDateFormat(
                "dd/MM/yyyy HH:mm", java.util.Locale.getDefault());
        tvCount.setText(getString(R.string.b_lib_count_summary, shown.size(),
                total >= 1073741824L
                ? String.format(java.util.Locale.US, "%.1f GB", total / 1073741824.0)
                : String.format(java.util.Locale.US, "%.1f MB", total / 1048576.0)));
        if (shown.isEmpty()) {
            // v5.1: animated radar empty state instead of a bare line of text
            android.widget.LinearLayout emptyBox = new android.widget.LinearLayout(this);
            emptyBox.setOrientation(LinearLayout.VERTICAL);
            emptyBox.setGravity(Gravity.CENTER);
            emptyBox.setPadding(0, dp(60), 0, dp(60));
            RadarView rv = new RadarView(this);
            LinearLayout.LayoutParams rvp = new LinearLayout.LayoutParams(dp(120), dp(120));
            rvp.gravity = Gravity.CENTER_HORIZONTAL;
            rv.setLayoutParams(rvp);
            emptyBox.addView(rv);
            TextView empty = new TextView(this);
            boolean saf = getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)
                    .getString("saf_tree", "").length() > 0;
            empty.setText(saf
                    ? getString(R.string.b_lib_empty_saf)
                    : getString(R.string.b_lib_empty));
            empty.setTextColor(Neon.DIM);
            empty.setTextSize(13);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(20), dp(12), dp(20), 0);
            emptyBox.addView(empty);
            llList.addView(emptyBox);
            return;
        }
        for (MediaItem it : shown) llList.addView(row(it, df));
        Neon.stagger(llList);
        // v6.2: grid mode renders the same filtered set as thumbnail tiles
        llList.setVisibility(gridView ? View.GONE : View.VISIBLE);
        grid.setVisibility(gridView ? View.VISIBLE : View.GONE);
        grid.removeAllViews();
        if (gridView) {
            int limit = Math.min(shown.size(), 90);
            for (int i = 0; i < limit; i++) grid.addView(gridCell(shown.get(i)));
        }
            Night.apply(this); // v6.4: re-ink rows built after the boot pass
    }

    /** v6.2 grid tile: cropped thumbnail + one-line name + selection ring. */
    private View gridCell(final MediaItem it) {
        FrameLayout cell = new FrameLayout(this);
        int pad = dp(2);
        android.widget.GridLayout.LayoutParams lp = new android.widget.GridLayout.LayoutParams(
                android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED),
                android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f));
        lp.width = 0;
        lp.height = dp(128);
        lp.setMargins(pad, pad, pad, pad);
        cell.setLayoutParams(lp);
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable ph = new GradientDrawable();
        ph.setColor(0xFF0D1730);
        iv.setBackground(ph);
        cell.addView(iv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        loadThumb(iv, it);
        TextView name = new TextView(this);
        name.setText((favSet().contains(it.name) ? "★ " : "") + it.name);
        name.setTextColor(0xFFE6F1FF);
        name.setTextSize(10);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        name.setBackgroundColor(0x9904060E);
        name.setPadding(dp(4), dp(2), dp(4), dp(2));
        cell.addView(name, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM));
        cell.setOnClickListener(v -> {
            if (!sel.isEmpty()) { toggleSel(it.name); restyleCell(cell, it.name); }
            else open(it);
        });
        cell.setOnLongClickListener(v -> { toggleSel(it.name); restyleCell(cell, it.name); return true; });
        Neon.press(cell);
        cell.setTag(it.name);
        restyleCell(cell, it.name);
        return cell;
    }

    private void restyleCell(FrameLayout cell, String name) {
        boolean on = sel.contains(name);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x00000000);
        g.setCornerRadius(dp(4));
        g.setStroke(dp(2), on ? Neon.CYAN : 0x00000000);
        cell.setForeground(g);
    }

    private void loadThumb(final ImageView iv, final MediaItem it) {
        thumbPool.execute(() -> {
            android.graphics.Bitmap b = thumbs.get(it.uri.toString());
            if (b == null) {
                try {
                    if (Build.VERSION.SDK_INT >= 29 && !it.saf) {
                        b = getContentResolver().loadThumbnail(it.uri,
                                new android.util.Size(256, 256), null);
                    } else if (it.saf) {
                        b = decodeSaf(it.uri);
                    } else {
                        android.graphics.BitmapFactory.Options o2 =
                                new android.graphics.BitmapFactory.Options();
                        o2.inSampleSize = 4;
                        b = android.graphics.BitmapFactory.decodeStream(
                                getContentResolver().openInputStream(it.uri), null, o2);
                    }
                } catch (Exception e) {
                    b = null;
                }
                if (b != null) thumbs.put(it.uri.toString(), b);
            }
            final android.graphics.Bitmap fb = b;
            runOnUiThread(() -> { if (fb != null) iv.setImageBitmap(fb); });
        });
    }

    /** SAF documents can't use loadThumbnail — sample-decode instead. */
    private android.graphics.Bitmap decodeSaf(Uri uri) {
        try {
            android.graphics.BitmapFactory.Options o2 =
                    new android.graphics.BitmapFactory.Options();
            o2.inSampleSize = 4;
            return android.graphics.BitmapFactory.decodeStream(
                    getContentResolver().openInputStream(uri), null, o2);
        } catch (Exception e) {
            return null;
        }
    }

    // ================= v6.2 multi-select =================

    private void toggleSel(String name) {
        if (sel.contains(name)) sel.remove(name);
        else sel.add(name);
        syncSelBar();
    }

    private void syncSelBar() {
        selBar.setVisibility(sel.isEmpty() ? View.GONE : View.VISIBLE);
        if (!sel.isEmpty()) selCount.setText(getString(R.string.b_lib_sel_bar, sel.size()));
        // list rows restyle through render; grid tiles restyle themselves
    }

    private void shareSelected() {
        List<MediaItem> picked = new ArrayList<>();
        for (MediaItem it : items) if (sel.contains(it.name)) picked.add(it);
        if (picked.isEmpty()) return;
        try {
            if (picked.size() == 1) {
                share(picked.get(0));
            } else {
                ArrayList<Uri> uris = new ArrayList<>();
                String mime = picked.get(0).mime == null ? "*/*" : picked.get(0).mime;
                for (MediaItem it : picked) uris.add(it.uri);
                Intent s = new Intent(Intent.ACTION_SEND_MULTIPLE);
                s.setType(mime);
                s.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                s.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(s, getString(R.string.b_main_share_file)));
            }
            sel.clear();
            syncSelBar();
            render();
        } catch (Exception e) {
            toast(getString(R.string.b_main_share_open_failed));
        }
    }

    private void deleteSelected() {
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.b_lib_delete_title))
                .setMessage(getString(R.string.b_lib_sel_del) + " (" + sel.size() + ")؟")
                .setPositiveButton(getString(R.string.b_lib_delete_ok), (d, w) -> {
                    int ok = 0;
                    for (MediaItem it : new ArrayList<>(items)) {
                        if (!sel.contains(it.name)) continue;
                        try {
                            if (it.saf) DocumentsContract.deleteDocument(getContentResolver(), it.uri);
                            else getContentResolver().delete(it.uri, null, null);
                            ok++;
                        } catch (Exception ignored) {}
                    }
                    sel.clear();
                    syncSelBar();
                    toast(getString(R.string.b_lib_deleted) + " (" + ok + ")");
                    refresh();
                })
                .setNegativeButton(getString(R.string.b_main_cancel), null)
                .show();
    }

    private boolean matches(MediaItem it) {
        String m = it.mime == null ? "" : it.mime;
        if (filter.equals("video") && !m.startsWith("video")) return false;
        if (filter.equals("image") && !m.startsWith("image")) return false;
        if (filter.equals("audio") && !m.startsWith("audio")) return false;
        // v6.5 #6: search tokens + category tag
        if (searchQ.length() > 0 && !LibraryIndex.match(it.name, searchQ)) return false;
        if (!catFilter.equals("all") && !catFilter.equals("star")
                && !LibraryIndex.tag(it.name, m).equals(catFilter)) return false;
        if (catFilter.equals("star")) return favSet().contains(it.name);
        return true;
    }

    /** v6.7: favorites set (StringSet is read-only — callers copy first). */
    private java.util.Set<String> favSet() {
        return getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)
                .getStringSet("fav_names", new java.util.HashSet<>());
    }

    /** v6.7: add/remove a batch of names from favorites, then repaint. */
    private void toggleFavs(java.util.Set<String> names, boolean on) {
        android.content.SharedPreferences spf =
                getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE);
        java.util.Set<String> cur = new java.util.HashSet<>(favSet());
        if (on) cur.addAll(names); else cur.removeAll(names);
        spf.edit().putStringSet("fav_names", cur).apply();
    }

    /** v6.7: styling for the sort chips row. */
    private void paintSortChip(TextView c, boolean on) {
        c.setTextColor(on ? Neon.CYAN : 0xFF8FA3BF);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(14));
        g.setColor(on ? 0x2B00E5FF : 0x1A223258);
        g.setStroke(dp(1), on ? 0x5500E5FF : 0x33223258);
        c.setBackground(g);
    }

    /** Selected styling for the category chips row. */
    private void restyleCatChips() {
        if (catChips == null) return;
        String[] tags = {"all", "cooking", "sports", "music", "education",
                "comedy", "tech", "religion", "other", "star"};
        for (int i = 0; i < catChips.length; i++) {
            boolean on = tags[i].equals(catFilter);
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(15));
            if (on) {
                g.setColor(0x1400E5FF);
                g.setStroke(dp(1), Neon.CYAN);
                catChips[i].setTextColor(Neon.CYAN);
            } else {
                g.setColor(0x0F16213A);
                g.setStroke(dp(1), 0xFF223258);
                catChips[i].setTextColor(0xFF8FA3BF);
            }
            catChips[i].setBackground(g);
        }
    }

    private View row(MediaItem it, java.text.SimpleDateFormat df) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setBackgroundResource(R.drawable.bg_glass);
        r.setPadding(dp(10), dp(9), dp(6), dp(9));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(6);
        r.setLayoutParams(rlp);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        info.setLayoutParams(ilp);

        TextView name = new TextView(this);
        name.setText(emoji(it.mime) + " " + it.name);
        name.setTextColor(0xFFDCE7F5);
        name.setTextSize(13);
        name.setMaxLines(1);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        info.addView(name);

        TextView meta = new TextView(this);
        meta.setText(fmtMB(it.size) + " • " + df.format(new java.util.Date(it.ts))
                + (it.saf ? getString(R.string.b_lib_saf_note) : ""));
        meta.setTextColor(0xFF8FA3BF);
        meta.setTextSize(11);
        meta.setPadding(0, dp(2), 0, 0);
        info.addView(meta);
        r.addView(info);

        TextView del = new TextView(this);
        del.setText("✕");
        del.setTextSize(13);
        del.setTextColor(0xFFF87171);
        del.setPadding(dp(10), dp(6), dp(10), dp(6));
        del.setOnClickListener(v -> confirmDelete(it));
        r.addView(del);

        r.setOnClickListener(v -> open(it));
        r.setOnLongClickListener(v -> { share(it); return true; });
        Neon.press(r);
        return r;
    }

    // ================= actions =================

    private void open(MediaItem it) {
        String mime = it.mime == null ? guessMime(it.name) : it.mime;
        // v6.2: video & audio open in the built-in player first
        if (mime.startsWith("video") || mime.startsWith("audio")) {
            try {
                Neon.go(this, new Intent(this, PlayerActivity.class)
                        .putExtra("uri", it.uri.toString())
                        .putExtra("mime", mime)
                        .putExtra("title", it.name));
                return;
            } catch (Exception ignored) {}
        }
        try {
            Intent o = new Intent(Intent.ACTION_VIEW);
            o.setDataAndType(it.uri, mime);
            o.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(o);
        } catch (Exception e) {
            toast(getString(R.string.b_lib_no_app));
        }
    }

    private void share(MediaItem it) {
        try {
            Intent s = new Intent(Intent.ACTION_SEND);
            s.setType(it.mime == null ? guessMime(it.name) : it.mime);
            s.putExtra(Intent.EXTRA_STREAM, it.uri);
            s.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(s, getString(R.string.b_main_share_file)));
        } catch (Exception e) {
            toast(getString(R.string.b_main_share_open_failed));
        }
    }

    private void confirmDelete(MediaItem it) {
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.b_lib_delete_title))
                .setMessage(getString(R.string.b_lib_delete_msg, it.name))
                .setPositiveButton(getString(R.string.b_lib_delete_ok), (d, w) -> doDelete(it))
                .setNegativeButton(getString(R.string.b_main_cancel), null)
                .show();
    }

    private void doDelete(MediaItem it) {
        try {
            if (it.saf) {
                DocumentsContract.deleteDocument(getContentResolver(), it.uri);
            } else {
                getContentResolver().delete(it.uri, null, null);
            }
            toast(getString(R.string.b_lib_deleted));
            refresh();
        } catch (Exception e) {
            toast(getString(R.string.b_lib_delete_failed));
        }
    }

    // ================= helpers =================

    @Override
    protected void onDestroy() {
        if (libRx != null) {
            try { unregisterReceiver(libRx); } catch (Exception ignored) {}
            libRx = null;
        }
        if (thumbPool != null) thumbPool.shutdownNow();
        if (loadPool != null) loadPool.shutdownNow();
        super.onDestroy();
    }

    private String emoji(String mime) {
        String m = mime == null ? "" : mime;
        if (m.startsWith("video")) return "🎬";
        if (m.startsWith("image")) return "🖼";
        if (m.startsWith("audio")) return "🎵";
        return "📄";
    }

    private String guessMime(String s) {
        s = s.toLowerCase();
        if (s.endsWith(".jpg") || s.endsWith(".jpeg")) return "image/jpeg";
        if (s.endsWith(".png")) return "image/png";
        if (s.endsWith(".webp")) return "image/webp";
        if (s.endsWith(".gif")) return "image/gif";
        if (s.endsWith(".m4a")) return "audio/mp4";
        if (s.endsWith(".mp3")) return "audio/mpeg";
        if (s.endsWith(".mpd") || s.endsWith(".txt")) return "text/plain";
        return "video/mp4";
    }

    private String fmtMB(long b) {
        if (b <= 0) return "—";
        if (b >= 1073741824L)
            return String.format(java.util.Locale.US, "%.1f GB", b / 1073741824.0);
        return String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
