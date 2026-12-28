package zs.videosaver;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import java.io.OutputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * v6.0 Aurora Status Studio — the WhatsApp / WhatsApp Business status saver.
 * Photos & Videos tabs, thumbnails, full-screen preview, save one / selected /
 * all, share, open, duplicate detection with saved badges, name search.
 * Media flows only from the user-granted SAF tree; original bytes are copied
 * untouched into the destination (SAF folder or MediaStore).
 */
public class StatusStudioActivity extends Activity {

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(Loc.wrap(base));
    }

    private static final int REQ_WA = 41;
    private static final int REQ_W4B = 42;
    private static final int REQ_DEST = 43;
    private static final String INITIAL_WA =
            "content://com.android.externalstorage.documents/document/primary%3AAndroid%2Fmedia%2Fcom.whatsapp";
    private static final String INITIAL_W4B =
            "content://com.android.externalstorage.documents/document/primary%3AAndroid%2Fmedia%2Fcom.whatsapp.w4b";

    private final List<StatusStore.Item> items = new java.util.ArrayList<>();
    private final List<StatusStore.Item> shown = new java.util.ArrayList<>();
    private final Set<String> sel = new HashSet<>();
    private GridLayout grid;
    private TextView tvCount, tvWho, selBar;
    private EditText etSearch;
    private View saveBar;
    private TextView[] tabs = new TextView[3];
    private TextView[] fChips = new TextView[3];
    private LinearLayout fRow;
    private String tab = "photo";
    private String who = ""; // "wa" | "w4b"
    /** v6.2 seen filter: all | new | seen */
    private String stFilter = "all";
    private ExecutorService scanPool;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private LruCache<String, Bitmap> thumbs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(10), dp(14), dp(96));

        // header: back + glitch title + active-source chip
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
        title.setText(getString(R.string.c_st_title));
        title.setTextColor(Neon.TXT);
        title.setTextSize(20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        title.setLayoutParams(tp);
        head.addView(title);
        head.addView(back);
        root.addView(head);

        tvWho = new TextView(this);
        tvWho.setTextSize(11);
        tvWho.setTextColor(Neon.CYAN);
        tvWho.setTypeface(Typeface.MONOSPACE);
        tvWho.setLetterSpacing(0.12f);
        tvWho.setPadding(0, dp(6), 0, 0);
        root.addView(tvWho);

        // tabs: photos / videos / saved
        LinearLayout tabsRow = new LinearLayout(this);
        tabsRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] names = {getString(R.string.c_st_tab_photos),
                getString(R.string.c_st_tab_videos), getString(R.string.c_st_tab_saved)};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView t = new TextView(this);
            t.setText(names[i]);
            t.setTextSize(13);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(18), dp(8), dp(18), dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(3), dp(8), dp(3), 0);
            t.setLayoutParams(lp);
            t.setOnClickListener(v -> {
                tab = idx == 0 ? "photo" : idx == 1 ? "video" : "saved";
                clearSel();
                render();
            });
            Neon.press(t);
            tabs[i] = t;
            tabsRow.addView(t);
        }
        root.addView(tabsRow);

        // v6.2 seen filter chips — الكل / جديد / المشوهدة (media tabs only)
        fRow = new LinearLayout(this);
        fRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] filters = {getString(R.string.c_st_f_all), getString(R.string.c_st_f_new),
                getString(R.string.c_st_f_seen)};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView c = new TextView(this);
            c.setText(filters[i]);
            c.setTextSize(11.5f);
            c.setPadding(dp(14), dp(6), dp(14), dp(6));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) clp.leftMargin = dp(6);
            clp.topMargin = dp(6);
            c.setLayoutParams(clp);
            c.setOnClickListener(v -> {
                stFilter = idx == 0 ? "all" : idx == 1 ? "new" : "seen";
                restyleFilterChips();
                render();
            });
            Neon.press(c);
            fChips[i] = c;
            fRow.addView(c);
        }
        restyleFilterChips();
        root.addView(fRow);

        // search pill (filter by name)
        etSearch = new EditText(this);
        etSearch.setHint(getString(R.string.c_st_search));
        etSearch.setTextColor(Neon.TXT);
        etSearch.setHintTextColor(0xFF5A6B85);
        etSearch.setTextSize(13);
        etSearch.setSingleLine(true);
        etSearch.setBackground(Neon.panel(this, 0x1416213A, 0x2A223258, 14));
        etSearch.setPadding(dp(14), dp(9), dp(14), dp(9));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(8);
        etSearch.setLayoutParams(slp);
        etSearch.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
            public void onTextChanged(CharSequence c, int a, int b, int d) {}
            public void afterTextChanged(android.text.Editable e) { render(); }
        });
        root.addView(etSearch);

        // count / status line + refresh
        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.HORIZONTAL);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        tvCount = new TextView(this);
        tvCount.setTextColor(Neon.DIM);
        tvCount.setTextSize(12);
        tvCount.setPadding(0, dp(8), 0, dp(8));
        meta.addView(tvCount, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView refresh = new TextView(this);
        refresh.setText("↻ " + getString(R.string.c_st_rescan));
        refresh.setTextColor(Neon.CYAN);
        refresh.setTextSize(12);
        refresh.setOnClickListener(v -> scan());
        Neon.press(refresh);
        meta.addView(refresh);
        root.addView(meta);

        grid = new GridLayout(this);
        grid.setColumnCount(3);
        grid.setUseDefaultMargins(false);
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.addView(grid);
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // bulk save bar (hidden until selection mode)
        saveBar = buildSaveBar();
        root.addView(saveBar);
        saveBar.setVisibility(View.GONE);

        // pinned dock — this screen is the 6th tab
        FrameLayout page = new FrameLayout(this);
        page.setBackgroundColor(Night.pageBg(this)); // v6.2 auto day/night
        root.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        page.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        View dock = android.view.LayoutInflater.from(this).inflate(R.layout.dock_bar, page, false);
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM);
        int dm = dp(14);
        dlp.setMargins(dm, 0, dm, dp(10));
        dock.setLayoutParams(dlp);
        page.addView(dock);
        setContentView(page);
        Neon.applySecure(this);
        Night.apply(this); // v6.4: day/night transform now reaches the studio
        Neon.dock(this, 1, () -> {
            Intent i = new Intent(this, MainActivity.class)
                    .putExtra("ny_go", "1")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        });

        int cacheKb = Math.max(4 * 1024,
                (int) (Runtime.getRuntime().maxMemory() / 1024 / 8));
        thumbs = new LruCache<String, Bitmap>(cacheKb) {
            @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount() / 1024; }
        };
        scanPool = Executors.newFixedThreadPool(2);
        applyTabsStyle();
        tvCount.setText(getString(R.string.c_st_scan));
        scan();
    }

    private View buildSaveBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(Neon.panel(this, Neon.PANEL, Neon.CYAN, 14));
        bar.setPadding(dp(14), dp(10), dp(10), dp(10));
        selBar = new TextView(this);
        selBar.setTextColor(Neon.TXT);
        selBar.setTextSize(13);
        bar.addView(selBar, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView save = new TextView(this);
        save.setText(getString(R.string.c_st_save_sel));
        save.setTextColor(Neon.BG0);
        save.setTextSize(13);
        save.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Neon.CYAN);
        g.setCornerRadius(dp(12));
        save.setBackground(g);
        save.setPadding(dp(16), dp(8), dp(16), dp(8));
        save.setOnClickListener(v -> saveSelected());
        Neon.press(save);
        bar.addView(save);
        return bar;
    }

    // ============================ scanning ============================

    private String activeTreeKey() {
        if (who.length() > 0) return who.equals("w4b") ? "st_tree_w4b" : "st_tree_wa";
        // prefer whichever source was granted first
        if (StatusStore.treeUri(this, "st_tree_wa").length() > 0) {
            who = "wa";
            return "st_tree_wa";
        }
        if (StatusStore.treeUri(this, "st_tree_w4b").length() > 0) {
            who = "w4b";
            return "st_tree_w4b";
        }
        return "st_tree_wa";
    }


    /** v7.1.2: system back routes home (the dock finished the caller — a bare
     *  finish() here used to exit the app entirely). */
    @Override
    public void onBackPressed() {
        Neon.back(this);
    }

    private void scan() {
        if (!hasAnyTree()) {
            updateWhoChip();
            tvCount.setText(getString(R.string.c_st_perm));
            showEmpty(getString(R.string.c_st_perm));
            return;
        }
        updateWhoChip();
        tvCount.setText(getString(R.string.c_st_scan));
        final String key = activeTreeKey();
        scanPool.execute(() -> {
            List<StatusStore.Item> list = StatusStore.scan(this, key);
            ui.post(() -> {
                items.clear();
                items.addAll(list);
                StatusStore.storeUnseen(this, StatusStore.unseenCount(this, items));
                render();
                maybeAutosave();
            });
        });
    }

    /** v6.2: opt-in auto-save — every status the scanner just found lands in
     * the chosen folder silently (bytes untouched), then a single summary. */
    private void maybeAutosave() {
        if (getSharedPreferences(OverlayService.PREFS, MODE_PRIVATE)
                .getInt("st_autosave", 0) != 1) return;
        if (!hasAnyTree()) return;
        final List<StatusStore.Item> todo = new java.util.ArrayList<>();
        for (StatusStore.Item it : items) if (!StatusStore.isSaved(this, it.name)) todo.add(it);
        if (todo.isEmpty()) return;
        scanPool.execute(() -> {
            int ok = 0;
            for (StatusStore.Item it : todo) {
                try {
                    saveOne(it, "BooooStatus_");
                    StatusStore.markSaved(this, it.name);
                    ok++;
                } catch (Exception ignored) {}
            }
            final int n = ok;
            if (n > 0) ui.post(() -> {
                Toast.makeText(this, getString(R.string.c_st_autosaved, String.valueOf(n)),
                        Toast.LENGTH_SHORT).show();
                StatusStore.storeUnseen(this, StatusStore.unseenCount(this, items));
                render();
            });
        });
    }

    private boolean hasAnyTree() {
        return StatusStore.treeUri(this, "st_tree_wa").length() > 0
                || StatusStore.treeUri(this, "st_tree_w4b").length() > 0;
    }

    private void updateWhoChip() {
        String label = who.equals("w4b") ? getString(R.string.c_st_who_w4b)
                : getString(R.string.c_st_who_wa);
        tvWho.setText("SRC://" + label + (hasAnyTree() ? "" : " — " + getString(R.string.c_st_perm)));
    }

    // ============================ rendering ============================

    private void applyTabsStyle() {
        for (int i = 0; i < 3; i++) {
            boolean on = (i == 0 && tab.equals("photo"))
                    || (i == 1 && tab.equals("video"))
                    || (i == 2 && tab.equals("saved"));
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(14));
            if (on) {
                g.setColor(0x1400E5FF);
                g.setStroke(dp(1), Neon.CYAN);
                tabs[i].setTextColor(Neon.CYAN);
            } else {
                g.setColor(0x0F16213A);
                g.setStroke(dp(1), 0x2A223258);
                tabs[i].setTextColor(Neon.DIM);
            }
            tabs[i].setBackground(g);
        }
        fRow.setVisibility(tab.equals("saved") ? View.GONE : View.VISIBLE);
    }

    private void restyleFilterChips() {
        for (int i = 0; i < 3; i++) {
            boolean on = i == 0 ? stFilter.equals("all")
                    : i == 1 ? stFilter.equals("new") : stFilter.equals("seen");
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(13));
            if (on) {
                g.setColor(0x14B4FF39);
                g.setStroke(dp(1), Neon.LIME);
                fChips[i].setTextColor(Neon.LIME);
            } else {
                g.setColor(0x0F16213A);
                g.setStroke(dp(1), 0x2A223258);
                fChips[i].setTextColor(Neon.DIM);
            }
            fChips[i].setBackground(g);
        }
    }

    /** Saved archive: MediaStore items saved by this studio. */
    private List<Uri> savedArchive() {
        List<Uri> out = new java.util.ArrayList<>();
        // v6.0.2: MediaStore.Downloads exists only on API 29+ — on older
        // devices the archive tab is simply empty instead of crashing
        if (Build.VERSION.SDK_INT < 29) return out;
        try {
            android.database.Cursor cs = getContentResolver().query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    new String[]{MediaStore.MediaColumns._ID},
                    MediaStore.MediaColumns.DISPLAY_NAME + " LIKE 'BooooStatus_%'",
                    null, MediaStore.MediaColumns.DATE_ADDED + " DESC");
            if (cs != null) {
                while (cs.moveToNext()) {
                    out.add(android.content.ContentUris.withAppendedId(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI, cs.getLong(0)));
                }
                cs.close();
            }
        } catch (Exception ignored) {}
        return out;
    }

    private void render() {
        applyTabsStyle();
        clearSel();
        grid.removeAllViews();
        shown.clear();

        if (tab.equals("saved")) {
            List<Uri> arc = savedArchive();
            tvCount.setText(getString(R.string.c_st_saved_count, String.valueOf(arc.size())));
            if (arc.isEmpty()) {
                showEmpty(getString(R.string.c_st_no_saved));
                return;
            }
            for (Uri u : arc) {
                if (grid.getChildCount() >= 60) { addMore(); break; }
                grid.addView(cellForSaved(u));
            }
            return;
        }

        String q = etSearch.getText().toString().toLowerCase().trim();
        int media = 0;
        for (StatusStore.Item it : items) {
            if (it.video != tab.equals("video")) continue;
            if (q.length() > 0 && !it.name.toLowerCase().contains(q)) continue;
            // v6.2 seen filter — saved counts as seen ("new" = untouched)
            if (stFilter.equals("new") && StatusStore.isSeen(this, it.name)) continue;
            if (stFilter.equals("seen") && !StatusStore.isSeen(this, it.name)) continue;
            shown.add(it);
            media++;
        }
        tvCount.setText(getString(R.string.c_st_count, String.valueOf(media)));
        if (shown.isEmpty()) {
            showEmpty(hasAnyTree() ? getString(R.string.c_st_no_media) : getString(R.string.c_st_perm));
            return;
        }
        int limit = Math.min(shown.size(), 60);
        for (int i = 0; i < limit; i++) grid.addView(cellFor(i));
        if (shown.size() > 60) addMore();
            Night.apply(this); // v6.4: re-ink rows built after the boot pass
    }

    /** "Load more" tile — big grids render in 60-item pages. */
    private void addMore() {
        TextView more = new TextView(this);
        more.setText("+" + (shown.size() - grid.getChildCount()) + " … " + getString(R.string.c_st_more));
        more.setTextColor(Neon.DIM);
        more.setTextSize(12);
        more.setGravity(Gravity.CENTER);
        // v6.0.2 fix: span all 3 columns with weight — the old spec spanned
        // 3 ROWS of one column instead
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED),
                GridLayout.spec(GridLayout.UNDEFINED, 3, 1f));
        lp.width = 0;
        more.setLayoutParams(lp);
        more.setOnClickListener(v -> {
            grid.removeView(more);
            int from = grid.getChildCount();
            int to = Math.min(shown.size(), from + 60);
            for (int i = from; i < to; i++) grid.addView(cellFor(i));
            if (shown.size() > to) addMore();
        });
        grid.addView(more);
    }

    private void showEmpty(String msg) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(0, dp(40), 0, dp(20));
        // v6.0.2 fix: span all 3 columns with weight (was 3 rows × 1 col)
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED),
                GridLayout.spec(GridLayout.UNDEFINED, 3, 1f));
        lp.width = 0;
        box.setLayoutParams(lp);
        RadarView rv = new RadarView(this);
        rv.setLayoutParams(new LinearLayout.LayoutParams(dp(110), dp(110)));
        box.addView(rv);
        TextView t = new TextView(this);
        t.setText(msg);
        t.setTextColor(Neon.DIM);
        t.setTextSize(13);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(16), dp(12), dp(16), 0);
        box.addView(t);
        // the grant buttons live in settings — deep link there
        TextView go = new TextView(this);
        go.setText(getString(R.string.c_st_grant_here));
        go.setTextColor(Neon.CYAN);
        go.setTextSize(13);
        go.setPadding(0, dp(14), 0, 0);
        go.setOnClickListener(v -> {
            Neon.go(this, new Intent(this, SettingsActivity.class));
        });
        box.addView(go);
        grid.addView(box);
    }

    // ============================ cells & thumbnails ============================

    private FrameLayout cellFor(final int idx) {
        final StatusStore.Item it = shown.get(idx);
        FrameLayout cell = new FrameLayout(this);
        int pad = dp(2);
        // v6.0.2 fix: width=0 collapses the tile unless the column spec
        // carries weight — weight 1f gives three equal-width columns
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED),
                GridLayout.spec(GridLayout.UNDEFINED, 1f));
        lp.width = 0;
        lp.height = dp(110);
        lp.setMargins(pad, pad, pad, pad);
        cell.setLayoutParams(lp);
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable ph = new GradientDrawable();
        ph.setColor(0xFF0D1730);
        iv.setBackground(ph);
        cell.addView(iv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        loadThumb(iv, it.uri, it.video);
        if (it.video) {
            TextView play = new TextView(this);
            play.setText("▶");
            play.setTextSize(22);
            play.setTextColor(0xFFFFFFFF);
            play.setShadowLayer(4, 0, 0, 0x99000000);
            FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER);
            play.setLayoutParams(plp);
            cell.addView(play);
        }
        if (StatusStore.isSaved(this, it.name)) {
            TextView badge = new TextView(this);
            badge.setText("✓");
            badge.setTextColor(Neon.BG0);
            badge.setTextSize(12);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setGravity(Gravity.CENTER);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Neon.LIME);
            bg.setCornerRadius(dp(9));
            badge.setBackground(bg);
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(22), dp(22),
                    Gravity.TOP | Gravity.START);
            blp.setMargins(dp(6), dp(6), 0, 0);
            badge.setLayoutParams(blp);
            cell.addView(badge);
        }
        cell.setOnClickListener(v -> {
            if (selMode()) toggleSel(it.name);
            else preview(it);
        });
        cell.setOnLongClickListener(v -> {
            toggleSel(it.name);
            return true;
        });
        Neon.press(cell);
        cell.setTag(it.name);
        restyleSel(cell, it.name);
        return cell;
    }

    private FrameLayout cellForSaved(Uri u) {
        FrameLayout cell = new FrameLayout(this);
        // v6.0.2 fix: same weight fix as cellFor — width=0 needs column weight
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED),
                GridLayout.spec(GridLayout.UNDEFINED, 1f));
        lp.width = 0;
        lp.height = dp(110);
        lp.setMargins(dp(2), dp(2), dp(2), dp(2));
        cell.setLayoutParams(lp);
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable ph = new GradientDrawable();
        ph.setColor(0xFF0D1730);
        iv.setBackground(ph);
        cell.addView(iv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        loadThumb(iv, u, true);
        cell.setOnClickListener(v -> shareSaved(u));
        Neon.press(cell);
        return cell;
    }

    private void loadThumb(final ImageView iv, final Uri uri, final boolean video) {
        scanPool.execute(() -> {
            Bitmap b = thumbs.get(uri.toString());
            if (b == null) {
                try {
                    if (Build.VERSION.SDK_INT >= 29) {
                        b = getContentResolver().loadThumbnail(uri,
                                new android.util.Size(256, 256), null);
                    } else {
                        b = decodeSample(uri, 256);
                    }
                } catch (Exception e) {
                    b = null;
                }
                if (b != null) thumbs.put(uri.toString(), b);
            }
            final Bitmap fb = b;
            ui.post(() -> { if (fb != null) iv.setImageBitmap(fb); });
        });
    }

    private Bitmap decodeSample(Uri uri, int size) {
        try {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            getContentResolver().openInputStream(uri).close();
            android.graphics.BitmapFactory.Options o2 = new android.graphics.BitmapFactory.Options();
            o2.inSampleSize = 4;
            return android.graphics.BitmapFactory.decodeStream(
                    getContentResolver().openInputStream(uri), null, o2);
        } catch (Exception e) {
            return null;
        }
    }

    // ============================ selection ============================

    private boolean selMode() { return !sel.isEmpty(); }

    private void toggleSel(String name) {
        if (sel.contains(name)) sel.remove(name);
        else sel.add(name);
        saveBar.setVisibility(sel.isEmpty() ? View.GONE : View.VISIBLE);
        selBar.setText(getString(R.string.c_st_sel_count, String.valueOf(sel.size())));
        for (int i = 0; i < grid.getChildCount(); i++) {
            View c = grid.getChildAt(i);
            if (c.getTag() instanceof String) restyleSel((FrameLayout) c, (String) c.getTag());
        }
    }

    private void clearSel() {
        sel.clear();
        if (saveBar != null) saveBar.setVisibility(View.GONE);
    }

    private void restyleSel(FrameLayout cell, String name) {
        boolean on = sel.contains(name);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x00000000);
        g.setCornerRadius(dp(4));
        g.setStroke(dp(2), on ? Neon.CYAN : 0x00000000);
        cell.setForeground(g);
    }

    private void saveSelected() {
        List<StatusStore.Item> picked = new java.util.ArrayList<>();
        for (StatusStore.Item it : shown) if (sel.contains(it.name)) picked.add(it);
        saveMany(picked);
        clearSel();
    }

    // ============================ preview / save / share ============================

    private void preview(final StatusStore.Item it) {
        // v6.2: opening a status marks it seen — feeds the new/seen filter + badge
        StatusStore.markSeen(this, it.name);
        StatusStore.storeUnseen(this, Math.max(0, StatusStore.storedUnseen(this) - 1));
        FrameLayout box = new FrameLayout(this);
        box.setBackgroundColor(0xF604060E);
        View media;
        if (it.video) {
            VideoView vv = new VideoView(this);
            vv.setVideoURI(it.uri);
            vv.setOnPreparedListener(mp -> {
                mp.setLooping(true);
                mp.setVolume(0f, 0f); // silent preview — statuses are visual
                vv.start();
            });
            media = vv;
        } else {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            loadThumb(iv, it.uri, false);
            media = iv;
        }
        box.addView(media, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        row.setBackgroundColor(0x8804060E);
        FrameLayout.LayoutParams rlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(56), Gravity.BOTTOM);
        row.setLayoutParams(rlp);
        row.addView(action(getString(R.string.c_st_save), () -> saveMany(
                java.util.Collections.singletonList(it))));
        row.addView(action(getString(R.string.c_st_wa), () -> shareWhatsApp(it.uri, it.mime)));
        row.addView(action(getString(R.string.c_st_share), () -> share(it.uri, it.mime)));
        row.addView(action(getString(R.string.c_st_open), () -> open(it.uri, it.mime)));
        box.addView(row);
        box.setOnClickListener(v -> {});
        new AlertDialog.Builder(this)
                .setView(box)
                .setPositiveButton(getString(R.string.c_set_ok), null)
                .show();
    }

    /** v6.2: one tap into WhatsApp — targeted send, graceful fallback. */
    private void shareWhatsApp(Uri uri, String mime) {
        String[] targets = {"com.whatsapp", "com.whatsapp.w4b"};
        for (String pkg : targets) {
            try {
                Intent s = new Intent(Intent.ACTION_SEND);
                s.setType(mime);
                s.putExtra(Intent.EXTRA_STREAM, uri);
                s.setPackage(pkg);
                s.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(s);
                return;
            } catch (Exception ignored) {}
        }
        Toast.makeText(this, getString(R.string.c_st_wa_none), Toast.LENGTH_SHORT).show();
        share(uri, mime);
    }

    private TextView action(String label, Runnable r) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextColor(Neon.CYAN);
        t.setTextSize(14);
        t.setPadding(dp(20), dp(8), dp(20), dp(8));
        t.setOnClickListener(v -> r.run());
        Neon.press(t);
        return t;
    }

    /** v7.1.4: copies run on the scan pool — big status videos never freeze
     *  the UI thread (ANR risk on multi-select). Toasts/render marshal back
     *  through the UI handler with real aggregated results. */
    private void saveMany(List<StatusStore.Item> list) {
        if (list == null || list.isEmpty()) return;
        try {
            scanPool.execute(() -> {
                int ok = 0;
                String firstErr = null;
                for (StatusStore.Item it : list) {
                    try {
                        saveOne(it, "BooooStatus_");
                        StatusStore.markSaved(this, it.name);
                        ok++;
                    } catch (Exception e) {
                        if (firstErr == null) {
                            firstErr = e.getMessage() == null ? "?" : e.getMessage();
                        }
                    }
                }
                final int n = ok;
                final String err = firstErr;
                ui.post(() -> {
                    if (n > 0) {
                        Toast.makeText(this, getString(R.string.c_st_ok,
                                String.valueOf(n)), Toast.LENGTH_SHORT).show();
                        StatusStore.storeUnseen(this, StatusStore.unseenCount(this, items));
                        render();
                    }
                    if (err != null && n < list.size()) {
                        Toast.makeText(this, getString(R.string.c_st_err, err),
                                Toast.LENGTH_SHORT).show();
                    }
                });
            });
        } catch (Exception ignored) { /* pool shut down — activity leaving */ }
    }

    /** v6.2: one silent copy — the shared engine of saveMany + auto-save. */
    private Uri saveOne(StatusStore.Item it, String prefix) throws Exception {
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss",
                java.util.Locale.US).format(new java.util.Date());
        String fname = prefix + stamp + "_" + it.name;
        String dest = StatusStore.treeUri(this, "st_dest");
        Uri saved;
        if (dest.length() > 0) {
            Uri tree = Uri.parse(dest);
            Uri doc = DocumentsContract.createDocument(getContentResolver(),
                    DocumentsContract.buildDocumentUriUsingTree(tree,
                            DocumentsContract.getTreeDocumentId(tree)),
                    it.mime, fname);
            OutputStream os = getContentResolver().openOutputStream(doc);
            copy(it.uri, os);
            saved = doc;
        } else {
            // v6.0.2: MediaStore.Downloads + RELATIVE_PATH need API 29+;
            // on older devices the user must pick a SAF folder first
            if (Build.VERSION.SDK_INT < 29) {
                throw new Exception(getString(R.string.c_st_need_dest));
            }
            android.content.ContentValues cv = new android.content.ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, fname);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, it.mime);
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, it.video
                    ? Environment.DIRECTORY_MOVIES + "/Boooo_Status"
                    : Environment.DIRECTORY_PICTURES + "/Boooo_Status");
            cv.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri u = getContentResolver().insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            OutputStream os = getContentResolver().openOutputStream(u);
            copy(it.uri, os);
            cv.clear();
            cv.put(MediaStore.MediaColumns.IS_PENDING, 0);
            getContentResolver().update(u, cv, null, null);
            saved = u;
        }
        return saved;
    }

    private void copy(Uri from, OutputStream os) throws Exception {
        if (os == null) throw new Exception("no stream");
        java.io.InputStream in = getContentResolver().openInputStream(from);
        byte[] b = new byte[1 << 16];
        long total = 0;
        int n;
        try {
            while ((n = in.read(b)) > 0) {
                os.write(b, 0, n);
                total += n;
            }
            os.flush();
        } finally {
            in.close();
            os.close();
        }
        if (total <= 0) throw new Exception("empty");
    }

    private void share(Uri uri, String mime) {
        try {
            Intent s = new Intent(Intent.ACTION_SEND);
            s.setType(mime);
            s.putExtra(Intent.EXTRA_STREAM, uri);
            s.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(s, getString(R.string.c_st_share)));
        } catch (Exception ignored) {}
    }

    private void shareSaved(Uri uri) {
        share(uri, guessMime(uri));
    }

    private void open(Uri uri, String mime) {
        try {
            Intent v = new Intent(Intent.ACTION_VIEW);
            v.setDataAndType(uri, mime);
            v.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(v);
        } catch (Exception ignored) {}
    }

    private String guessMime(Uri u) {
        String last = u.getLastPathSegment() == null ? "" : u.getLastPathSegment().toLowerCase();
        return last.endsWith(".mp4") || last.endsWith(".mkv") || last.endsWith(".3gp")
                ? "video/mp4" : "image/jpeg";
    }

    // ============================ permission flow ============================

    private void grant(String whoKey, String initial, int code) {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            i.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                    Uri.parse(initial));
            i.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
                    | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(i, code);
        } catch (Exception e) {
            Toast.makeText(this, getString(R.string.c_st_err, "SAF"), Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri tree = data.getData();
        try {
            // v7.1.4: persist BOTH grant halves — the save destination is
            // written via createDocument, which needs the WRITE side alive
            // after process death, not just READ
            getContentResolver().takePersistableUriPermission(tree,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Exception ignored) {}
        if (requestCode == REQ_WA || requestCode == REQ_W4B) {
            StatusStore.setTreeUri(this, requestCode == REQ_WA ? "st_tree_wa" : "st_tree_w4b", tree);
            who = requestCode == REQ_WA ? "wa" : "w4b";
            Toast.makeText(this, getString(R.string.c_st_granted), Toast.LENGTH_SHORT).show();
            scan();
        } else if (requestCode == REQ_DEST) {
            StatusStore.setTreeUri(this, "st_dest", tree);
            Toast.makeText(this, getString(R.string.c_st_dest_set), Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onDestroy() {
        if (scanPool != null) scanPool.shutdownNow();
        super.onDestroy();
    }

    private int dp(int v) { return Neon.dp(this, v); }
}
