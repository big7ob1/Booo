package zs.videosaver;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Built-in browser (v3.3): browse the supported platforms inside Boooo with an
 * Aurora start page, then hand the current page to the downloader with one tap.
 * The green download chip lights up whenever the page URL matches a supported
 * platform; everything else stays an ordinary browser. External schemes
 * (tel:/mailto:/intent:) leave the app; http(s) always stays inside.
 */
public class BrowserActivity extends Activity {

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(Loc.wrap(base));
    }

    private WebView wv;
    private EditText urlInput;
    private CyberBar pb;
    private Button btnDownloadPage;
    private boolean lastSupported = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_browser);
        Neon.applySecure(this);
        Night.apply(this); // v6.2 auto day/night background
        wv = findViewById(R.id.webview);
        urlInput = findViewById(R.id.urlInput);
        pb = findViewById(R.id.pbBrowse);
        btnDownloadPage = findViewById(R.id.btnDownloadPage);

        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadsImagesAutomatically(true);

        // v3.8: the downloader merges this browser's login cookies into its
        // requests — logging into a platform here unlocks private posts
        try {
            android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
            cm.setAcceptCookie(true);
            cm.setAcceptThirdPartyCookies(wv, true);
            HttpUtil.webviewReady = true;
        } catch (Throwable ignored) {}

        wv.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                if (url == null) return false;
                String low = url.toLowerCase();
                // app links and dialer/mail schemes leave to the outside world
                if (!(low.startsWith("http://") || low.startsWith("https://"))) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)
                                .normalizeScheme()));
                    } catch (Exception ignored) {}
                    return true;
                }
                return false;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (url != null && url.length() > 0) urlInput.setText(url);
                refreshChrome(url);
            }
        });
        wv.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (newProgress >= 100) {
                    pb.setVisibility(View.GONE);
                } else {
                    pb.setVisibility(View.VISIBLE);
                    pb.setProgress(newProgress);
                }
            }
        });

        findViewById(R.id.btnGo).setOnClickListener(v ->
                go(urlInput.getText().toString()));
        urlInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                go(urlInput.getText().toString());
                return true;
            }
            return false;
        });
        findViewById(R.id.btnBack).setOnClickListener(v -> {
            if (wv.canGoBack()) wv.goBack();
            else finish();
        });
        findViewById(R.id.btnFwd).setOnClickListener(v -> {
            if (wv.canGoForward()) wv.goForward();
        });
        findViewById(R.id.btnReload).setOnClickListener(v -> wv.reload());
        // v5.1: press FX on the main actions + gesture-nav insets on the dock
        Neon.press(btnDownloadPage);
        Neon.press(findViewById(R.id.btnGo));
        View dock = findViewById(R.id.brwDock);
        if (dock != null) {
            final int basePad = dock.getPaddingBottom();
            dock.setOnApplyWindowInsetsListener((v, insets) -> {
                try {
                    int bottom = insets.getSystemWindowInsetBottom();
                    if (bottom > 0) v.setPadding(v.getPaddingLeft(), v.getPaddingTop(),
                            v.getPaddingRight(), basePad + bottom);
                } catch (Exception ignored) {}
                return insets;
            });
        }
        findViewById(R.id.btnExternal).setOnClickListener(v -> {
            String cur = wv.getUrl();
            if (cur == null) { toast(getString(R.string.b_brw_no_page)); return; }
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(cur)));
            } catch (Exception e) {
                toast(getString(R.string.b_brw_no_app_for_link));
            }
        });
        btnDownloadPage.setOnClickListener(v -> sendCurrentToDownloader());

        // deep link: the app can open the browser already pointed at a page
        Intent in = getIntent();
        String seed = in == null ? null : in.getStringExtra("start_url");
        if (seed != null && seed.trim().length() > 0) {
            go(seed.trim());
        } else if (savedInstanceState == null) {
            loadStartPage();
        } else {
            wv.restoreState(savedInstanceState);
            refreshChrome(wv.getUrl());
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        wv.saveState(outState);
    }

    /**
     * v6.4 Aurora start page — unified search hub: one box + six platform
     * chips; the query opens that platform's search right here in the app,
     * where the download chip lights up automatically. Day/night palettes
     * follow Night.isDay, so the start page matches the rest of the app.
     */
    private void loadStartPage() {
        boolean day = Night.isDay(this);
        // emoji, tile label, home url, search url template
        String[][] platforms = {
                {"🎵", getString(R.string.b_brw_tile_tiktok), "https://www.tiktok.com/",
                        "https://www.tiktok.com/search?q="},
                {"🐦", getString(R.string.b_brw_tile_twitter), "https://x.com/",
                        "https://x.com/search?q="},
                {"📸", getString(R.string.b_brw_tile_instagram), "https://www.instagram.com/",
                        "https://duckduckgo.com/?q=site%3Ainstagram.com+"},
                {"📘", getString(R.string.b_brw_tile_facebook), "https://www.facebook.com/",
                        "https://www.facebook.com/search/top?init=ech&q="},
                {"🎬", getString(R.string.b_brw_tile_vimeo), "https://vimeo.com/",
                        "https://vimeo.com/search?q="},
                {"📌", getString(R.string.b_brw_tile_pinterest), "https://www.pinterest.com/",
                        "https://ar.pinterest.com/search/pins/?q="}
        };
        StringBuilder tiles = new StringBuilder();
        StringBuilder chips = new StringBuilder();
        for (String[] p : platforms) {
            tiles.append("<a class=\"tile\" href=\"").append(p[2]).append("\">")
                    .append("<span class=\"em\">").append(p[0]).append("</span>")
                    .append("<span class=\"nm\">").append(p[1]).append("</span></a>");
            chips.append("<button class=\"chip\" data-u=\"")
                    .append(p[3]).append("\">")
                    .append(p[0]).append(" ").append(p[1]).append("</button>");
        }
        // palette: the same aurora, daylight vs midnight
        String bg, body, sub, tileBg, tileBd, nm, hint, inputBg, inputBd, ink;
        if (day) {
            bg = "radial-gradient(900px 500px at 80% -10%,#DDE7FA 0%,#EFF3FA 55%)";
            sub = "#5D6E8A"; tileBg = "#FFFFFF"; tileBd = "#D5DEEC";
            nm = "#24314E"; hint = "#8794AB"; inputBg = "#FFFFFF"; inputBd = "#B9C6DE";
            ink = "#16213B";
        } else {
            bg = "radial-gradient(900px 500px at 80% -10%,#1d2a52 0%,#0B1120 55%)";
            sub = "#8fa3bf"; tileBg = "rgba(19,26,46,.85)"; tileBd = "#2A3A5C";
            nm = "#eef2ff"; hint = "#5A6B85"; inputBg = "#131A2E"; inputBd = "#2A3A5C";
            ink = "#eef2ff";
        }
        String html = "<!DOCTYPE html><html lang=\"ar\" dir=\"rtl\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<style>"
                + "*{box-sizing:border-box;margin:0;padding:0}"
                + "body{background:" + bg + ";min-height:100vh;color:" + ink
                + ";font-family:system-ui,-apple-system,'Segoe UI',Tahoma,sans-serif;"
                + "display:flex;flex-direction:column;align-items:center;padding:40px 16px}"
                + ".logo{width:64px;height:64px;border-radius:18px;"
                + "background:linear-gradient(135deg,#2563eb,#8b5cf6);display:flex;align-items:center;"
                + "justify-content:center;font-size:32px;font-weight:800;color:#fff}"
                + "h1{font-size:24px;margin-top:14px;color:" + nm + "}"
                + ".sub{color:" + sub + ";font-size:13px;margin-top:6px;text-align:center;line-height:1.7}"
                + ".srch{display:flex;margin-top:24px;width:100%;max-width:460px}"
                + "#q{flex:1;width:100%;background:" + inputBg + ";border:1.5px solid " + inputBd
                + ";border-radius:14px;padding:12px 16px;font-size:15px;color:" + ink
                + ";outline:none;font-family:inherit}"
                + "#q:focus{border-color:#2563eb}"
                + ".chips{display:flex;flex-wrap:wrap;gap:8px;margin-top:12px;"
                + "justify-content:center;width:100%;max-width:460px}"
                + ".chip{background:" + tileBg + ";border:1px solid " + tileBd
                + ";border-radius:999px;padding:8px 14px;font-size:12.5px;color:" + nm
                + ";font-family:inherit;cursor:pointer}"
                + ".chip:active{border-color:#2563eb}"
                + ".schint{color:" + hint + ";font-size:11.5px;margin-top:10px;text-align:center;line-height:1.7}"
                + ".grid{display:grid;grid-template-columns:1fr 1fr;gap:12px;margin-top:26px;width:100%;max-width:460px}"
                + ".tile{background:" + tileBg + ";border:1px solid " + tileBd + ";border-radius:18px;"
                + "padding:18px 12px;display:flex;flex-direction:column;align-items:center;gap:8px;"
                + "text-decoration:none;transition:border-color .2s}"
                + ".tile:active{border-color:#2563eb}"
                + ".em{font-size:26px}.nm{font-size:14px;color:" + sub + "}"
                + ".hint{margin-top:28px;color:" + hint + ";font-size:12px;text-align:center;line-height:1.8;max-width:460px}"
                + "</style></head><body>"
                + "<div class=\"logo\">B</div>"
                + "<h1>" + getString(R.string.b_brw_search_title) + "</h1>"
                + "<div class=\"sub\">" + getString(R.string.b_brw_start_sub) + "</div>"
                + "<div class=\"srch\"><input id=\"q\" type=\"search\" autocomplete=\"off\" placeholder=\""
                + getString(R.string.b_brw_search_ph) + "\"></div>"
                + "<div class=\"chips\">" + chips + "</div>"
                + "<div class=\"schint\">" + getString(R.string.b_brw_search_hint) + "</div>"
                + "<div class=\"grid\">" + tiles + "</div>"
                + "<div class=\"hint\">" + getString(R.string.b_brw_start_hint) + "</div>"
                + "<script>"
                + "function run(){var q=document.getElementById('q').value.trim();if(!q)return;"
                + "if(/^https?:\\\\/\\\\/i.test(q)){location.href=q;return;}"
                + "if(/\\\\.[a-z]{2,}/i.test(q)&&!q.includes(' ')){location.href='https://'+q;return;}"
                + "location.href='https://duckduckgo.com/?q='+encodeURIComponent(q);}"
                + "document.getElementById('q').addEventListener('keydown',function(e){"
                + "if(e.key==='Enter'){e.preventDefault();run();}});"
                + "document.querySelectorAll('.chip').forEach(function(c){c.addEventListener("
                + "'click',function(){var q=document.getElementById('q').value.trim();"
                + "if(!q)return;location.href=c.dataset.u+encodeURIComponent(q);});});"
                + "</script></body></html>";
        wv.loadDataWithBaseURL(null, html, "text/html", "utf-8", null);
    }

    /** URL bar → https:// (or DuckDuckGo search when it is not a URL). */
    private void go(String raw) {
        String t = raw == null ? "" : raw.trim();
        if (t.length() == 0) { toast(getString(R.string.b_brw_enter_url)); return; }
        String low = t.toLowerCase();
        String target;
        if (low.startsWith("http://") || low.startsWith("https://")) {
            target = t;
        } else if (t.contains(".") && !t.contains(" ")) {
            target = "https://" + t;
        } else {
            try {
                target = "https://duckduckgo.com/?q=" + java.net.URLEncoder.encode(t, "UTF-8");
            } catch (Exception e) {
                toast(getString(R.string.b_brw_invalid_url));
                return;
            }
        }
        // v5.1: comet mode while the first bytes arrive, then the CyberBar
        // switches to determinate inside onProgressChanged
        pb.setVisibility(View.VISIBLE);
        pb.setIndeterminate(true);
        wv.loadUrl(target);
    }

    /** The green chip: active only when the current page is downloadable. */
    private void refreshChrome(String url) {
        LinkDetector.Platform p = LinkDetector.detect(url);
        boolean supported = p != LinkDetector.Platform.UNKNOWN;
        btnDownloadPage.setBackgroundResource(
                supported ? R.drawable.bg_accent : R.drawable.bg_chip_dark);
        btnDownloadPage.setTextColor(supported ? 0xFFFFFFFF : 0xFF9FC2FF);
        btnDownloadPage.setText(supported
                ? getString(R.string.b_brw_dl_page_plat, LinkDetector.platformName(p))
                : getString(R.string.b_brw_dl_page));
        View back = findViewById(R.id.btnBack);
        View fwd = findViewById(R.id.btnFwd);
        back.setEnabled(wv.canGoBack());
        fwd.setEnabled(wv.canGoForward());
        back.setAlpha(back.isEnabled() ? 1f : 0.4f);
        fwd.setAlpha(fwd.isEnabled() ? 1f : 0.4f);
        // v5.1: the money chip pulses every time a page turns downloadable
        if (supported != lastSupported) {
            lastSupported = supported;
            if (supported) btnDownloadPage.animate().scaleX(1.06f).scaleY(1.06f).setDuration(90)
                    .withEndAction(() -> btnDownloadPage.animate()
                            .scaleX(1f).scaleY(1f).setDuration(140).start()).start();
        }
    }

    /** Hands the page to the downloader — same path as sharing a link. */
    private void sendCurrentToDownloader() {
        String cur = wv.getUrl();
        if (cur == null || cur.trim().length() == 0) { toast(getString(R.string.b_brw_no_page)); return; }
        if (cur.startsWith("data:")) { toast(getString(R.string.b_brw_open_video_first)); return; }
        LinkDetector.Platform p = LinkDetector.detect(cur);
        if (p == LinkDetector.Platform.UNKNOWN) {
            toast(getString(R.string.b_brw_not_supported, LinkDetector.supportedList()));
            return;
        }
        // v7.1.2: kick DownloadService directly — the browser stays open and
        // the user keeps browsing while the download runs in the background
        // (same service call startFromMain() makes, minus the navigation)
        Intent i = new Intent(this, DownloadService.class)
                .putExtra(DownloadService.EXTRA_URL, cur)
                .putExtra(DownloadService.EXTRA_PRIO, 1);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i);
        else startService(i);
        toast(getString(R.string.b_brw_dl_started_stay));
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onBackPressed() {
        if (wv != null && wv.canGoBack()) wv.goBack();
        else Neon.back(this);
    }

    @Override
    protected void onPause() {
        if (wv != null) wv.onPause();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (wv != null) wv.onResume();
    }

    @Override
    protected void onDestroy() {
        if (wv != null) {
            wv.destroy();
            wv = null;
        }
        super.onDestroy();
    }
}
